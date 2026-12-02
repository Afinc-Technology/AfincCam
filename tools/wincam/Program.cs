// Afinc Cam como camera do Windows, sem o OBS aberto.
//
// O OBS instala um driver de camera virtual ("OBS Virtual Camera") que le os quadros de uma memoria
// compartilhada. Este programa recebe o video do telefone, decodifica com o ffmpeg e escreve nessa
// memoria, no mesmo formato que o OBS usa (shared-memory-queue.c do obs-studio). Qualquer programa
// que liste cameras (Teams, Meet, Zoom, Camera do Windows) passa a ver a imagem do telefone.
//
// Precisa de: OBS instalado (pelo driver; nao precisa estar aberto) e ffmpeg no PATH.
// Uso: afinccam-wincam [host:porta] [--size=1280x720] [--fps=30]
// So um programa por vez pode alimentar a camera: com este rodando, o "Iniciar camera virtual" do OBS nao liga.

using System.Diagnostics;
using System.IO.MemoryMappedFiles;
using System.Net.WebSockets;

const string QueueName = "OBSVirtualCamVideo";
const int FrameHeader = 32;
const uint StateStarting = 1, StateReady = 2, StateStopping = 3;

string host = args.FirstOrDefault(a => !a.StartsWith("--")) ?? Environment.GetEnvironmentVariable("AFINCCAM_HOST") ?? "127.0.0.1:8080";
int W = 1280, H = 720, fps = 30;
foreach (var a in args)
{
    if (a.StartsWith("--size=")) { var p = a[7..].Split('x'); if (p.Length == 2 && int.TryParse(p[0], out var w) && int.TryParse(p[1], out var h)) { W = w & ~1; H = h & ~1; } }
    if (a.StartsWith("--fps=") && int.TryParse(a[6..], out var f) && f is > 0 and <= 60) fps = f;
}

static int Align(int v) => (v + 31) & ~31;
void Log(string m) => Console.WriteLine($"{DateTime.Now:HH:mm:ss} {m}");

int frameSize = W * H * 3 / 2;
int[] offs = new int[3];
int size = Align(80);                                   // sizeof(struct queue_header)
for (int i = 0; i < 3; i++) { offs[i] = size; size = Align(size + frameSize + FrameHeader); }

using var stop = new CancellationTokenSource();
Console.CancelKeyPress += (_, e) => { e.Cancel = true; stop.Cancel(); };

// a fila so pode ter um dono; se o OBS estiver com a camera virtual ligada, espera ele soltar
MemoryMappedFile? mmf = null;
bool warned = false;
while (mmf == null && !stop.IsCancellationRequested)
{
    try { using var other = MemoryMappedFile.OpenExisting(QueueName, MemoryMappedFileRights.Read); if (!warned) { Log("a camera virtual ja esta em uso (OBS com a camera virtual ligada?). Esperando liberar..."); warned = true; } }
    catch (FileNotFoundException) { mmf = MemoryMappedFile.CreateNew(QueueName, size); }
    if (mmf == null) await Task.Delay(3000);
}
if (mmf == null) return;
using var view = mmf.CreateViewAccessor();
view.Write(8, StateStarting);
for (int i = 0; i < 3; i++) view.Write(12 + i * 4, (uint)offs[i]);
view.Write(24, 0u);                                     // SHARED_QUEUE_TYPE_VIDEO
view.Write(28, (uint)W);
view.Write(32, (uint)H);
view.Write(40, (ulong)(10_000_000 / fps));              // intervalo entre quadros, em unidades de 100 ns
Log($"camera \"OBS Virtual Camera\" pronta em {W}x{H} a {fps} fps; fonte: {host}");

object gate = new();
uint inc = 0;
byte[] last = new byte[frameSize];
bool haveLast = false;
long lastWrite = 0, lastData = 0;

