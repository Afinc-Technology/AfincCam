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

        if (args.Contains("--autostart")) { try { Autostart.Enabled = true; } catch { } }
        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext(startHidden: args.Contains("--tray"), show));
    }

    /// <summary>O icone do proprio executavel (afinccam.ico); o desenho abaixo so entra se ele nao puder ser lido.</summary>
    public static Icon MakeIcon()
    {
        try { var exe = Environment.ProcessPath; if (exe != null) { var i = Icon.ExtractAssociatedIcon(exe); if (i != null) return i; } } catch { }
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
    private readonly ToolStripMenuItem _status = new("procurando o telefone…") { Enabled = false };
    private readonly ToolStripMenuItem _auto = new("Iniciar com o Windows") { CheckOnClick = true };
    private readonly ToolStripMenuItem _addObs = new("Adicionar a câmera ao OBS");
    private readonly ToolStripMenuItem _apk = new("Instalar o app no telefone (USB)");
    private readonly ToolStripMenuItem _scrOff = new("Apagar a tela do telefone (USB)");
    private readonly ToolStripMenuItem _scrOn = new("Acender a tela do telefone (USB)");
    private readonly PhoneLink _link = new();
    private readonly Feeder _feeder = new();
    private readonly WebDecoder _decoder;
    private readonly VirtualCamera _camera = new();
    private readonly ObsLink _obs = new();
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 500 };
    private readonly Control _ui = new();
    private readonly Icon _icon = Program.MakeIcon();
    private PanelForm? _panel;

    public TrayContext(bool startHidden, EventWaitHandle show)
    {
        _ui.CreateControl();
        _ = _ui.Handle;
        _decoder = new WebDecoder(_feeder);

        var menu = new ContextMenuStrip();
        menu.Items.Add(_status);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Abrir painel", null, (_, _) => ShowPanel());
        menu.Items.Add(_scrOff);
        menu.Items.Add(_scrOn);
        menu.Items.Add(_addObs);
        menu.Items.Add(_apk);
        menu.Items.Add(_auto);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Sair", null, (_, _) => Quit());
        try { _auto.Checked = Autostart.Enabled; } catch { }
        _auto.CheckedChanged += (_, _) => { try { Autostart.Enabled = _auto.Checked; } catch { } };
        _addObs.Click += async (_, _) =>
        {
            var host = _link.Host;
            MessageBox.Show(host == null ? "Conecte o telefone primeiro." : await _obs.AddSource(host), "Afinc Cam");
        };
        _apk.Click += async (_, _) => await InstallApk();
        _scrOff.Click += async (_, _) => await _link.Screen(false);
        _scrOn.Click += async (_, _) => await _link.Screen(true);
        _apk.Visible = _link.HasAdb && File.Exists(ApkPath);

        _tray = new NotifyIcon { Icon = _icon, Text = "Afinc Cam", Visible = true, ContextMenuStrip = menu };
        _tray.MouseClick += (_, e) => { if (e.Button == MouseButtons.Left) ShowPanel(); };

        try { _feeder.Start(); } catch (Exception e) { _status.Text = "porta 8093 ocupada: " + e.Message; }
        _link.Start();

        // outra copia do aplicativo foi aberta: mostra o painel desta
        var waiter = new Thread(() => { while (true) { show.WaitOne(); try { _ui.BeginInvoke(ShowPanel); } catch { return; } } }) { IsBackground = true };
        waiter.Start();

        _timer.Tick += (_, _) => Tick();
        _timer.Start();
        if (!startHidden) ShowPanel();
    }

    private static string ApkPath => Path.Combine(AppContext.BaseDirectory, "AfincCam.apk");

    /// <summary>Com o telefone presente, a camera existe no Windows; sem ele, e removida.</summary>
    private void Tick()
    {
        var host = _link.Host;
        if (host != null && !_camera.Active) _camera.Start();
        else if (host == null && _camera.Active) _camera.Stop();

        string text = host == null ? (_link.UsbSeen ? "telefone no USB: abra o Afinc Cam nele" : "procurando o telefone…")
            : !_camera.Active ? (_camera.Error ?? "câmera parada")
            : _decoder.Error != null ? "erro: " + _decoder.Error
            : (_feeder.InUse ? "câmera em uso" : "câmera pronta") + " · " + _link.Mode;
        _status.Text = text;
        string tip = "Afinc Cam — " + text;
        _tray.Text = tip.Length > 63 ? tip[..63] : tip;
        _panel?.SetPhone(host);
        _scrOff.Enabled = _scrOn.Enabled = _link.UsbSeen;
        // so decodifica enquanto algum programa esta usando a camera
        _decoder.Set(host != null && _feeder.Wanted ? host : null);
        _ = _obs.Sync(host, _link.State);
    }

    private async Task InstallApk()
    {
        _apk.Enabled = false;
        try
        {
            var r = await _link.InstallApk(ApkPath);
            MessageBox.Show(r.Contains("Success") ? "App instalado no telefone." :
                "Não foi possível instalar pelo cabo.\n\n" + r + "\n\nO telefone precisa estar com a depuração USB ligada (e, em Xiaomi, \"Instalar via USB\"). " +
                "Outra forma: copie o arquivo AfincCam.apk para o telefone e abra-o lá.", "Afinc Cam");
        }
        finally { _apk.Enabled = true; }
    }

    private void ShowPanel()
    {
        if (_panel == null || _panel.IsDisposed)
        {
            _panel = new PanelForm(_icon, _link.Host);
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
        _link.Dispose();
        _tray.Visible = false;
        _tray.Dispose();
        ExitThread();
    }
}

