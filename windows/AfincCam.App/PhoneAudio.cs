using System.Net.WebSockets;
using NAudio.CoreAudioApi;
using NAudio.Wave;

namespace AfincCam.App;

/// <summary>
/// Toca o microfone do telefone numa saida de som do Windows, sem OBS. Apontada para um cabo de audio virtual
/// (por exemplo o "CABLE Input" do VB-CABLE), a outra ponta do cabo aparece como microfone no Meet, Teams e Zoom.
/// O Windows nao deixa um programa comum criar um microfone; por isso o cabo virtual.
/// </summary>
public sealed class PhoneAudio : IDisposable
{
    private readonly CancellationTokenSource _stop = new();
    private volatile string _device = "";
    private volatile string? _host;
    private int _generation;

    /// <summary>Esta tocando agora (ha audio chegando do telefone).</summary>
    public bool Playing { get; private set; }
    public string? Error { get; private set; }

    /// <summary>Saidas de som ativas: (id, nome).</summary>
    public static List<(string id, string name)> Devices()
    {
        var list = new List<(string, string)>();
        try
        {
            using var en = new MMDeviceEnumerator();
            foreach (var d in en.EnumerateAudioEndPoints(DataFlow.Render, DeviceState.Active)) { list.Add((d.ID, d.FriendlyName)); d.Dispose(); }
        }
        catch (Exception err) { Tools.Log("PhoneAudio: " + err.GetType().Name + ": " + err.Message); }
        return list;
    }

    public void Start() => _ = Task.Run(Loop);

    /// <summary>Qual saida usar ("" = desligado) e onde esta o telefone (null = sem telefone).</summary>
    public void Set(string device, string? host)
    {
        if (device == _device && host == _host) return;
        _device = device; _host = host;
        Interlocked.Increment(ref _generation);
    }

    private async Task Loop()
    {
        while (!_stop.IsCancellationRequested)
        {
            int gen = _generation;
            string dev = _device; string? host = _host;
            if (dev.Length > 0 && host != null)
            {
                try { await Play(dev, host, gen); Error = null; }
                catch (Exception e) { Error = e.Message; Tools.Log("som do telefone: " + e.Message); }
                Playing = false;
            }
            try { await Task.Delay(1500, _stop.Token); } catch { return; }
        }
    }

    private async Task Play(string deviceId, string host, int gen)
    {
        using var en = new MMDeviceEnumerator();
        using var device = en.GetDevice(deviceId);
        // o telefone manda PCM 16 bits, mono, 48 kHz, em blocos de 20 ms
        var buffer = new BufferedWaveProvider(new WaveFormat(48000, 16, 1)) { BufferDuration = TimeSpan.FromMilliseconds(400), DiscardOnBufferOverflow = true };
        using var output = new WasapiOut(device, AudioClientShareMode.Shared, true, 40);
        output.Init(buffer);
        using var ws = new ClientWebSocket();
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
        cts.CancelAfter(4000);
        await ws.ConnectAsync(new Uri($"ws://{host}/audio"), cts.Token);
        var data = new byte[1 << 16];
        long last = Environment.TickCount64;
        bool started = false;
        while (gen == _generation && ws.State == WebSocketState.Open && !_stop.IsCancellationRequested)
        {
            using var rt = CancellationTokenSource.CreateLinkedTokenSource(_stop.Token);
            rt.CancelAfter(3000);
            int n = 0; WebSocketReceiveResult r;
            try
            {
                do { r = await ws.ReceiveAsync(new ArraySegment<byte>(data, n, data.Length - n), rt.Token); n += r.Count; } while (!r.EndOfMessage && n < data.Length);
            }
            catch (OperationCanceledException)
            {
                // tres segundos sem nada: o microfone do telefone esta desligado; reconecta para continuar esperando
                if (_stop.IsCancellationRequested) return;
                Playing = false;
                return;
            }
            if (r.MessageType == WebSocketMessageType.Close) return;
            if (r.MessageType != WebSocketMessageType.Binary || n < 10 || data[0] != 3) continue;
            // se a fila passou de 200 ms, joga fora o acumulado para o som nao atrasar em relacao a imagem
            if (buffer.BufferedDuration.TotalMilliseconds > 200) buffer.ClearBuffer();
            buffer.AddSamples(data, 9, n - 9);
            if (!started) { output.Play(); started = true; }
            Playing = true;
            last = Environment.TickCount64;
        }
    }

    public void Dispose() => _stop.Cancel();
}
