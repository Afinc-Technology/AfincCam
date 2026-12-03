using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;
using AfincCam.Source;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace AfincCam.App;

/// <summary>
/// Entrega a imagem do telefone ao driver da camera. O driver (dentro do servico de cameras do Windows) pede
/// quadros por uma porta local e recebe o mais recente em NV12.
/// </summary>
public sealed class Feeder : IDisposable
{
    private const int IdleMs = 5000;                // sem pedidos por este tempo, a decodificacao pode parar
    private readonly TcpListener _listener = new(IPAddress.Loopback, Shared.FeedPort);
    private readonly CancellationTokenSource _stop = new();
    private readonly object _gate = new();
    private readonly byte[] _latest = new byte[Shared.MaxFrameBytes];
    private int _latestFmt = -1;
    private volatile int _format;

    /// <summary>Formatos que a camera oferece (um bit por formato); o driver pergunta quando a camera e criada.</summary>
    public volatile int FormatMask = 1;
    private int _realCount, _realFps;
    private long _fpsAt;
    /// <summary>Quantos quadros do telefone por segundo estao chegando a camera.</summary>
    public int RealFps => Environment.TickCount64 - Interlocked.Read(ref _realAt) < 2000 ? _realFps : 0;

    /// <summary>Formato que o programa que usa a camera pediu (indice em Shared.FormatW/H).</summary>
    public int Format => _format;
    private long _latestAt, _realAt = -100000, _lastRequest = -100000;

    /// <summary>O telefone nao manda imagem ha um tempo (camera desligada ou telefone ausente).</summary>
    public bool Stale => Environment.TickCount64 - Interlocked.Read(ref _realAt) > 1500;

    /// <summary>Algum programa esta lendo a camera agora.</summary>
    public bool InUse => Environment.TickCount64 - Interlocked.Read(ref _lastRequest) < 2000;
    /// <summary>Vale a pena estar decodificando (houve pedido ha pouco).</summary>
    public bool Wanted => Environment.TickCount64 - Interlocked.Read(ref _lastRequest) < IdleMs;

    public void Start()
    {
        _listener.Start();
        _ = Task.Run(AcceptLoop);
    }

    /// <summary>Um programa acabou de abrir a camera (depois de um tempo parada): hora de comecar a decodificar.</summary>
    public event Action? Wake;

    /// <summary>Um quadro NV12 novo, vindo do decodificador. real = imagem do telefone (e nao a animacao de espera).</summary>
    public void Push(nint frame, bool real, int fmt)
    {
        lock (_gate) { Marshal.Copy(frame, _latest, 0, Shared.BytesOf(fmt)); _latestFmt = fmt; _latestAt = Environment.TickCount64; }
        if (!real) return;
        long now = Environment.TickCount64;
        Interlocked.Exchange(ref _realAt, now);
        _realCount++;
        if (now - _fpsAt >= 1000) { _realFps = (int)Math.Round(_realCount * 1000.0 / Math.Max(1, now - _fpsAt)); _realCount = 0; _fpsAt = now; }
    }

    private async Task AcceptLoop()
    {
        while (!_stop.IsCancellationRequested)
        {
            try { var c = await _listener.AcceptTcpClientAsync(_stop.Token); _ = Task.Run(() => Serve(c)); }
            catch { if (!_stop.IsCancellationRequested) await Task.Delay(200); }
        }
    }

    // protocolo: o driver manda 1 byte (formato + 1); a resposta e [1][quadro NV12 nesse formato] ou [0] quando ainda nao ha imagem
    private void Serve(TcpClient client)
    {
        using (client)
        {
            try
            {
                client.NoDelay = true;
                var s = client.GetStream();
                var buf = new byte[1 + Shared.MaxFrameBytes];
                while (!_stop.IsCancellationRequested)
                {
                    int ask = s.ReadByte();
                    if (ask < 0) break;
                    if (ask == Shared.AskFormats) { s.WriteByte((byte)FormatMask); continue; }
                    int fmt = Math.Clamp(ask - 1, 0, Shared.FormatCount - 1);
                    _format = fmt;
                    long before = Interlocked.Exchange(ref _lastRequest, Environment.TickCount64);
                    if (Environment.TickCount64 - before >= IdleMs) { try { Wake?.Invoke(); } catch (Exception err) { Tools.Log("Feeder: " + err.GetType().Name + ": " + err.Message); } }
                    bool fresh;
                    lock (_gate)
                    {
                        fresh = _latestFmt == fmt && Environment.TickCount64 - _latestAt < 3000;
                        if (fresh) Buffer.BlockCopy(_latest, 0, buf, 1, Shared.BytesOf(fmt));
                    }
                    if (fresh) { buf[0] = 1; s.Write(buf, 0, 1 + Shared.BytesOf(fmt)); }
                    else s.WriteByte(0);
                }
            }
            catch { }
        }
    }

    public void Dispose()
    {
        _stop.Cancel();
        try { _listener.Stop(); } catch { }
    }
}

