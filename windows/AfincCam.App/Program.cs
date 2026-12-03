using System.Drawing.Drawing2D;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;
using Microsoft.Win32;

namespace AfincCam.App;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        // uma instancia so: abrir de novo apenas mostra o painel da que ja esta rodando
        using var single = new Mutex(true, "AfincCam.App.Single", out bool first);
        using var show = new EventWaitHandle(false, EventResetMode.AutoReset, "AfincCam.App.ShowPanel");
        if (!first) { show.Set(); return; }

        if (args.Contains("--autostart")) { try { Autostart.Enabled = true; } catch (Exception err) { Tools.Log("Program: " + err.GetType().Name + ": " + err.Message); } }
        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext(startHidden: args.Contains("--tray"), show));
    }

    /// <summary>O icone do proprio executavel (afinccam.ico); o desenho abaixo so entra se ele nao puder ser lido.</summary>
    public static Icon MakeIcon()
    {
        try { var exe = Environment.ProcessPath; if (exe != null) { var i = Icon.ExtractAssociatedIcon(exe); if (i != null) return i; } } catch (Exception err) { Tools.Log("Program: " + err.GetType().Name + ": " + err.Message); }
        using var bmp = new Bitmap(64, 64);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            using var path = new GraphicsPath();
            const int r = 14;
            path.AddArc(2, 2, r * 2, r * 2, 180, 90); path.AddArc(62 - r * 2, 2, r * 2, r * 2, 270, 90);
            path.AddArc(62 - r * 2, 62 - r * 2, r * 2, r * 2, 0, 90); path.AddArc(2, 62 - r * 2, r * 2, r * 2, 90, 90);
            path.CloseFigure();
            using var blue = new SolidBrush(Color.FromArgb(45, 107, 235));
            g.FillPath(blue, path);
            using var pen = new Pen(Color.White, 6);
            g.DrawEllipse(pen, 18, 18, 28, 28);
            g.FillEllipse(Brushes.White, 27, 27, 10, 10);
        }
        return Icon.FromHandle(bmp.GetHicon());
    }
}

/// <summary>Iniciar junto com o Windows (entrada do usuario atual no registro).</summary>
internal static class Autostart
{
    private const string Key = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string Name = "AfincCam";

    public static bool Enabled
    {
        get { using var k = Registry.CurrentUser.OpenSubKey(Key); return k?.GetValue(Name) != null; }
        set
        {
            using var k = Registry.CurrentUser.CreateSubKey(Key);
            if (value) k.SetValue(Name, $"\"{Environment.ProcessPath}\" --tray");
            else k.DeleteValue(Name, false);
        }
    }
}

