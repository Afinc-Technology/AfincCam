using System.Drawing.Drawing2D;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace AfincCam.App;

internal static class Program
{
    public const string Phone = "127.0.0.1:8080";       // o telefone, pelo tunel USB (adb forward) que o helper mantem

    [STAThread]
    private static void Main(string[] args)
    {
        // uma instancia so: abrir de novo apenas mostra o painel da que ja esta rodando
        using var single = new Mutex(true, "AfincCam.App.Single", out bool first);
        using var show = new EventWaitHandle(false, EventResetMode.AutoReset, "AfincCam.App.ShowPanel");
        if (!first) { show.Set(); return; }

        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext(startHidden: args.Contains("--tray"), show));
    }

    public static Icon MakeIcon()
    {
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

/// <summary>Icone na bandeja; cuida da camera do Windows e abre o painel.</summary>
internal sealed class TrayContext : ApplicationContext
{
    private readonly NotifyIcon _tray;
    private readonly ToolStripMenuItem _status = new("iniciando…") { Enabled = false };
    private readonly Feeder _feeder = new(Program.Phone);
    private readonly VirtualCamera _camera = new();
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 2000 };
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromMilliseconds(1200) };
    private readonly Control _ui = new();
    private readonly Icon _icon = Program.MakeIcon();
    private PanelForm? _panel;
    private int _missing = 99;
    private bool _polling;

    public bool PhonePresent => _missing == 0;

    public TrayContext(bool startHidden, EventWaitHandle show)
    {
        _ui.CreateControl();
        _ = _ui.Handle;

        var menu = new ContextMenuStrip();
        menu.Items.Add(_status);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Abrir painel", null, (_, _) => ShowPanel());
        menu.Items.Add("Sair", null, (_, _) => Quit());
        _tray = new NotifyIcon { Icon = _icon, Text = "Afinc Cam", Visible = true, ContextMenuStrip = menu };
        _tray.MouseClick += (_, e) => { if (e.Button == MouseButtons.Left) ShowPanel(); };

        try { _feeder.Start(); } catch (Exception e) { _status.Text = "porta 8093 ocupada: " + e.Message; }

        // outra copia do aplicativo foi aberta: mostra o painel desta
        var waiter = new Thread(() => { while (true) { show.WaitOne(); try { _ui.BeginInvoke(ShowPanel); } catch { return; } } }) { IsBackground = true };
        waiter.Start();

        _timer.Tick += async (_, _) => await Poll();
        _timer.Start();
        _ = Poll();
        if (!startHidden) ShowPanel();
    }

    /// <summary>O telefone esta respondendo? Com ele, a camera existe no Windows; sem ele, e removida.</summary>
    private async Task Poll()
    {
        if (_polling) return;
        _polling = true;
        try
        {
            bool ok;
            try { using var r = await _http.GetAsync($"http://{Program.Phone}/state"); ok = r.IsSuccessStatusCode; }
            catch { ok = false; }
            _missing = ok ? 0 : Math.Min(_missing + 1, 99);

            if (ok && !_camera.Active) _camera.Start();
            else if (_missing >= 3 && _camera.Active) _camera.Stop();

            string text = !ok ? "telefone desconectado"
                : !_camera.Active ? (_camera.Error ?? "câmera parada")
                : _feeder.Error != null ? "erro: " + _feeder.Error
                : _feeder.InUse ? "câmera em uso" : "câmera pronta";
            _status.Text = text;
            _tray.Text = ("Afinc Cam — " + text) is { Length: > 63 } t ? t[..63] : "Afinc Cam — " + text;
            _panel?.SetPhone(ok);
        }
        finally { _polling = false; }
    }

    private void ShowPanel()
    {
        if (_panel == null || _panel.IsDisposed) _panel = new PanelForm(_icon, PhonePresent);
        _panel.Show();
        if (_panel.WindowState == FormWindowState.Minimized) _panel.WindowState = FormWindowState.Normal;
        _panel.Activate();
    }

    private void Quit()
    {
        _timer.Stop();
        _camera.Stop();
        _feeder.Dispose();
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
        <div><div style="font-size:26px;color:#fff;font-weight:600;margin-bottom:10px">afinc<span style="color:#2D6BEB">.</span>cam</div>
        Conecte o telefone por USB<br>e abra o Afinc Cam nele.</div></body></html>
        """;
    private readonly WebView2 _web = new() { Dock = DockStyle.Fill };
    private bool _ready, _online, _showingDock;

    public PanelForm(Icon icon, bool phonePresent)
    {
        Text = "Afinc Cam";
        Icon = icon;
        BackColor = Color.FromArgb(11, 11, 12);
        StartPosition = FormStartPosition.Manual;
        var area = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 1280, 800);
        Size = new Size(Math.Min(460, area.Width), Math.Min(940, area.Height));
        Location = new Point(area.Right - Width, area.Top + (area.Height - Height) / 2);
        Controls.Add(_web);
        _online = phonePresent;
        Load += async (_, _) =>
        {
            try
            {
                var data = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AfincCam", "WebView2");
                var env = await CoreWebView2Environment.CreateAsync(null, data);
                await _web.EnsureCoreWebView2Async(env);
                _web.CoreWebView2.Settings.AreDefaultContextMenusEnabled = false;
                _web.CoreWebView2.Settings.IsStatusBarEnabled = false;
                _web.CoreWebView2.NavigationCompleted += (_, e) => { if (!e.IsSuccess && _showingDock) { _showingDock = false; _web.NavigateToString(Offline); } };
                _ready = true;
                Refresh2();
            }
            catch (Exception e) { MessageBox.Show(this, "O painel precisa do WebView2 Runtime (já vem no Windows 11).\n\n" + e.Message, "Afinc Cam"); }
        };
        // fechar a janela so esconde o painel; o aplicativo continua na bandeja cuidando da camera
        FormClosing += (_, e) => { if (e.CloseReason == CloseReason.UserClosing) { e.Cancel = true; Hide(); } };
    }

    public void SetPhone(bool online)
    {
        if (online == _online && (online == _showingDock)) return;
        _online = online;
        Refresh2();
    }

    private void Refresh2()
    {
        if (!_ready) return;
        if (_online && !_showingDock) { _showingDock = true; _web.CoreWebView2.Navigate($"http://{Program.Phone}/dock"); }
        else if (!_online && _showingDock) { _showingDock = false; _web.NavigateToString(Offline); }
        else if (!_online && _web.Source?.ToString() is null or "about:blank") _web.NavigateToString(Offline);
    }
}
