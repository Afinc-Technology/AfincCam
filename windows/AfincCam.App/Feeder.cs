using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Net.WebSockets;
using AfincCam.Source;

namespace AfincCam.App;

/// <summary>
/// Entrega a imagem do telefone ao driver da camera. O driver pede quadros por uma porta local;
/// enquanto houver pedidos, este lado recebe o video do telefone e decodifica com o ffmpeg.
/// Sem ninguem usando a camera, nada e decodificado: custo zero.
/// </summary>
public sealed class Feeder : IDisposable
{
    private const int IdleMs = 5000;                // sem pedidos por este tempo, para de decodificar
    private readonly string _phone;
    private readonly TcpListener _listener = new(IPAddress.Loopback, Shared.FeedPort);
    private readonly CancellationTokenSource _stop = new();
    private readonly object _gate = new();
    private readonly byte[] _latest = new byte[Shared.FrameBytes];
    private long _latestAt, _lastRequest = -100000;

    public Feeder(string phone) { _phone = phone; }

    /// <summary>Algum programa esta lendo a camera agora.</summary>
    public bool InUse => Environment.TickCount64 - Interlocked.Read(ref _lastRequest) < 2000;
    public string? Error { get; private set; }

    public void Start()
    {
        _listener.Start();
        _ = Task.Run(AcceptLoop);
        _ = Task.Run(DecodeLoop);
    }

    private async Task AcceptLoop()
    {
        while (!_stop.IsCancellationRequested)
        {
            try { var c = await _listener.AcceptTcpClientAsync(_stop.Token); _ = Task.Run(() => Serve(c)); }
            catch { if (!_stop.IsCancellationRequested) await Task.Delay(200); }
        }
    }

    // protocolo: o driver manda 1 byte; a resposta e [1][quadro NV12] ou [0] quando ainda nao ha imagem
    private void Serve(TcpClient client)
    {
        using (client)
        {
            try
            {
                client.NoDelay = true;
                var s = client.GetStream();
                var buf = new byte[1 + Shared.FrameBytes];
                while (!_stop.IsCancellationRequested)
                {
                    if (s.ReadByte() < 0) break;
                    Interlocked.Exchange(ref _lastRequest, Environment.TickCount64);
                    bool fresh;
                    lock (_gate)
                    {
                        fresh = Environment.TickCount64 - _latestAt < 3000;
                        if (fresh) Buffer.BlockCopy(_latest, 0, buf, 1, Shared.FrameBytes);
                    }
                    if (fresh) { buf[0] = 1; s.Write(buf, 0, buf.Length); }
                    else s.WriteByte(0);
                }
            }
            catch { }
        }
    }

    private async Task DecodeLoop()
    {
        while (!_stop.IsCancellationRequested)
        {
            if (Environment.TickCount64 - Interlocked.Read(ref _lastRequest) > IdleMs) { await Task.Delay(100); continue; }
            try { await DecodeOnce(); Error = null; }
            catch (Exception e) when (e is WebSocketException or OperationCanceledException or IOException) { }
            catch (Exception e) { Error = e.Message; }
            await Task.Delay(700);
        }
    }

    private async Task DecodeOnce()
    {
        using var ws = new ClientWebSocket();
        using var connect = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
        connect.CancelAfter(3000);
        await ws.ConnectAsync(new Uri($"ws://{_phone}/stream"), connect.Token);

        int w = Shared.Width, h = Shared.Height;
        // H.264 cru entra, NV12 no tamanho da camera sai; imagem em pe ganha faixas pretas nos lados
        var psi = new ProcessStartInfo("ffmpeg")
        {
            RedirectStandardInput = true, RedirectStandardOutput = true, UseShellExecute = false, CreateNoWindow = true,
            Arguments = "-hide_banner -loglevel error -fflags nobuffer -flags low_delay -probesize 65536 -analyzeduration 0 " +
                        "-threads 2 -thread_type slice -f h264 -i pipe:0 " +
                        $"-vf \"scale={w}:{h}:force_original_aspect_ratio=decrease,pad={w}:{h}:(ow-iw)/2:(oh-ih)/2\" " +
                        "-fps_mode passthrough -pix_fmt nv12 -f rawvideo pipe:1"
        };
        using var ff = Process.Start(psi) ?? throw new InvalidOperationException("ffmpeg não iniciou (está no PATH?)");
        try
        {
            _ = Task.Run(() =>
            {
                var o = ff.StandardOutput.BaseStream;
                var buf = new byte[Shared.FrameBytes];
                while (true)
                {
                    int n = 0;
                    while (n < buf.Length) { int r = o.Read(buf, n, buf.Length - n); if (r <= 0) return; n += r; }
                    lock (_gate) { Buffer.BlockCopy(buf, 0, _latest, 0, buf.Length); _latestAt = Environment.TickCount64; }
                }
            });

            var stdin = ff.StandardInput.BaseStream;
            var rx = new byte[8 << 20];
            bool gotKey = false;
            while (ws.State == WebSocketState.Open && !_stop.IsCancellationRequested && !ff.HasExited)
            {
                if (Environment.TickCount64 - Interlocked.Read(ref _lastRequest) > IdleMs) break;      // ninguem mais usa a camera
                int len = 0;
                WebSocketReceiveResult r;
                do
                {
                    r = await ws.ReceiveAsync(new ArraySegment<byte>(rx, len, rx.Length - len), _stop.Token);
                    len += r.Count;
                } while (!r.EndOfMessage && len < rx.Length);
                if (r.MessageType == WebSocketMessageType.Close) break;
                if (r.MessageType != WebSocketMessageType.Binary || len <= 9) continue;
                int type = rx[0];                           // 1 = keyframe (com SPS/PPS), 2 = quadro, 3 = audio
                if (type == 1) gotKey = true;
                if ((type == 1 || type == 2) && gotKey) { stdin.Write(rx, 9, len - 9); stdin.Flush(); }
            }
        }
        finally
        {
            try { if (!ff.HasExited) ff.Kill(true); } catch { }
            lock (_gate) _latestAt = 0;
        }
    }

    public void Dispose()
    {
        _stop.Cancel();
        try { _listener.Stop(); } catch { }
    }
}
