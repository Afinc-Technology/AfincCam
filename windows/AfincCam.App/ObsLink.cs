using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace AfincCam.App;

/// <summary>
/// Integracao opcional com o OBS (servidor WebSocket dele, porta 4455, sem senha). Mantem a fonte "Afinc Cam"
/// apontando para o telefone, no tamanho da transmissao (em pe ou deitado), e a recarrega quando a camera volta.
/// Sem OBS aberto, nao faz nada.
/// </summary>
public sealed class ObsLink
{
    public const string Source = "Afinc Cam";
    private static readonly Uri Obs = new("ws://127.0.0.1:4455");
    private string _applied = "";
    private bool _busy;

    private sealed class Session : IDisposable
    {
        private readonly ClientWebSocket _ws = new();
        private readonly byte[] _buf = new byte[1 << 20];
        private int _id;

        public async Task<bool> Open()
        {
            try
            {
                _ws.Options.AddSubProtocol("obswebsocket.json");
                using var cts = new CancellationTokenSource(1500);
                await _ws.ConnectAsync(Obs, cts.Token);
                var hello = await Read();
                if (hello?["op"]?.GetValue<int>() != 0) return false;
                if (hello["d"]?["authentication"] != null) return false;      // com senha nao da para entrar
                await Send(new JsonObject { ["op"] = 1, ["d"] = new JsonObject { ["rpcVersion"] = 1 } });
                return (await Read())?["op"]?.GetValue<int>() == 2;
            }
            catch { return false; }
        }

        private Task Send(JsonNode n) => _ws.SendAsync(Encoding.UTF8.GetBytes(n.ToJsonString()), WebSocketMessageType.Text, true, CancellationToken.None);

        private async Task<JsonNode?> Read()
        {
            using var cts = new CancellationTokenSource(3000);
            int len = 0;
            WebSocketReceiveResult r;
            do { r = await _ws.ReceiveAsync(new ArraySegment<byte>(_buf, len, _buf.Length - len), cts.Token); len += r.Count; } while (!r.EndOfMessage);
            return r.MessageType == WebSocketMessageType.Text ? JsonNode.Parse(Encoding.UTF8.GetString(_buf, 0, len)) : null;
        }

        /// <summary>Faz um pedido; devolve os dados da resposta, ou null se o OBS recusou.</summary>
        public async Task<JsonNode?> Request(string type, JsonObject? data = null)
        {
            string id = "r" + ++_id;
            await Send(new JsonObject { ["op"] = 6, ["d"] = new JsonObject { ["requestType"] = type, ["requestId"] = id, ["requestData"] = data ?? new JsonObject() } });
            while (true)
            {
                var m = await Read();
                if (m?["op"]?.GetValue<int>() != 7 || m["d"]?["requestId"]?.GetValue<string>() != id) continue;
                if (m["d"]?["requestStatus"]?["result"]?.GetValue<bool>() != true) return null;
                return m["d"]?["responseData"] ?? new JsonObject();
            }
        }

        public void Dispose() => _ws.Dispose();
    }