/// <summary>Icone na bandeja: acha o telefone, cuida da camera do Windows, ajusta o OBS e abre o painel.</summary>
internal sealed class TrayContext : ApplicationContext
{
    private readonly NotifyIcon _tray;
    private readonly ToolStripMenuItem _status = new(L.T("procurando o telefone…")) { Enabled = false };
    private readonly ToolStripMenuItem _auto = new(L.T("Iniciar com o Windows")) { CheckOnClick = true };
    private readonly ToolStripMenuItem _addObs = new(L.T("Adicionar a câmera ao OBS"));
    private readonly ToolStripMenuItem _apk = new(L.T("Instalar o app no telefone (USB)"));
    private readonly ToolStripMenuItem _scrOff = new(L.T("Apagar a tela do telefone (USB)"));
    private readonly ToolStripMenuItem _scrOn = new(L.T("Acender a tela do telefone (USB)"));
    private readonly ToolStripMenuItem _sound = new(L.T("Som do telefone no Windows"));
    private readonly ToolStripMenuItem _scenePresets = new(L.T("Preset com o nome da cena do OBS")) { CheckOnClick = true };
    private readonly ToolStripMenuItem _hotkeysOn = new(L.T("Atalhos de teclado")) { CheckOnClick = true };
    private readonly ToolStripMenuItem _wifi = new(L.T("Conectar também por Wi-Fi")) { CheckOnClick = true };
    private readonly ToolStripMenuItem _formats = new(L.T("Formatos da câmera do Windows"));
    private readonly ToolStripMenuItem _lang = new(L.T("Idioma"));
    private readonly ToolStripMenuItem _f1080 = new("1920×1080") { CheckOnClick = true };
    private readonly ToolStripMenuItem _fPortrait = new(L.T("Em pé: 576×1024 e 1152×2048")) { CheckOnClick = true };
    private long _fpsLogAt;
    private readonly Config _config = Config.Load();
    private readonly Hotkeys _hotkeys = new();
    private readonly PhoneAudio _audio = new();
    private string? _lastScene;
    private readonly PhoneLink _link = new();
    private readonly Feeder _feeder = new();
    private readonly WebDecoder _decoder;
    private readonly VirtualCamera _camera = new();
    private readonly ObsLink _obs = new();
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 500 };
    private readonly Control _ui = new();
    private readonly Icon _icon = Program.MakeIcon();
    private PanelForm? _panel;
    private bool _pairNotified;

    public TrayContext(bool startHidden, EventWaitHandle show)
    {
        _ui.CreateControl();
        _ = _ui.Handle;
        _decoder = new WebDecoder(_feeder);
        _feeder.Wake += () => { try { _ui.BeginInvoke(() => _decoder.Set(_link.Host)); } catch { } };

        var menu = new ContextMenuStrip();
        menu.Items.Add(_status);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(L.T("Abrir painel"), null, (_, _) => ShowPanel());
        menu.Items.Add(_scrOff);
        menu.Items.Add(_scrOn);
        menu.Items.Add(_wifi);
        menu.Items.Add(_addObs);
        menu.Items.Add(_formats);
        menu.Items.Add(_sound);
        menu.Items.Add(_scenePresets);
        menu.Items.Add(_hotkeysOn);
        menu.Items.Add(L.T("Ver os atalhos…"), null, (_, _) => ShowHotkeys());
        menu.Items.Add(L.T("Copiar diagnóstico"), null, async (_, _) => await CopyDiagnostics());
        menu.Items.Add(_apk);
        menu.Items.Add(_auto);
        menu.Items.Add(_lang);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(L.T("Sair"), null, (_, _) => Quit());
        try { _auto.Checked = Autostart.Enabled; } catch (Exception err) { Tools.Log("Program: " + err.GetType().Name + ": " + err.Message); }
        _auto.CheckedChanged += (_, _) => { try { Autostart.Enabled = _auto.Checked; } catch (Exception err) { Tools.Log("Program: " + err.GetType().Name + ": " + err.Message); } };
        _addObs.Click += async (_, _) =>
        {
            var host = _link.Host;
            MessageBox.Show(host == null ? L.T("Conecte o telefone primeiro.") : await _obs.AddSource(host), "Afinc Cam");
        };
        _apk.Click += async (_, _) => await InstallApk();
        _scrOff.Click += async (_, _) => await _link.Screen(false);
        _scrOn.Click += async (_, _) => await _link.Screen(true);
        _apk.Visible = _link.HasAdb && File.Exists(ApkPath);

        // som do telefone: a lista de saidas e montada na hora de abrir o menu
        _sound.DropDownItems.Add("…");
        _sound.DropDownOpening += (_, _) => FillSound();
        _wifi.Checked = _config.Wifi; _link.WifiEnabled = _config.Wifi;
        _wifi.CheckedChanged += (_, _) => { _config.Wifi = _wifi.Checked; _config.Save(); _link.WifiEnabled = _wifi.Checked; };
        // Formatos da camera: 1280x720 sempre. Os em pe so se marcados: muitos programas escolhem sozinhos o maior
        // formato que a camera oferece, e acabariam numa imagem em pe com faixas pretas sem ninguem ter pedido.
        _formats.DropDownItems.Add(new ToolStripMenuItem(L.T("1280×720 (sempre)")) { Checked = true, Enabled = false });
        _formats.DropDownItems.Add(_f1080); _formats.DropDownItems.Add(_fPortrait);
        _f1080.Checked = _config.Camera1080; _fPortrait.Checked = _config.CameraPortrait;
        void ApplyFormats(bool restart)
        {
            _feeder.FormatMask = 1 | (_config.Camera1080 ? 2 : 0) | (_config.CameraPortrait ? 12 : 0);
            if (restart && _camera.Active) _camera.Stop();          // a camera e recriada na proxima passada, ja com a lista nova
        }
        ApplyFormats(false);
        _f1080.CheckedChanged += (_, _) => { _config.Camera1080 = _f1080.Checked; _config.Save(); ApplyFormats(true); };
        _fPortrait.CheckedChanged += (_, _) => { _config.CameraPortrait = _fPortrait.Checked; _config.Save(); ApplyFormats(true); };
        // idioma: guarda a escolha e reabre o aplicativo, que le o idioma ao iniciar
        foreach (var (code, name) in new[] { ("pt", "PT-BR"), ("en", "EN") })
        {
            var it = new ToolStripMenuItem(name) { Checked = L.En == (code == "en") };
            it.Click += (_, _) =>
            {
                if (L.En == (code == "en")) return;
                _config.Lang = code; _config.Save();
                _tray.Visible = false;
                Application.Restart(); Environment.Exit(0);
            };
            _lang.DropDownItems.Add(it);
        }
        _scenePresets.Checked = _config.ScenePresets;
        _scenePresets.CheckedChanged += (_, _) => { _config.ScenePresets = _scenePresets.Checked; _config.Save(); };
        _hotkeysOn.Checked = _config.HotkeysOn;
        _hotkeysOn.CheckedChanged += (_, _) => { _config.HotkeysOn = _hotkeysOn.Checked; _config.Save(); _hotkeys.Set(_config.HotkeysOn ? _config.Hotkeys : null); };
        _hotkeys.Pressed += cmd => _ = _link.Do(cmd);
        _hotkeys.Set(_config.HotkeysOn ? _config.Hotkeys : null);
        if (!File.Exists(Config.FilePath)) _config.Save();           // deixa o arquivo pronto para quem quiser trocar os atalhos
        _audio.Start();

        _tray = new NotifyIcon { Icon = _icon, Text = "Afinc Cam", Visible = true, ContextMenuStrip = menu };
        _tray.MouseClick += (_, e) => { if (e.Button == MouseButtons.Left) ShowPanel(); };

        try { _feeder.Start(); } catch (Exception e) { _status.Text = L.T("porta 8093 ocupada: ") + e.Message; }
        _link.Start();

        // outra copia do aplicativo foi aberta: mostra o painel desta
        var waiter = new Thread(() => { while (true) { show.WaitOne(); try { _ui.BeginInvoke(ShowPanel); } catch { return; } } }) { IsBackground = true };
        waiter.Start();

        _timer.Tick += (_, _) => Tick();
        _timer.Start();
        if (!startHidden) ShowPanel();
        // diagnostico: "--show-menu" abre o menu da bandeja sozinho, tres segundos depois de iniciar (para conferir os textos)
        if (Environment.GetCommandLineArgs().Contains("--show-menu"))
        {
            var once = new System.Windows.Forms.Timer { Interval = 3000 };
            once.Tick += (_, _) => { once.Stop(); menu.Show(Cursor.Position); };
            once.Start();
        }
    }

    private static string ApkPath => Path.Combine(AppContext.BaseDirectory, "AfincCam.apk");

    /// <summary>Com o telefone presente, a camera existe no Windows; sem ele, e removida.</summary>
    private void Tick()
    {
        var host = _link.Host;
        if (host != null && !_camera.Active) _camera.Start();
        else if (host == null && _camera.Active) _camera.Stop();

        bool pairing = host == null && _link.NeedsPairing;
        if (pairing && !_pairNotified)
        {
            // achou o telefone na rede, mas falta o codigo: abre o painel ja na tela de digitar
            _pairNotified = true;
            ShowPanel();
        }
        else if (!pairing) _pairNotified = false;

        string text = pairing ? L.T("telefone na rede: digite o código no painel") : host == null ? (_link.UsbSeen ? L.T("telefone no USB: abra o Afinc Cam nele") : _config.Wifi ? L.T("procurando o telefone…") : L.T("conecte o telefone pelo cabo USB"))
            : !_camera.Active ? (_camera.Error ?? L.T("câmera parada"))
            : _decoder.Error != null ? L.T("erro: ") + _decoder.Error
            : (_feeder.InUse ? L.T("em uso") + $" {AfincCam.Source.Shared.FormatW[_feeder.Format]}×{AfincCam.Source.Shared.FormatH[_feeder.Format]} {_feeder.RealFps} fps" : L.T("câmera pronta")) + " · " + _link.Mode + (_link.Secure ? L.T(" cifrado") : "");
        // anota de tempos em tempos como a camera esta rendendo, para dar para conferir depois
        if (host != null && _feeder.InUse && Environment.TickCount64 - _fpsLogAt > 15000)
        {
            _fpsLogAt = Environment.TickCount64;
            Tools.Log($"camera em uso: {AfincCam.Source.Shared.FormatW[_feeder.Format]}x{AfincCam.Source.Shared.FormatH[_feeder.Format]}, {_feeder.RealFps} quadros/s as {DateTime.Now:HH:mm:ss}");
        }
        _status.Text = text;
        string tip = "Afinc Cam — " + text;
        _tray.Text = tip.Length > 63 ? tip[..63] : tip;
        _panel?.SetState(host, pairing);
        _scrOff.Enabled = _scrOn.Enabled = _link.UsbSeen;
        // so decodifica enquanto algum programa esta usando a camera
        _decoder.PhoneThere = host != null;
        _decoder.Set(host != null && _feeder.Wanted ? host : null);
        _ = _obs.Sync(host, _link.State);
        _ = _obs.Tally(host);

        // som do telefone no Windows: precisa do microfone do telefone ligado na transmissao
        _audio.Set(_config.AudioDevice, host);
        if (host != null && _config.AudioDevice.Length > 0 && !_micAsked && StateBool("micLive") == false) { _micAsked = true; _ = _link.Do(Proto.Cmd.Set + "&k=micLive&v=true"); }
        if (host == null) _micAsked = false;

        // trocou a cena no OBS: se existe um preset com o mesmo nome, aplica
        var scene = _obs.Scene;
        if (scene != _lastScene)
        {
            _lastScene = scene;
            if (scene != null && host != null && _config.ScenePresets)
            {
                var preset = PresetNames().FirstOrDefault(p => string.Equals(p.Trim(), scene.Trim(), StringComparison.OrdinalIgnoreCase));
                if (preset != null) _ = _link.Do(Proto.Cmd.PresetLoad + "&name=" + Uri.EscapeDataString(preset));
            }
        }
    }

    private bool _micAsked;

    private bool? StateBool(string key)
    {
        try
        {
            using var doc = System.Text.Json.JsonDocument.Parse(_link.State ?? "");
            return doc.RootElement.GetProperty("s").GetProperty(key).GetBoolean();
        }
        catch { return null; }
    }

    private List<string> PresetNames()
    {
        try
        {
            using var doc = System.Text.Json.JsonDocument.Parse(_link.State ?? "");
            return doc.RootElement.GetProperty("presets").EnumerateObject().Select(p => p.Name).ToList();
        }
        catch { return new(); }
    }

    private void FillSound()
    {
        _sound.DropDownItems.Clear();
        void Add(string id, string name)
        {
            var it = new ToolStripMenuItem(name) { Checked = _config.AudioDevice == id };
            it.Click += (_, _) => { _config.AudioDevice = id; _config.Save(); _micAsked = false; };
            _sound.DropDownItems.Add(it);
        }
        Add("", L.T("Desligado"));
        var devices = PhoneAudio.Devices();
        foreach (var (id, name) in devices) Add(id, name);
        _sound.DropDownItems.Add(new ToolStripSeparator());
        bool cable = devices.Any(d => d.name.Contains("CABLE", StringComparison.OrdinalIgnoreCase) || d.name.Contains("VoiceMeeter", StringComparison.OrdinalIgnoreCase));
        _sound.DropDownItems.Add(new ToolStripMenuItem(cable
            ? L.T("Escolha o cabo virtual (CABLE Input): a outra ponta vira o microfone")
            : L.T("Para virar microfone no Meet/Teams, instale um cabo de áudio virtual (ex.: VB-CABLE)")) { Enabled = false });
    }

    /// <summary>
    /// Junta num texto o que ajuda a entender um problema (versao, Windows, estado, o fim do registro do aplicativo e
    /// o diagnostico do telefone) e poe na area de transferencia.
    /// </summary>
    private async Task CopyDiagnostics()
    {
        var sb = new System.Text.StringBuilder();
        sb.AppendLine("Afinc Cam para Windows " + (System.Reflection.Assembly.GetExecutingAssembly().GetName().Version?.ToString(3) ?? "?"));
        sb.AppendLine("Windows: " + Environment.OSVersion.Version + " | idioma: " + (L.En ? "en" : "pt"));
        sb.AppendLine("Estado: " + _status.Text);
        sb.AppendLine("Camera: " + (_camera.Active ? "criada" : "nao criada") + (_camera.Error != null ? " (" + _camera.Error + ")" : "") + " | formatos: " + _feeder.FormatMask + " | em uso: " + _feeder.InUse);
        sb.AppendLine("Ligacao: " + (_link.Host ?? "sem telefone") + " " + _link.Mode + (_link.Secure ? " cifrado" : "") + " | adb: " + _link.HasAdb + " | USB: " + _link.UsbSeen);
        sb.AppendLine();
        sb.AppendLine("Registro do aplicativo (fim):");
        try
        {
            var log = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AfincCam", "afinccam.log");
            foreach (var line in File.ReadLines(log).TakeLast(40)) sb.AppendLine("  " + line);
        }
        catch { sb.AppendLine("  (sem registro)"); }
        sb.AppendLine();
        sb.AppendLine("Telefone:");
        sb.AppendLine(await _link.Diag() ?? "  (sem resposta do telefone)");
        try { Clipboard.SetText(sb.ToString()); MessageBox.Show(L.T("Diagnóstico copiado. Cole onde for enviar."), "Afinc Cam"); }
        catch (Exception e) { MessageBox.Show(L.T("Não consegui copiar: ") + e.Message, "Afinc Cam"); }
    }

    private void ShowHotkeys()
    {
        var lines = _config.Hotkeys.Select(k => $"{k.Key}   →   {Config.Describe(k.Value)}" + (_hotkeys.Failed.Contains(k.Key) ? L.T("   (em uso por outro programa)") : ""));
        MessageBox.Show((_config.HotkeysOn ? "" : L.T("Os atalhos estão desligados no menu.\n\n")) + string.Join("\n", lines) +
            L.T("\n\nPara trocar, edite o arquivo abaixo e reabra o Afinc Cam:\n") + Config.FilePath +
            L.T("\n\nBotões externos (Stream Deck etc.) podem chamar o mesmo comando por endereço, por exemplo:\nhttp://127.0.0.1:8080/do?t=rec_toggle"), L.T("Afinc Cam — atalhos"));
    }

    private async Task InstallApk()
    {
        _apk.Enabled = false;
        try
        {
            var r = await _link.InstallApk(ApkPath);
            MessageBox.Show(r.Contains("Success") ? L.T("App instalado no telefone.") :
                r.Contains("UPDATE_INCOMPATIBLE") ? L.T("O telefone tem uma versão anterior do Afinc Cam, assinada com outra chave (até a 1.6.0).\n\nDesinstale o Afinc Cam do telefone e instale de novo. Os presets e o pareamento se perdem; as gravações e as fotos ficam.") :
                L.T("Não foi possível instalar pelo cabo.\n\n") + r + L.T("\n\nO telefone precisa estar com a depuração USB ligada (e, em Xiaomi, \"Instalar via USB\"). ") +
                L.T("Outra forma: copie o arquivo AfincCam.apk para o telefone e abra-o lá."), "Afinc Cam");
        }
        finally { _apk.Enabled = true; }
    }

    private void ShowPanel()
    {
        if (_panel == null || _panel.IsDisposed)
        {
            _panel = new PanelForm(_icon, _link.Host, _link.NeedsPairing);
            _panel.PairRequested += async pin => { var (ok, locked) = await _link.Pair(pin); if (!ok) _panel?.PairFailed(locked); };
            _panel.ScreenRequested += on => _ = _link.Screen(on);
        }
        _panel.Show();
        if (_panel.WindowState == FormWindowState.Minimized) _panel.WindowState = FormWindowState.Normal;
        _panel.Activate();
    }

    private void Quit()
    {
        _timer.Stop();
        _camera.Stop();
        _decoder.Dispose();
        _feeder.Dispose();
        _hotkeys.Dispose();
        _audio.Dispose();
        _link.Dispose();
        _tray.Visible = false;
        _tray.Dispose();
        ExitThread();
    }
}