/// <summary>
/// Decodifica o video do telefone sem programa externo: uma pagina oculta no WebView2 (que ja vem no Windows 11)
/// usa o decodificador do navegador e escreve os quadros numa memoria partilhada com este processo.
/// </summary>
public sealed class WebDecoder : IDisposable
{
    private readonly Form _form = new() { ShowInTaskbar = false, FormBorderStyle = FormBorderStyle.None, StartPosition = FormStartPosition.Manual,
        Location = new Point(-32000, -32000), Size = new Size(64, 64), Opacity = 0 };
    private readonly WebView2 _web = new() { Dock = DockStyle.Fill };
    private readonly Feeder _feeder;
    private CoreWebView2SharedBuffer? _buffer;
    private bool _ready;
    private string? _running;
    private int _sentFmt = -1;
    // sem imagem do telefone e com algum programa lendo a camera: pede a animacao de espera, 15 vezes por segundo
    private readonly System.Windows.Forms.Timer _wait = new() { Interval = 66 };

    /// <summary>O telefone esta conectado (muda o texto da animacao de espera).</summary>
    public bool PhoneThere { get; set; }

    public string? Error { get; private set; }

    public WebDecoder(Feeder feeder)
    {
        _feeder = feeder;
        _form.Controls.Add(_web);
        _form.Load += async (_, _) => await Init();
        _wait.Tick += (_, _) =>
        {
            if (!_ready) return;
            SendFormat();
            if (!_feeder.Wanted || !_feeder.Stale) return;
            try { _web.CoreWebView2.PostWebMessageAsJson("{\"cmd\":\"wait\",\"msg\":\"" + (PhoneThere ? L.T("CÂMERA EM ESPERA") : L.T("AGUARDANDO O TELEFONE")) + "\"}"); } catch { }
        };
        _wait.Start();
        _form.Show();
    }

    public static string DataFolder => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AfincCam", "WebView2");

    private async Task Init()
    {
        try
        {
            var env = await CoreWebView2Environment.CreateAsync(null, DataFolder);
            await _web.EnsureCoreWebView2Async(env);
            var core = _web.CoreWebView2;
            // a pagina vem de uma pasta local, servida como https para o navegador liberar o decodificador
            core.SetVirtualHostNameToFolderMapping("afinccam.app", Path.Combine(AppContext.BaseDirectory, "web"), CoreWebView2HostResourceAccessKind.Allow);
            core.WebMessageReceived += (_, e) =>
            {
                var b = _buffer;
                // a pagina avisa: bit 0 = posicao na memoria, bit 1 = animacao de espera, o resto = formato do quadro
                var json = e.WebMessageAsJson;
                if (json.StartsWith("{")) { try { using var d = System.Text.Json.JsonDocument.Parse(json); if (d.RootElement.TryGetProperty("stat", out var st)) Tools.Log("decodificador: " + st.GetString()); } catch { } return; }
                if (b == null || !int.TryParse(json, out int m) || m < 0) return;
                int fmt = m >> 2;
                if (fmt >= Shared.FormatCount) return;
                _feeder.Push(b.Buffer + (m & 1) * Shared.MaxFrameBytes, (m & 2) == 0, fmt);
            };
            core.NavigationCompleted += (_, e) =>
            {
                if (!e.IsSuccess) { Error = L.T("o decodificador não carregou"); return; }
                _buffer?.Dispose();
                _buffer = env.CreateSharedBuffer((ulong)(2 * Shared.MaxFrameBytes));
                _sentFmt = -1;
                core.PostSharedBufferToScript(_buffer, CoreWebView2SharedBufferAccess.ReadWrite, "");
                _ready = true;
                var want = _running; _running = null;
                Set(want);
            };
            core.Navigate("https://afinccam.app/decoder.html");
        }
        catch (Exception e) { Error = "WebView2: " + e.Message; }
    }

    /// <summary>Diz a pagina em que tamanho o programa quer a imagem (so quando muda).</summary>
    private void SendFormat()
    {
        int f = _feeder.Format;
        if (f == _sentFmt) return;
        try
        {
            _web.CoreWebView2.PostWebMessageAsJson("{\"cmd\":\"size\",\"fmt\":" + f + ",\"w\":" + Shared.FormatW[f] + ",\"h\":" + Shared.FormatH[f] + "}");
            _sentFmt = f;
        }
        catch (Exception err) { Tools.Log("Feeder: " + err.GetType().Name + ": " + err.Message); }
    }

    /// <summary>Decodificar o video deste telefone (host:porta), ou parar (null).</summary>
    public void Set(string? host)
    {
        if (!_ready) { _running = host; return; }
        if (host == _running) return;
        _running = host;
        try
        {
            _web.CoreWebView2.PostWebMessageAsJson(host != null
                ? "{\"cmd\":\"start\",\"host\":\"" + host + "\"}"
                : "{\"cmd\":\"stop\"}");
        }
        catch (Exception err) { Tools.Log("Feeder: " + err.GetType().Name + ": " + err.Message); }
    }

    public void Dispose()
    {
        try { _wait.Dispose(); } catch { }
        try { _buffer?.Dispose(); } catch { }
        try { _form.Close(); } catch { }
    }
}