    /// <summary>Chamado a cada passada: ajusta a fonte se o endereco ou o tamanho da transmissao mudou.</summary>
    public async Task Sync(string? host, string? stateJson)
    {
        if (_busy) return;
        if (host == null || stateJson == null) { _applied = ""; return; }
        int w, h;
        try
        {
            using var doc = JsonDocument.Parse(stateJson);
            var live = doc.RootElement.GetProperty("live");
            w = live.GetProperty("w").GetInt32(); h = live.GetProperty("h").GetInt32();
        }
        catch { return; }
        string want = $"{host}|{w}x{h}";
        if (want == _applied || w <= 0) return;

        _busy = true;
        try
        {
            using var s = new Session();
            if (!await s.Open()) return;
            var cur = (await s.Request("GetInputSettings", new JsonObject { ["inputName"] = Source }))?["inputSettings"] as JsonObject;
            if (cur == null) { _applied = want; return; }           // OBS aberto, mas sem a nossa fonte: nada a fazer
            var next = (JsonObject)cur.DeepClone();
            next["width"] = w; next["height"] = h;
            // o endereco acompanha o telefone (USB ou Wi-Fi), mantendo o caminho e as opcoes que ja estavam na fonte
            string url = cur["url"]?.GetValue<string>() ?? "";
            string tail = Uri.TryCreate(url, UriKind.Absolute, out var u) && u.AbsolutePath.Contains("receiver") ? u.PathAndQuery : "/receiver";
            next["url"] = $"http://{host}{tail}";
            bool hostChanged = next["url"]!.GetValue<string>() != url;
            // o OBS so redimensiona a fonte de navegador com as configuracoes completas
            if (await s.Request("SetInputSettings", new JsonObject { ["inputName"] = Source, ["overlay"] = false, ["inputSettings"] = next }) == null) return;
            if (_applied == "" && !hostChanged)                     // a camera voltou: recarrega a pagina que estava parada
                await s.Request("PressInputPropertiesButton", new JsonObject { ["inputName"] = Source, ["propertyName"] = "refreshnocache" });
            _applied = want;
        }
        catch { }
        finally { _busy = false; }
    }

    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMilliseconds(1500) };
    private long _tallyAt;

    /// <summary>Cena que esta no programa do OBS (null sem OBS).</summary>
    public string? Scene { get; private set; }
    private bool _tallyBusy;

    /// <summary>
    /// Tally: a cada poucos segundos, avisa o telefone se a fonte esta no ar (na saida de programa do OBS).
    /// O aviso expira sozinho no telefone se deixar de ser renovado.
    /// </summary>
    public async Task Tally(string? host)
    {
        if (host == null || _tallyBusy || Environment.TickCount64 - _tallyAt < 2500) return;
        _tallyAt = Environment.TickCount64;
        _tallyBusy = true;
        try
        {
            bool on = false;
            string? scene = null;
            using (var s = new Session())
            {
                if (await s.Open())
                {
                    on = (await s.Request("GetSourceActive", new JsonObject { ["sourceName"] = Source }))?["videoActive"]?.GetValue<bool>() == true;
                    scene = (await s.Request("GetCurrentProgramScene"))?["currentProgramSceneName"]?.GetValue<string>();
                }
            }
            Scene = scene;
            using var r = await Http.GetAsync("http://" + host + "/tally?on=" + (on ? "1" : "0"));
        }
        catch { }
        finally { _tallyBusy = false; }
    }

    /// <summary>Cria a fonte "Afinc Cam" na cena atual do OBS. Devolve a mensagem para mostrar ao usuario.</summary>
    public async Task<string> AddSource(string host)
    {
        try
        {
            using var s = new Session();
            if (!await s.Open())
                return L.T("Não consegui falar com o OBS.\n\nAbra o OBS e, em Ferramentas → Configurações do servidor WebSocket, ligue o servidor na porta 4455 sem autenticação.");
            if (await s.Request("GetInputSettings", new JsonObject { ["inputName"] = Source }) != null)
                return L.T("A fonte \"Afinc Cam\" já existe no OBS.");
            var scene = (await s.Request("GetCurrentProgramScene"))?["currentProgramSceneName"]?.GetValue<string>();
            if (scene == null) return L.T("O OBS não informou a cena atual.");
            var settings = new JsonObject
            {
                ["is_local_file"] = false, ["url"] = $"http://{host}/receiver", ["width"] = 1280, ["height"] = 720,
                ["fps_custom"] = true, ["fps"] = 60, ["shutdown"] = false, ["restart_when_active"] = false, ["reroute_audio"] = true, ["css"] = ""
            };
            var ok = await s.Request("CreateInput", new JsonObject { ["sceneName"] = scene, ["inputName"] = Source, ["inputKind"] = "browser_source", ["inputSettings"] = settings });
            _applied = "";
            return ok != null
                ? string.Format(L.T("Fonte \"Afinc Cam\" criada na cena \"{0}\".\n\nPara os controles dentro do OBS: Docks → Docks de navegador personalizados → http://{1}/dock"), scene, host)
                : L.T("O OBS recusou criar a fonte.");
        }
        catch (Exception e) { return L.T("Erro ao falar com o OBS: ") + e.Message; }
    }
}
