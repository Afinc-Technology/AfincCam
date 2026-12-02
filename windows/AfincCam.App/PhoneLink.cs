using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;

namespace AfincCam.App;

/// <summary>Programas que vem junto com o aplicativo (adb, ffmpeg): primeiro a pasta "tools" ao lado do exe, depois o PATH.</summary>
public static class Tools
{
    public static string? Find(string exe)
    {
        var local = Path.Combine(AppContext.BaseDirectory, "tools", exe);
        if (File.Exists(local)) return local;
        foreach (var dir in (Environment.GetEnvironmentVariable("PATH") ?? "").Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            try { var p = Path.Combine(dir.Trim(), exe); if (File.Exists(p)) return p; } catch { }
        }
        return null;
    }

    /// <summary>Roda um programa sem janela e devolve a saida; null se nao rodou ou estourou o tempo.</summary>
    public static async Task<string?> Run(string exe, int timeoutMs, params string[] args)
    {
        try
        {
            var psi = new ProcessStartInfo(exe) { RedirectStandardOutput = true, RedirectStandardError = true, UseShellExecute = false, CreateNoWindow = true };
            foreach (var a in args) psi.ArgumentList.Add(a);
            using var p = Process.Start(psi);
            if (p == null) return null;
            using var cts = new CancellationTokenSource(timeoutMs);
            var read = p.StandardOutput.ReadToEndAsync(cts.Token);
            var err = p.StandardError.ReadToEndAsync(cts.Token);
            try { await p.WaitForExitAsync(cts.Token); }
            catch (OperationCanceledException) { try { p.Kill(true); } catch { } return null; }
            return await read + await err;
        }
        catch { return null; }
    }
}

