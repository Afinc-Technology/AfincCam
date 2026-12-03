using System.Runtime.InteropServices;
using System.Text.Json;

namespace AfincCam.App;

/// <summary>Preferencias do aplicativo, em %LOCALAPPDATA%\AfincCam\config.json (texto simples, editavel a mao).</summary>
public sealed class Config
{
    /// <summary>Saida de som do Windows onde tocar o microfone do telefone ("" = desligado).</summary>
    public string AudioDevice { get; set; } = "";
    /// <summary>Ao trocar de cena no OBS, aplica o preset que tiver o mesmo nome da cena.</summary>
    public bool ScenePresets { get; set; } = true;
    public bool HotkeysOn { get; set; } = true;
    /// <summary>Idioma do aplicativo: "pt" (padrao) ou "en".</summary>
    public string Lang { get; set; } = "pt";
    /// <summary>A camera do Windows tambem oferece 1920x1080.</summary>
    public bool Camera1080 { get; set; } = true;
    /// <summary>A camera do Windows tambem oferece os formatos em pe (576x1024 e 1152x2048).</summary>
    public bool CameraPortrait { get; set; } = false;
    /// <summary>Procurar o telefone tambem pela rede (Wi-Fi). Desligado, so o cabo USB.</summary>
    public bool Wifi { get; set; } = false;
    /// <summary>Atalho -> comando (o mesmo texto de http://127.0.0.1:8080/do?t=...).</summary>
    public Dictionary<string, string> Hotkeys { get; set; } = new()
    {
        ["Ctrl+Alt+Shift+R"] = Proto.Cmd.RecToggle,
        ["Ctrl+Alt+Shift+C"] = Proto.Cmd.CamToggle,
        ["Ctrl+Alt+Shift+L"] = Proto.Cmd.LensNext,
        ["Ctrl+Alt+Shift+F"] = Proto.Cmd.Photo,
        ["Ctrl+Alt+Shift+1"] = Proto.Cmd.PresetIndex + "&n=1",
        ["Ctrl+Alt+Shift+2"] = Proto.Cmd.PresetIndex + "&n=2",
        ["Ctrl+Alt+Shift+3"] = Proto.Cmd.PresetIndex + "&n=3",
        ["Ctrl+Alt+Shift+4"] = Proto.Cmd.PresetIndex + "&n=4",
    };

    public static string FilePath => Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "AfincCam", "config.json");
    private static readonly JsonSerializerOptions Json = new() { WriteIndented = true, Encoder = System.Text.Encodings.Web.JavaScriptEncoder.UnsafeRelaxedJsonEscaping };

    public static Config Load()
    {
        try { return JsonSerializer.Deserialize<Config>(File.ReadAllText(FilePath)) ?? new Config(); } catch { return new Config(); }
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(this, Json));
        }
        catch (Exception err) { Tools.Log("Config: " + err.GetType().Name + ": " + err.Message); }
    }

    /// <summary>Nome do comando para mostrar na lista de atalhos.</summary>
    public static string Describe(string cmd) => cmd switch
    {
        Proto.Cmd.RecToggle => L.T("gravar / parar"),
        Proto.Cmd.CamToggle => L.T("ligar / desligar a câmera"),
        Proto.Cmd.LensNext => L.T("próxima lente"),
        Proto.Cmd.Photo => L.T("foto"),
        _ when cmd.StartsWith(Proto.Cmd.PresetIndex + "&n=") => "preset " + cmd[(Proto.Cmd.PresetIndex.Length + 3)..],
        _ => cmd
    };
}

/// <summary>Atalhos de teclado que valem em qualquer programa (RegisterHotKey).</summary>
public sealed class Hotkeys : NativeWindow, IDisposable
{
    [DllImport("user32.dll")] private static extern bool RegisterHotKey(nint hWnd, int id, uint mods, uint vk);
    [DllImport("user32.dll")] private static extern bool UnregisterHotKey(nint hWnd, int id);
    private const int WM_HOTKEY = 0x0312;
    private readonly List<string> _commands = new();
    /// <summary>Atalhos que o Windows recusou (ja usados por outro programa) ou que nao deu para entender.</summary>
    public List<string> Failed { get; } = new();
    public event Action<string>? Pressed;

    public Hotkeys() => CreateHandle(new CreateParams());

    public void Set(IReadOnlyDictionary<string, string>? map)
    {
        for (int i = 0; i < _commands.Count; i++) UnregisterHotKey(Handle, i + 1);
        _commands.Clear(); Failed.Clear();
        if (map == null) return;
        foreach (var (combo, cmd) in map)
        {
            if (!Parse(combo, out uint mods, out uint vk)) { Failed.Add(combo); continue; }
            _commands.Add(cmd);
            if (!RegisterHotKey(Handle, _commands.Count, mods | 0x4000 /* sem repeticao */, vk)) Failed.Add(combo);
        }
    }

    private static bool Parse(string combo, out uint mods, out uint vk)
    {
        mods = 0; vk = 0;
        foreach (var raw in combo.Split('+', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries))
        {
            switch (raw.ToLowerInvariant())
            {
                case "ctrl": case "control": mods |= 2; break;
                case "alt": mods |= 1; break;
                case "shift": mods |= 4; break;
                case "win": mods |= 8; break;
                default:
                    if (raw.Length == 1 && char.IsLetterOrDigit(raw[0])) vk = char.ToUpperInvariant(raw[0]);
                    else if (Enum.TryParse<Keys>(raw, true, out var k)) vk = (uint)k;
                    else return false;
                    break;
            }
        }
        return vk != 0 && mods != 0;
    }

    protected override void WndProc(ref Message m)
    {
        if (m.Msg == WM_HOTKEY)
        {
            int i = (int)m.WParam - 1;
            if (i >= 0 && i < _commands.Count) { try { Pressed?.Invoke(_commands[i]); } catch (Exception err) { Tools.Log("Config: " + err.GetType().Name + ": " + err.Message); } }
        }
        base.WndProc(ref m);
    }

    public void Dispose() { Set(null); DestroyHandle(); }
}