/// <summary>O painel de controle: a mesma pagina que o telefone serve para o dock do OBS, em janela propria.</summary>
internal sealed class PanelForm : Form
{
    private const string Offline = """
        <html><body style="margin:0;height:100vh;display:flex;align-items:center;justify-content:center;background:#0B0B0C;color:#9A9AA1;font:15px 'Segoe UI',sans-serif;text-align:center">
        <div style="max-width:320px;line-height:1.5"><div style="font-size:26px;color:#fff;font-weight:600;margin-bottom:14px">afinc<span style="color:#2D6BEB">.</span>cam</div>
        Abra o <b style="color:#fff">Afinc Cam</b> no telefone.<br><br>
        <span style="font-size:13px">Por <b>Wi-Fi</b>: telefone e computador na mesma rede.<br>
        Por <b>USB</b>: ligue a depuração USB no telefone e conecte o cabo.</span></div></body></html>
        """;
    private readonly WebView2 _web = new() { Dock = DockStyle.Fill };
    /// <summary>O painel pediu para apagar (false) ou acender (true) a tela do telefone.</summary>
    public event Action<bool>? ScreenRequested;
    private bool _ready;
    private string? _host, _shown = "?";

    public PanelForm(Icon icon, string? host)
    {
        Text = "Afinc Cam";
        Icon = icon;
        BackColor = Color.FromArgb(11, 11, 12);
        StartPosition = FormStartPosition.Manual;
        var area = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 1280, 800);
        Size = new Size(Math.Min(460, area.Width), Math.Min(940, area.Height));
        Location = new Point(area.Right - Width, area.Top + (area.Height - Height) / 2);
        Controls.Add(_web);
        _host = host;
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
                        if (m.ValueKind == System.Text.Json.JsonValueKind.Object && m.TryGetProperty("cmd", out var c) && c.GetString() == "screen")
                            ScreenRequested?.Invoke(m.GetProperty("on").GetBoolean());
                    }
                    catch { }
                };
                _web.CoreWebView2.NavigationCompleted += (_, e) => { if (!e.IsSuccess && _shown != null) { _shown = null; _web.NavigateToString(Offline); } };
                _ready = true;
                Apply();
            }
            catch (Exception e) { MessageBox.Show(this, "O painel precisa do WebView2 Runtime (já vem no Windows 11).\n\n" + e.Message, "Afinc Cam"); }
        };
        // fechar a janela so esconde o painel; o aplicativo continua na bandeja cuidando da camera
        FormClosing += (_, e) => { if (e.CloseReason == CloseReason.UserClosing) { e.Cancel = true; Hide(); } };
    }

    /// <summary>Endereco atual do telefone (ou null). O painel acompanha: USB, Wi-Fi ou a tela de espera.</summary>
    public void SetPhone(string? host)
    {
        _host = host;
        Apply();
    }

    private void Apply()
    {
        if (!_ready || _host == _shown) return;
        _shown = _host;
        if (_host != null) _web.CoreWebView2.Navigate($"http://{_host}/dock");
        else _web.NavigateToString(Offline);
    }
}