void WriteFrame(byte[] nv12)
{
    lock (gate)
    {
        inc++;
        int off = offs[inc % 3];
        view.Write(off, (ulong)(Stopwatch.GetTimestamp() * (1_000_000_000.0 / Stopwatch.Frequency)));
        view.WriteArray(off + FrameHeader, nv12, 0, frameSize);
        view.Write(0, inc);
        view.Write(4, inc);
        view.Write(8, StateReady);
        if (!ReferenceEquals(nv12, last)) { Buffer.BlockCopy(nv12, 0, last, 0, frameSize); haveLast = true; }
        lastWrite = Environment.TickCount64;
    }
}

// o driver volta para a imagem de espera se parar de receber quadros novos; enquanto o telefone
// estiver conectado, repete o ultimo quadro nos intervalos
_ = Task.Run(async () =>
{
    while (!stop.IsCancellationRequested)
    {
        await Task.Delay(40);
        long now = Environment.TickCount64;
        if (haveLast && now - lastData < 3000 && now - lastWrite > 90) WriteFrame(last);
    }
});

async Task RunOnce()
{
    using var ws = new ClientWebSocket();
    using var connect = CancellationTokenSource.CreateLinkedTokenSource(stop.Token);
    connect.CancelAfter(4000);
    await ws.ConnectAsync(new Uri($"ws://{host}/stream"), connect.Token);
    Log("telefone conectado");

    // H.264 cru entra, NV12 no tamanho da camera sai; o que vier em pe ganha faixas pretas nos lados
    var psi = new ProcessStartInfo("ffmpeg")
    {
        RedirectStandardInput = true, RedirectStandardOutput = true, UseShellExecute = false, CreateNoWindow = true,
        Arguments = "-hide_banner -loglevel error -fflags nobuffer -flags low_delay -probesize 65536 -analyzeduration 0 " +
                    "-threads 2 -thread_type slice -f h264 -i pipe:0 " +
                    $"-vf \"scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2\" " +
                    "-fps_mode passthrough -pix_fmt nv12 -f rawvideo pipe:1"
    };
    using var ff = Process.Start(psi) ?? throw new InvalidOperationException("ffmpeg nao iniciou (esta no PATH?)");
    try
    {
        var reader = Task.Run(() =>
        {
            var o = ff.StandardOutput.BaseStream;
            var buf = new byte[frameSize];
            while (true)
            {
                int n = 0;
                while (n < frameSize) { int r = o.Read(buf, n, frameSize - n); if (r <= 0) return; n += r; }
                WriteFrame(buf);
            }
        });

        var stdin = ff.StandardInput.BaseStream;
        var rx = new byte[8 << 20];
        bool gotKey = false;
        while (ws.State == WebSocketState.Open && !stop.IsCancellationRequested && !ff.HasExited)
        {
            int len = 0;
            WebSocketReceiveResult r;
            do
            {
                r = await ws.ReceiveAsync(new ArraySegment<byte>(rx, len, rx.Length - len), stop.Token);
                len += r.Count;
            } while (!r.EndOfMessage && len < rx.Length);
            if (r.MessageType == WebSocketMessageType.Close) break;
            if (r.MessageType != WebSocketMessageType.Binary || len <= 9) continue;
            int type = rx[0];                               // 1 = keyframe (com SPS/PPS), 2 = quadro, 3 = audio
            if (type == 1) gotKey = true;
            if ((type == 1 || type == 2) && gotKey)
            {
                stdin.Write(rx, 9, len - 9);
                stdin.Flush();
                lastData = Environment.TickCount64;
            }
        }
    }
    finally
    {
        try { if (!ff.HasExited) ff.Kill(true); } catch { }
    }
}

while (!stop.IsCancellationRequested)
{
    try { await RunOnce(); Log("telefone desconectou"); }
    catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
    catch (Exception e) when (e is WebSocketException or OperationCanceledException or IOException) { }
    catch (Exception e) { Log("erro: " + e.Message); }
    try { await Task.Delay(1500, stop.Token); } catch { }
}
view.Write(8, StateStopping);
Log("encerrado");