/// <summary>O painel de controle: a mesma pagina que o telefone serve para o dock do OBS, em janela propria.</summary>
internal sealed class PanelForm : Form
{
    private static string Offline => L.En ? OfflineEn : OfflinePt;
    private static string PairPage => L.En ? PairPageEn : PairPagePt;
    private const string OfflineEn = """
        <html><body style="margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#0B0B0C;color:#9A9AA1;font:15px 'Segoe UI',sans-serif;text-align:center">
        <div style="max-width:320px;line-height:1.5"><div style="font-size:26px;color:#fff;font-weight:600;margin-bottom:14px">afinc<span style="color:#2D6BEB">.</span>cam</div>
        Open <b style="color:#fff">Afinc Cam</b> on the phone.<br><br>
        <span style="font-size:13px">By <b>USB</b>: turn on USB debugging on the phone and connect the cable.<br>
        By <b>Wi-Fi</b> (optional): turn it on under CONNECTION on the phone and check<br>"Also connect over Wi-Fi" on the tray icon.</span></div></body></html>
        """;
    private const string PairPageEn = """
        <html><body style="margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#0B0B0C;color:#A9A9B0;font:14px/1.5 'Segoe UI',sans-serif">
        <main style="width:300px"><div style="font-size:26px;color:#fff;font-weight:600;margin-bottom:14px">afinc<span style="color:#2D6BEB">.</span>cam</div>
        Phone found on the network.<br>Type the 6-digit code shown on its screen.
        <form id="f"><input id="p" inputmode="numeric" maxlength="6" autocomplete="off" autofocus style="width:100%;box-sizing:border-box;margin:14px 0 10px;padding:11px 12px;
          background:transparent;color:#fff;border:1px solid #36363C;border-radius:5px;font:500 24px Consolas,monospace;letter-spacing:.3em;text-align:center;outline:none">
        <button style="width:100%;padding:10px;background:#F2F2F3;color:#0B0B0C;border:0;border-radius:5px;font:600 13px 'Segoe UI',sans-serif;cursor:pointer">Connect</button></form>
        <div id="m" style="min-height:20px;margin-top:10px;font-size:12px;color:#D8443A"></div>
        <div style="margin-top:14px;font-size:12px;color:#6C6C74">Over the USB cable no code is needed.</div></main>
        <script>
        const m = document.getElementById('m');
        document.getElementById('f').addEventListener('submit', e => { e.preventDefault();
          const pin = document.getElementById('p').value.replace(/\D/g, '');
          if (pin.length !== 6) { m.textContent = 'It has 6 digits.'; return; }
          m.style.color = '#A9A9B0'; m.textContent = 'Connecting…';
          chrome.webview.postMessage({cmd: 'pair', pin}); });
        function pairFailed(locked) { m.style.color = '#D8443A'; m.textContent = locked ? 'Too many attempts. Wait a minute.' : 'Wrong code.'; }
        </script></body></html>
        """;
    private const string OfflinePt = """
        <html><body style="margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#0B0B0C;color:#9A9AA1;font:15px 'Segoe UI',sans-serif;text-align:center">
        <div style="max-width:320px;line-height:1.5"><div style="font-size:26px;color:#fff;font-weight:600;margin-bottom:14px">afinc<span style="color:#2D6BEB">.</span>cam</div>
        Abra o <b style="color:#fff">Afinc Cam</b> no telefone.<br><br>
        <span style="font-size:13px">Por <b>USB</b>: ligue a depuração USB no telefone e conecte o cabo.<br>
        Por <b>Wi-Fi</b> (opcional): ligue em CONEXÃO no telefone e marque<br>L.T("Conectar também por Wi-Fi") no ícone da bandeja.</span></div></body></html>
        """;
    private readonly WebView2 _web = new() { Dock = DockStyle.Fill };
    /// <summary>O painel pediu para apagar (false) ou acender (true) a tela do telefone.</summary>
    public event Action<bool>? ScreenRequested;
    /// <summary>O usuario digitou o codigo de pareamento.</summary>
    public event Action<string>? PairRequested;
    private const string PairKey = "#parear";
    private const string PairPagePt = """
        <html><body style="margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#0B0B0C;color:#A9A9B0;font:14px/1.5 'Segoe UI',sans-serif">
        <main style="width:300px"><div style="font-size:26px;color:#fff;font-weight:600;margin-bottom:14px">afinc<span style="color:#2D6BEB">.</span>cam</div>
        Telefone encontrado na rede.<br>Digite o código de 6 dígitos que aparece na tela dele.
        <form id="f"><input id="p" inputmode="numeric" maxlength="6" autocomplete="off" autofocus style="width:100%;box-sizing:border-box;margin:14px 0 10px;padding:11px 12px;
          background:transparent;color:#fff;border:1px solid #36363C;border-radius:5px;font:500 24px Consolas,monospace;letter-spacing:.3em;text-align:center;outline:none">
        <button style="width:100%;padding:10px;background:#F2F2F3;color:#0B0B0C;border:0;border-radius:5px;font:600 13px 'Segoe UI',sans-serif;cursor:pointer">Conectar</button></form>
        <div id="m" style="min-height:20px;margin-top:10px;font-size:12px;color:#D8443A"></div>
        <div style="margin-top:14px;font-size:12px;color:#6C6C74">Pelo cabo USB não precisa de código.</div></main>
        <script>
        const m = document.getElementById('m');
        document.getElementById('f').addEventListener('submit', e => { e.preventDefault();
          const pin = document.getElementById('p').value.replace(/\D/g, '');
          if (pin.length !== 6) { m.textContent = 'São 6 dígitos.'; return; }
          m.style.color = '#A9A9B0'; m.textContent = 'Conectando…';
          chrome.webview.postMessage({cmd: 'pair', pin}); });
        function pairFailed(locked) { m.style.color = '#D8443A'; m.textContent = locked ? 'Muitas tentativas. Espere um minuto.' : 'Código incorreto.'; }
        </script></body></html>
        """;
    private bool _ready, _pairing;
    private string? _host, _shown = "?";

