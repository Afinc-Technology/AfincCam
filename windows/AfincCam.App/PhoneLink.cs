using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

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

    private static string? _lastLog;
    /// <summary>Anota um problema em %LOCALAPPDATA%\AfincCam\afinccam.log (sem repetir a mesma linha em seguida).</summary>
    public static void Log(string message)
    {
        try
        {
            var line = message.Split('\n')[0].Trim();
            if (line == _lastLog) return;
            _lastLog = line;
            var dir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AfincCam");
            Directory.CreateDirectory(dir);
            var file = Path.Combine(dir, "afinccam.log");
            // o registro nao cresce sem fim: passando de 512 KB, fica so a metade mais recente
            var info = new FileInfo(file);
            if (info.Exists && info.Length > 512 * 1024)
            {
                var all = File.ReadAllLines(file);
                File.WriteAllLines(file, all.Skip(all.Length / 2));
            }
            File.AppendAllText(file, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss ") + message.Trim() + Environment.NewLine);
        }
        catch { }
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
/// Chaves de pareamento, uma por telefone. Ficam no perfil do usuario, cifradas pelo Windows (DPAPI): so esta
/// conta, neste computador, consegue le-las.
/// </summary>
public static class Tokens
{
    private static string FilePath => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AfincCam", "telefones.json");

    private static Dictionary<string, string> Load()
    {
        try { return JsonSerializer.Deserialize<Dictionary<string, string>>(File.ReadAllText(FilePath)) ?? new(); } catch { return new(); }
    }

    public static string? Get(string phoneId)
    {
        try
        {
            return Load().TryGetValue(phoneId, out var v)
                ? Encoding.UTF8.GetString(ProtectedData.Unprotect(Convert.FromBase64String(v), null, DataProtectionScope.CurrentUser)) : null;
        }
        catch { return null; }
    }

    public static void Set(string phoneId, string token)
    {
        try
        {
            var all = Load();
            all[phoneId] = Convert.ToBase64String(ProtectedData.Protect(Encoding.UTF8.GetBytes(token), null, DataProtectionScope.CurrentUser));
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(all));
        }
        catch (Exception err) { Tools.Log("PhoneLink: " + err.GetType().Name + ": " + err.Message); }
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
    public const int Port = Proto.HttpPort;
    private const int DiscoveryPort = Proto.DiscoveryPort;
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
    private volatile bool _relaySecure;     // o telefone tem o canal cifrado: o repasse fala com ele por la

    /// <summary>Procurar o telefone tambem pela rede. Desligado, so o cabo USB.</summary>
    public volatile bool WifiEnabled;

    /// <summary>A ligacao pela rede esta cifrada.</summary>
    public bool Secure => _mode == "Wi-Fi" && _relaySecure;
    private volatile string? _token;        // chave do pareamento, que o repasse apresenta ao telefone em cada conexao
    private string _wifiId = "";
    private int _lastStatus;

    /// <summary>Ha um telefone na rede, mas este computador ainda nao foi pareado com ele.</summary>
    public bool NeedsPairing { get; private set; }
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
            try { await Pass(); } catch (Exception e) { Tools.Log("ligacao: " + e); }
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

        if (host == null && !usb && !WifiEnabled) { StopRelay(); NeedsPairing = false; }
        else if (host == null && !usb)
        {
            if (_relay != null && await Alive(local)) { host = local; mode = "Wi-Fi"; NeedsPairing = false; }
            else if (_relay != null && _relaySecure && _lastStatus == 401) NeedsPairing = true;    // repasse de pe, esperando o codigo
            else
            {
                StopRelay();
                _wifiHost = await Discover();
                if (_wifiHost == null) NeedsPairing = false;
                else if (await Reaches(_wifiHost.Split(':')[0], SecureTunnel.Port))
                {
                    // canal cifrado: tudo, ate a pergunta "quem e voce" e o codigo do pareamento, passa pelo repasse local
                    _token = null;
                    if (StartRelay(_wifiHost.Split(':')[0] + ":" + SecureTunnel.Port, true))
                    {
                        _wifiId = await Hello(local);
                        _token = _wifiId.Length > 0 ? Tokens.Get(_wifiId) : null;
                        if (await Alive(local)) { host = local; mode = "Wi-Fi"; NeedsPairing = false; }
                        else NeedsPairing = _lastStatus == 401;
                    }
                }
                else
                {
                    // app antigo no telefone, sem o canal cifrado: como era antes
                    _wifiId = await Hello(_wifiHost);
                    _token = _wifiId.Length > 0 ? Tokens.Get(_wifiId) : null;
                    if (StartRelay(_wifiHost, false) && await Alive(local)) { host = local; mode = "Wi-Fi"; NeedsPairing = false; }
                    else NeedsPairing = _lastStatus == 401;        // o telefone respondeu, mas pede o codigo
                }
            }
        }
        else NeedsPairing = false;                                  // pelo cabo nao ha codigo

        if (host != null) { _misses = 0; _host = host; _mode = mode; }
        else if (++_misses >= 3) { _host = null; _mode = ""; _state = null; }
    }

    private async Task<bool> Alive(string host)
    {
        try
        {
            _lastStatus = 0;
            using var r = await _http.GetAsync($"http://{host}/state", _stop.Token);
            _lastStatus = (int)r.StatusCode;
            if (!r.IsSuccessStatusCode) return false;
            _state = await r.Content.ReadAsStringAsync(_stop.Token);
            return true;
        }
        catch { return false; }
    }

    private async Task<bool> Reaches(string ip, int port)
    {
        try
        {
            using var c = new TcpClient();
            using var cts = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
            cts.CancelAfter(700);
            await c.ConnectAsync(ip, port, cts.Token);
            return true;
        }
        catch { return false; }
    }

    /// <summary>Manda um comando simples ao telefone (o mesmo de /do?t=...): atalhos de teclado e preset por cena.</summary>
    public async Task Do(string command)
    {
        var host = _host;
        if (host == null) return;
        try { using var r = await _http.GetAsync($"http://{host}/do?t={command}", _stop.Token); } catch (Exception err) { Tools.Log("PhoneLink: " + err.GetType().Name + ": " + err.Message); }
    }

    /// <summary>O texto de diagnostico do telefone, ou null se ele nao respondeu.</summary>
    public async Task<string?> Diag()
    {
        var host = _host;
        if (host == null) return null;
        try { return await _http.GetStringAsync($"http://{host}/diag", _stop.Token); } catch { return null; }
    }

    /// <summary>Pergunta ao telefone quem ele e. Devolve o identificador, ou "" numa versao antiga do app.</summary>
    private async Task<string> Hello(string host)
    {
        try
        {
            using var doc = JsonDocument.Parse(await _http.GetStringAsync($"http://{host}/hello", _stop.Token));
            return doc.RootElement.TryGetProperty("id", out var id) ? id.GetString() ?? "" : "";
        }
        catch { return ""; }
    }

    /// <summary>Pareia com o telefone achado na rede usando o codigo que ele mostra. Devolve (deu certo, travado por tentativas).</summary>
    public async Task<(bool ok, bool locked)> Pair(string pin)
    {
        var host = _relay != null && _relaySecure ? $"127.0.0.1:{Port}" : _wifiHost;       // com o canal cifrado, o codigo vai por ele
        if (host == null) return (false, false);
        try
        {
            using var r = await _http.GetAsync($"http://{host}/pair?pin={Uri.EscapeDataString(pin)}", _stop.Token);
            using var doc = JsonDocument.Parse(await r.Content.ReadAsStringAsync(_stop.Token));
            var root = doc.RootElement;
            if (root.TryGetProperty("token", out var t) && t.GetString() is { Length: > 0 } token)
            {
                if (_wifiId.Length == 0) _wifiId = await Hello(host);
                if (_wifiId.Length > 0) Tokens.Set(_wifiId, token);
                _token = token;
                return (true, false);
            }
            return (false, root.TryGetProperty("locked", out var l) && l.GetBoolean());
        }
        catch { return (false, false); }
    }

    private bool StartRelay(string target, bool secure)
    {
        try
        {
            var l = new TcpListener(IPAddress.Loopback, Port);
            l.Start();
            _relay = l; _relayTarget = target; _relaySecure = secure;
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
                if (_relaySecure) { await SecureTunnel.Run(sa, sb, _token, _stop.Token); return; }
                // cada conexao e um pedido HTTP (ou a abertura de um WebSocket): a chave entra como cabecalho logo
                // depois da primeira linha, e daqui em diante os bytes so passam
                var tok = _token;
                if (tok != null)
                {
                    var line = new List<byte>(256);
                    int ch;
                    while ((ch = sa.ReadByte()) >= 0) { line.Add((byte)ch); if (ch == '\n' || line.Count > 8192) break; }
                    await sb.WriteAsync(line.ToArray(), _stop.Token);
                    await sb.WriteAsync(Encoding.ASCII.GetBytes($"X-Afc-Token: {tok}\r\n"), _stop.Token);
                }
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
            // No Windows, um "porta inacessivel" vindo de qualquer rede (adaptadores virtuais respondem assim ao
            // broadcast) derruba a leitura seguinte com erro; isto desliga esse comportamento.
            try { udp.Client.IOControl(unchecked((int)0x9800000C), new byte[] { 0, 0, 0, 0 }, null); } catch { }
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
            while (true)                                    // ate o tempo acabar: ignora o que nao for a resposta do telefone
            {
                UdpReceiveResult r;
                try { r = await udp.ReceiveAsync(cts.Token); }
                catch (SocketException) { continue; }
                var p = Encoding.ASCII.GetString(r.Buffer).Split(' ');
                if (p.Length >= 2 && p[0] == "AFINCCAM!" && int.TryParse(p[1], out var port)) return $"{r.RemoteEndPoint.Address}:{port}";
            }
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
        if (_adb == null) return L.T("adb não encontrado");
        var o = await Tools.Run(_adb, 120000, "install", "-r", apk);
        return string.IsNullOrWhiteSpace(o) ? L.T("sem resposta do telefone (o cabo está conectado e a depuração USB ligada?)") : o.Trim();
    }

    public void Dispose() { _stop.Cancel(); StopRelay(); }
}
