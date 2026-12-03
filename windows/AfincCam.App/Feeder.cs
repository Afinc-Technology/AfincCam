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
    private readonly byte[] _latest = new byte[Shared.FrameBytes];
    private long _latestAt, _lastRequest = -100000;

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

    /// <summary>Um quadro NV12 novo, vindo do decodificador.</summary>
    public void Push(nint frame)
    {
        lock (_gate) { Marshal.Copy(frame, _latest, 0, Shared.FrameBytes); _latestAt = Environment.TickCount64; }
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
                    long before = Interlocked.Exchange(ref _lastRequest, Environment.TickCount64);
                    if (Environment.TickCount64 - before >= IdleMs) { try { Wake?.Invoke(); } catch { } }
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

    public string? Error { get; private set; }

    public WebDecoder(Feeder feeder)
    {
        _feeder = feeder;
        _form.Controls.Add(_web);
        _form.Load += async (_, _) => await Init();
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
                if (b == null || !int.TryParse(e.WebMessageAsJson, out int slot) || slot is < 0 or > 1) return;
                _feeder.Push(b.Buffer + slot * Shared.FrameBytes);
            };
            core.NavigationCompleted += (_, e) =>
            {
                if (!e.IsSuccess) { Error = "o decodificador não carregou"; return; }
                _buffer?.Dispose();
                _buffer = env.CreateSharedBuffer((ulong)(2 * Shared.FrameBytes));
                core.PostSharedBufferToScript(_buffer, CoreWebView2SharedBufferAccess.ReadWrite, "");
                _ready = true;
                var want = _running; _running = null;
                Set(want);
            };
            core.Navigate("https://afinccam.app/decoder.html");
        }
        catch (Exception e) { Error = "WebView2: " + e.Message; }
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
        catch { }
    }

    public void Dispose()
    {
        try { _buffer?.Dispose(); } catch { }
        try { _form.Close(); } catch { }
    }
}