    public PanelForm(Icon icon, string? host, bool pairing)
    {
        Text = "Afinc Cam";
        Icon = icon;
        BackColor = Color.FromArgb(11, 11, 12);
        StartPosition = FormStartPosition.Manual;
        var area = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 1280, 800);
        Size = new Size(Math.Min(460, area.Width), Math.Min(940, area.Height));
        Location = new Point(area.Right - Width, area.Top + (area.Height - Height) / 2);
        Controls.Add(_web);
        _host = host; _pairing = pairing;
        Load += async (_, _) =>
        {
            try
            {
                var env = await CoreWebView2Environment.CreateAsync(null, WebDecoder.DataFolder);
                await _web.EnsureCoreWebView2Async(env);
                _web.CoreWebView2.Settings.AreDefaultContextMenusEnabled = false;
                _web.CoreWebView2.Settings.IsStatusBarEnabled = false;
                _web.CoreWebView2.WebMessageReceived += (_, e) =>
                {
                    try
                    {
                        using var doc = System.Text.Json.JsonDocument.Parse(e.WebMessageAsJson);
                        var m = doc.RootElement;
                        if (m.ValueKind != System.Text.Json.JsonValueKind.Object || !m.TryGetProperty("cmd", out var c)) return;
                        if (c.GetString() == "screen") ScreenRequested?.Invoke(m.GetProperty("on").GetBoolean());
                        else if (c.GetString() == "pair") PairRequested?.Invoke(m.GetProperty("pin").GetString() ?? "");
                    }
                    catch (Exception err) { Tools.Log("Program: " + err.GetType().Name + ": " + err.Message); }
                };
                _web.CoreWebView2.NavigationCompleted += (_, e) => { if (!e.IsSuccess && _shown != null) { _shown = null; _web.NavigateToString(Offline); } };
                _ready = true;
                Apply();
            }
            catch (Exception e) { MessageBox.Show(this, L.T("O painel precisa do WebView2 Runtime (já vem no Windows 11).\n\n") + e.Message, "Afinc Cam"); }
        };
        // fechar a janela so esconde o painel; o aplicativo continua na bandeja cuidando da camera
        FormClosing += (_, e) => { if (e.CloseReason == CloseReason.UserClosing) { e.Cancel = true; Hide(); } };
    }

    /// <summary>Endereco atual do telefone (ou null). O painel acompanha: USB, Wi-Fi ou a tela de espera.</summary>
    public void SetState(string? host, bool pairing)
    {
        _host = host; _pairing = pairing;
        Apply();
    }

    /// <summary>O telefone recusou o codigo.</summary>
    public void PairFailed(bool locked)
    {
        try { if (_ready && _shown == PairKey) _ = _web.CoreWebView2.ExecuteScriptAsync($"pairFailed({(locked ? "true" : "false")})"); } catch (Exception err) { Tools.Log("Program: " + err.GetType().Name + ": " + err.Message); }
    }

    private void Apply()
    {
        var key = _host ?? (_pairing ? PairKey : null);
        if (!_ready || key == _shown) return;
        _shown = key;
        if (_host != null) _web.CoreWebView2.Navigate($"http://{_host}/dock");
        else _web.NavigateToString(_pairing ? PairPage : Offline);
    }
}