/// <summary>
/// Acha e mantem a ligacao com o telefone, sem ninguem digitar nada:
///  - por USB, quando a depuracao USB esta ligada: cria o tunel (adb forward) e abre o app no telefone;
///  - por Wi-Fi: pergunta na rede local e o telefone responde; um repasse local poe o telefone no mesmo
///    endereco do USB (127.0.0.1:8080), entao o OBS, o painel e a camera nao percebem a diferenca. Esse endereco
///    local tambem e o que o navegador exige para liberar o decodificador de video.
/// </summary>
public sealed class PhoneLink : IDisposable
{
    public const int Port = 8080;
    private const int DiscoveryPort = 8095;
    private const string Package = "br.com.afinc.cam";
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromMilliseconds(1300) };
    private readonly CancellationTokenSource _stop = new();
    private readonly string? _adb = Tools.Find("adb.exe");
    private volatile string? _host;
    private volatile string _mode = "";
    private volatile string? _state;
    private string? _wifiHost;
    private TcpListener? _relay;
    private volatile string? _relayTarget;
    private long _lastStart = -100000;
    private int _misses;

    /// <summary>Endereco do telefone (host:porta), ou null quando nao ha telefone.</summary>
    public string? Host => _host;
    public string Mode => _mode;
    /// <summary>Ultimo /state lido do telefone (JSON).</summary>
    public string? State => _state;
    public bool HasAdb => _adb != null;
    public bool UsbSeen { get; private set; }

    public void Start() => _ = Task.Run(Loop);

    private async Task Loop()
    {
        while (!_stop.IsCancellationRequested)
        {
            try { await Pass(); } catch { }
            try { await Task.Delay(2000, _stop.Token); } catch { return; }
        }
    }

    private async Task Pass()
    {
        string local = $"127.0.0.1:{Port}";
        string? host = null, mode = "";

        bool usb = _adb != null && ((await Tools.Run(_adb, 5000, "devices")) ?? "").Split('\n').Any(l => l.TrimEnd().EndsWith("\tdevice"));
        UsbSeen = usb;
        if (usb)
        {
            StopRelay();                                    // a porta local passa a ser do tunel USB
            await Tools.Run(_adb!, 5000, "forward", $"tcp:{Port}", $"tcp:{Port}");
            if (await Alive(local)) { host = local; mode = "USB"; }
            else if (Environment.TickCount64 - _lastStart > 15000)
            {
                _lastStart = Environment.TickCount64;
                await Tools.Run(_adb!, 6000, "shell", "am", "start", "-n", Package + "/.MainActivity");
            }
        }
        else if (_relay == null && await Alive(local)) { host = local; mode = "USB"; }     // tunel feito por fora

        if (host == null && !usb)
        {
            if (_relay != null && await Alive(local)) { host = local; mode = "Wi-Fi"; }
            else
            {
                StopRelay();
                _wifiHost = await Discover();
                if (_wifiHost != null && StartRelay(_wifiHost) && await Alive(local)) { host = local; mode = "Wi-Fi"; }
            }
        }

        if (host != null) { _misses = 0; _host = host; _mode = mode; }
        else if (++_misses >= 3) { _host = null; _mode = ""; _state = null; }
    }

    private async Task<bool> Alive(string host)
    {
        try
        {
            using var r = await _http.GetAsync($"http://{host}/state", _stop.Token);
            if (!r.IsSuccessStatusCode) return false;
            _state = await r.Content.ReadAsStringAsync(_stop.Token);
            return true;
        }
        catch { return false; }
    }

    private bool StartRelay(string target)
    {
        try
        {
            var l = new TcpListener(IPAddress.Loopback, Port);
            l.Start();
            _relay = l; _relayTarget = target;
            _ = Task.Run(async () =>
            {
                while (true)
                {
                    TcpClient c;
                    try { c = await l.AcceptTcpClientAsync(_stop.Token); } catch { return; }
                    _ = Task.Run(() => Pipe(c));
                }
            });
            return true;
        }
        catch { return false; }
    }

    private void StopRelay()
    {
        var l = _relay;
        _relay = null; _relayTarget = null;
        try { l?.Stop(); } catch { }
    }

    private async Task Pipe(TcpClient a)
    {
        using (a)
        using (var b = new TcpClient { NoDelay = true })
        {
            try
            {
                var t = (_relayTarget ?? "").Split(':');
                if (t.Length != 2) return;
                a.NoDelay = true;
                using var cts = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
                cts.CancelAfter(3000);
                await b.ConnectAsync(t[0], int.Parse(t[1]), cts.Token);
                var sa = a.GetStream(); var sb = b.GetStream();
                await Task.WhenAny(sa.CopyToAsync(sb, _stop.Token), sb.CopyToAsync(sa, _stop.Token));
            }
            catch { }
        }
    }

    /// <summary>Pergunta "AFINCCAM?" por broadcast em cada rede local e espera a resposta do telefone.</summary>
    private async Task<string?> Discover()
    {
        try
        {
            using var udp = new UdpClient(new IPEndPoint(IPAddress.Any, 0)) { EnableBroadcast = true };
            var ask = Encoding.ASCII.GetBytes("AFINCCAM?");
            var targets = new HashSet<IPAddress> { IPAddress.Broadcast };
            foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (ni.OperationalStatus != OperationalStatus.Up || ni.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                {
                    if (ua.Address.AddressFamily != AddressFamily.InterNetwork || ua.IPv4Mask == null) continue;
                    var a = ua.Address.GetAddressBytes(); var m = ua.IPv4Mask.GetAddressBytes();
                    targets.Add(new IPAddress(new[] { (byte)(a[0] | ~m[0]), (byte)(a[1] | ~m[1]), (byte)(a[2] | ~m[2]), (byte)(a[3] | ~m[3]) }));
                }
            }
            foreach (var t in targets) { try { await udp.SendAsync(ask, ask.Length, new IPEndPoint(t, DiscoveryPort)); } catch { } }
            using var cts = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
            cts.CancelAfter(800);
            var r = await udp.ReceiveAsync(cts.Token);
            var p = Encoding.ASCII.GetString(r.Buffer).Split(' ');
            if (p.Length >= 2 && p[0] == "AFINCCAM!" && int.TryParse(p[1], out var port)) return $"{r.RemoteEndPoint.Address}:{port}";
        }
        catch { }
        return null;
    }

    /// <summary>Apaga ou acende a tela do telefone de verdade (so pelo cabo). A camera continua transmitindo.</summary>
    public async Task<bool> Screen(bool on)
    {
        if (_adb == null || !UsbSeen) return false;
        return await Tools.Run(_adb, 5000, "shell", "input", "keyevent", on ? "KEYCODE_WAKEUP" : "KEYCODE_SLEEP") != null;
    }

    /// <summary>Instala (ou atualiza) o app no telefone pelo cabo. Devolve a mensagem do adb.</summary>
    public async Task<string> InstallApk(string apk)
    {
        if (_adb == null) return "adb não encontrado";
        var o = await Tools.Run(_adb, 120000, "install", "-r", apk);
        return string.IsNullOrWhiteSpace(o) ? "sem resposta do telefone (o cabo está conectado e a depuração USB ligada?)" : o.Trim();
    }

    public void Dispose() { _stop.Cancel(); StopRelay(); }
}
