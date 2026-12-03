package br.com.afinc.cam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor

/**
 * Camera2 -> SurfaceTexture -> OpenGL (desfoque de fundo, cor, nitidez) -> MediaCodec H.264 -> Server.
 * Tudo configurado para latencia minima: sem B-frames, sem buffer, timestamp do sensor carregado ate o receiver.
 */
class CamEngine(
    private val ctx: Context,
    private val server: Server,
    private val s: Settings,
    private val onChange: () -> Unit
) {
    private val tag = "AfincCam"
    private val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val engT = HandlerThread("afc-eng").apply { start() }
    private val eng = Handler(engT.looper)
    private val encT = HandlerThread("afc-enc").apply { start() }
    private val encH = Handler(encT.looper)
    private val segT = HandlerThread("afc-seg").apply { start() }
    private val segH = Handler(segT.looper)
    private val segExec = Executor { segH.post(it) }
    /** Cameras que este aparelho expoe (descobertas, nao fixas). */
    val lenses: List<Lens> by lazy { Lenses.discover(cm) }
    val mic = Mic(ctx)
    val recorder = Recorder(ctx, mic)

    // monitor na tela do telefone + assistentes (so no monitor; nunca vao para a transmissao)
    private var prevSurface: Surface? = null
    private var eglPrev: EGLSurface = EGL14.EGL_NO_SURFACE
    private var eglCfg: EGLConfig? = null
    private var prevW = 0
    private var prevH = 0
    @Volatile var peaking = false
    @Volatile var zebra = false
    @Volatile var falseColor = false
    /** Luminancia (0..1) a partir da qual a zebra aparece. */
    @Volatile var zebraLevel = 0.94f
    /** Lupa: o monitor mostra a imagem ampliada em volta do ponto de foco (ou do centro). */
    @Volatile var magnify = false

    // medidor de audio (microfone do telefone); durante a gravacao o nivel vem do proprio gravador
    fun setMeter(on: Boolean) { mic.meter = on; mic.update() }
    fun audioDb(): Float = mic.db

    /** Liga ou desliga o envio do microfone para o OBS, conforme a configuracao. */
    fun micChanged() {
        mic.gain = Math.pow(10.0, s.micGain / 20.0).toFloat()
        val dev = micInputs().firstOrNull { it.id.toString() == s.micSource }
        if (mic.device?.id != dev?.id) { mic.device = dev; mic.reopen() }
        mic.onPcm = if (s.micLive) ::sendPcm else null
        mic.update()
    }

    /** Entradas de audio que fazem sentido oferecer: microfone do aparelho, USB, fone com fio, Bluetooth. */
    fun micInputs(): List<android.media.AudioDeviceInfo> = try {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).filter {
            it.type in setOf(android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC, android.media.AudioDeviceInfo.TYPE_USB_DEVICE,
                android.media.AudioDeviceInfo.TYPE_USB_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
        }
    } catch (_: Exception) { emptyList() }

    private fun micName(d: android.media.AudioDeviceInfo): String = when (d.type) {
        android.media.AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Telefone" + (if (d.address.isNullOrBlank()) "" else " (" + d.address + ")")
        android.media.AudioDeviceInfo.TYPE_USB_DEVICE, android.media.AudioDeviceInfo.TYPE_USB_HEADSET -> "USB " + d.productName
        android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Fone com fio"
        else -> "Bluetooth " + d.productName
    }

    // audio ao vivo: [3][relogio de parede, 8 bytes][PCM 16 bits mono 48 kHz]
    private fun sendPcm(pcm: ByteArray, wall: Long) {
        if (server.streams.isEmpty()) return
        val p = ByteArray(9 + pcm.size)
        p[0] = 3
        for (i in 0..7) p[8 - i] = (wall shr (8 * i)).toByte()
        pcm.copyInto(p, 9)
        server.audio(p)
    }
    @Volatile var histogramOn = false
    @Volatile var onHistogram: ((IntArray) -> Unit)? = null
    /** Waveform (96 colunas x 64 niveis) e vectorscope (64 x 64, Cb na horizontal e Cr na vertical), em contagens. */
    @Volatile var scopesOn = false
    @Volatile var onScopes: ((IntArray, IntArray) -> Unit)? = null
    /** Media RGB (0..255) do quadradinho central, medida quando probe esta ligado (branco pelo cartao). */
    @Volatile var probe = false
    @Volatile var centerRgb: FloatArray? = null
    private var frameNo = 0
    private var histBuf: ByteBuffer? = null
    /** Ponto de foco/exposicao escolhido no toque, em coordenadas da saida (0..1, origem no canto superior esquerdo). */
    @Volatile var afPoint: FloatArray? = null
    @Volatile private var afScanUntil = 0L
    @Volatile private var recWanted = false
    @Volatile private var recAudio = false
    @Volatile private var encFormat: MediaFormat? = null

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var chars: CameraCharacteristics? = null
    private var codec: MediaCodec? = null
    private var encSurface: Surface? = null
    private var csd: ByteArray? = null
    private var st: SurfaceTexture? = null
    private var camSurface: Surface? = null
    private var reader: ImageReader? = null
    private var gen = 0
    private var curW = 1280
    private var curH = 720
    private var camW = 1280         // buffer da camera: o maior entre transmissao e gravacao
    private var camH = 720
    /** Saida da gravacao com encoder proprio; 0 = grava o mesmo video da transmissao. */
    @Volatile var recW = 0
    @Volatile var recH = 0
    private var recCodec: MediaCodec? = null
    private var recSurface: Surface? = null
    private var eglRec: EGLSurface = EGL14.EGL_NO_SURFACE
    private var lapseIn = 0L
    private var lapseOut = 0L
    @Volatile private var recSep = false
    private val pre = java.util.ArrayDeque<Recorder.Frame>()
    private var preKeyAt = 0L
    private fun takePre(): List<Recorder.Frame> = synchronized(pre) { val l = ArrayList(pre); pre.clear(); l }
    private val hasHevc: Boolean by lazy {
        try { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci -> ci.isEncoder && ci.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, true) } } }
        catch (_: Exception) { false }
    }
    private fun recHevc() = s.recCodec == "h265" && hasHevc

    // perfil plano e LUT
    @Volatile var flatByCam = false          // a propria camera aplicou a curva plana (melhor); senao, o shader aplica
    private var lutTex = 0
    private var lutN = 0
    private var lutPix: ByteBuffer? = null
    private var lutReady = false

    /** Carrega a LUT escolhida (fora da thread da camera) e manda para a GPU. */
    fun lutChanged() {
        val name = s.lut
        Thread({
            val at = try { Luts.load(ctx, name)?.let { Luts.atlas(it) } } catch (e: Exception) { Log.w(tag, "lut: " + e.message); null }
            eng.post {
                if (s.lut != name) return@post
                lutN = at?.first ?: 0
                lutPix = at?.second
                uploadLut()
            }
        }, "afc-lut").start()
    }

    private fun uploadLut() {
        val p = lutPix
        if (p == null || lutN < 2 || eglCtx == EGL14.EGL_NO_CONTEXT) { lutReady = false; return }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        if (lutTex == 0) lutTex = tex2d(0, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        p.position(0)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, lutN * lutN, lutN, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, p)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        lutReady = true
    }
    @Volatile var outW = 1280
    @Volatile var outH = 720
    private var rotNow = 0          // giro aplicado sobre o quadro natural (em pe)
    private var mlRot = 0           // giro que deixa o quadro cru do sensor em pe, para o segmentador
    private var frontNow = false
    @Volatile var deviceRot = 0     // orientacao fisica do aparelho (0/90/180/270), vinda do acelerometro
    @Volatile var encLatMs = 0
    @Volatile var camLatMs = 0
    @Volatile var encMode = ""

    // EGL / GL
    private var dpy: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglCtx: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurf: EGLSurface = EGL14.EGL_NO_SURFACE
    private var oesTex = 0
    private var maskTex = 0
    private var maskReady = false
    private val fbo = IntArray(2)
    private val fboTex = IntArray(2)
    private var bw = 320
    private var bh = 180
    private var pCopy = 0
    private var pBlur = 0
    private var pFinal = 0
    private val stM = FloatArray(16)
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    // segmentacao
    private val segmenter by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.STREAM_MODE).build()
        )
    }
    @Volatile private var segBusy = false

    // leitura ao vivo
    @Volatile var sensorRot = 90
    @Volatile var liveIso = 0
    @Volatile var liveExpUs = 0L
    @Volatile var liveTonemap = -1
    /** Distancia de foco que a lente esta usando, em dioptrias (1 / metros); 0 = infinito. */
    @Volatile var liveFocus = 0f
    private var faceRect: android.graphics.Rect? = null
    private var faceAt = 0L
    /** Rosto acompanhado, em coordenadas da saida: centro (u, v) e meia largura; null = nenhum. */
    @Volatile var facePoint: FloatArray? = null

    private fun onFaces(faces: Array<android.hardware.camera2.params.Face>?) {
        val c = chars ?: return
        val best = faces?.maxByOrNull { it.bounds.width() * it.bounds.height() }?.bounds
        val now = System.currentTimeMillis()
        if (best == null) {
            if (faceRect != null && now - faceAt > 1500) { faceRect = null; facePoint = null; pushRequest() }   // sumiu: volta ao quadro todo
            return
        }
        facePoint = sensorToOut(c, best)
        val old = faceRect
        val moved = old == null || Math.abs(old.centerX() - best.centerX()) > old.width() / 4 || Math.abs(old.centerY() - best.centerY()) > old.height() / 4
        if (moved && now - faceAt > 350) { faceRect = android.graphics.Rect(best); faceAt = now; if (afPoint == null && !s.afManual && !s.afLock) pushRequest() }
        else if (!moved) faceAt = now
    }

    /** Retangulo do sensor -> centro e meia largura na imagem de saida (o inverso de meteringRect). */
    private fun sensorToOut(c: CameraCharacteristics, r: android.graphics.Rect): FloatArray? {
        val arr = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
        val arrAspect = arr.width().toFloat() / arr.height(); val vidAspect = curW.toFloat() / curH
        val sx = if (vidAspect < arrAspect) vidAspect / arrAspect else 1f
        val sy = if (vidAspect > arrAspect) arrAspect / vidAspect else 1f
        val bx = (r.centerX().toFloat() / arr.width() - 0.5f) / sx + 0.5f
        val by = (r.centerY().toFloat() / arr.height() - 0.5f) / sy + 0.5f
        val nx: Float; val ny: Float
        when (sensorRot) { 90 -> { nx = 1f - by; ny = bx }; 180 -> { nx = 1f - bx; ny = 1f - by }; 270 -> { nx = by; ny = 1f - bx }; else -> { nx = bx; ny = by } }
        var u: Float; val v: Float
        when (rotNow) { 90 -> { u = 1f - ny; v = nx }; 180 -> { u = 1f - nx; v = 1f - ny }; 270 -> { u = ny; v = 1f - nx }; else -> { u = nx; v = ny } }
        if (s.mirror != frontNow) u = 1f - u
        val half = (if ((sensorRot + rotNow) % 180 == 0) r.width().toFloat() / arr.width() / sx else r.height().toFloat() / arr.height() / sy) / 2f
        return floatArrayOf(u.coerceIn(0f, 1f), v.coerceIn(0f, 1f), half.coerceIn(0.02f, 0.5f))
    }
    @Volatile var framesOut = 0
    @Volatile var lastError = ""
    @Volatile var running = false
    private var realtimeTs = true
    private var lastGains: RggbChannelVector? = null
    private var lastXform: ColorSpaceTransform? = null
    private var baseGains: RggbChannelVector? = null
    private var baseXform: ColorSpaceTransform? = null

    /** false = camera solta (sem imagem, sem gasto), mas o app segue respondendo para religar a distancia. */
    @Volatile var enabled = true
    /**
     * Padrao de teste: um quadriculado no lugar da imagem da camera, na tela, na transmissao e na gravacao. Serve
     * para montar a cena no OBS ou mostrar os controles sem expor o que a camera ve. Nao fica guardado: ao
     * reabrir o app, volta a imagem da camera.
     */
    @Volatile var testPattern = false

    fun setCameraOn(on: Boolean) { enabled = on; eng.post { close(); if (on) open() else onChange() } }
    fun start() = eng.post { micChanged(); lutChanged(); if (enabled) open() }
    fun stop() = eng.post { close() }
    fun restart() = eng.post { close(); if (enabled) open() }
    fun applyRequest() = eng.post { pushRequest() }

    fun setPreview(surface: Surface?, w: Int, h: Int) = eng.post {
        prevSurface = surface; prevW = w; prevH = h
        if (eglCtx == EGL14.EGL_NO_CONTEXT) return@post
        destroyPreviewSurface()
        createPreviewSurface()
    }

    private fun createPreviewSurface() {
        val sf = prevSurface ?: return
        val cfg = eglCfg ?: return
        if (!sf.isValid) return
        try {
            eglPrev = EGL14.eglCreateWindowSurface(dpy, cfg, sf, intArrayOf(EGL14.EGL_NONE), 0)
            if (eglPrev != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(dpy, eglPrev, eglPrev, eglCtx)
                EGL14.eglSwapInterval(dpy, 0)       // nunca esperar o vsync da tela: atrasaria a transmissao
                EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx)
            }
        } catch (e: Exception) { eglPrev = EGL14.EGL_NO_SURFACE; Log.w(tag, "monitor: ${e.message}") }
    }

    private fun destroyPreviewSurface() {
        if (eglPrev != EGL14.EGL_NO_SURFACE) {
            try { EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx); EGL14.eglDestroySurface(dpy, eglPrev) } catch (_: Exception) {}
            eglPrev = EGL14.EGL_NO_SURFACE
        }
    }

    /** Foca e mede a exposicao no ponto tocado (coordenadas da imagem de saida, 0..1). */
    fun focusAt(x: Float, y: Float) = eng.post {
        afPoint = floatArrayOf(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
        afScanUntil = System.currentTimeMillis() + 2500
        // depois da varredura, sem trava, volta ao continuo (mantendo a regiao tocada)
        eng.postDelayed({ if (!s.afLock && System.currentTimeMillis() >= afScanUntil) pushRequest() }, 2600)
        val sess = session ?: return@post
        try {
            val b = buildRequest() ?: return@post
            sess.setRepeatingRequest(b.build(), capCb, eng)
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            sess.capture(b.build(), capCb, eng)
        } catch (e: Exception) { Log.w(tag, "foco: ${e.message}") }
    }

    /** Volta ao foco continuo automatico. */
    fun resetFocus() = eng.post {
        afPoint = null
        val sess = session ?: return@post
        try {
            val b = buildRequest() ?: return@post
            b.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL)
            sess.capture(b.build(), capCb, eng)
            pushRequest()
        } catch (_: Exception) {}
    }

    /** Converte um ponto da saida (0..1) para um retangulo de medicao no sensor. */
    private fun meteringRect(c: CameraCharacteristics, p: FloatArray): android.hardware.camera2.params.MeteringRectangle? {
        val arr = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return null
        var u = p[0]; var v = p[1]
        if (s.mirror != frontNow) u = 1f - u                      // a saida esta espelhada em relacao ao sensor
        // desfaz o giro aplicado sobre o quadro natural
        val nx: Float; val ny: Float
        when (rotNow) { 90 -> { nx = v; ny = 1f - u }; 180 -> { nx = 1f - u; ny = 1f - v }; 270 -> { nx = 1f - v; ny = u }; else -> { nx = u; ny = v } }
        // quadro natural -> buffer do sensor
        val bx: Float; val by: Float
        when (sensorRot) { 90 -> { bx = ny; by = 1f - nx }; 180 -> { bx = 1f - nx; by = 1f - ny }; 270 -> { bx = 1f - ny; by = nx }; else -> { bx = nx; by = ny } }
        // o video e um recorte central do sensor (16:9 dentro de 4:3, por exemplo)
        val arrAspect = arr.width().toFloat() / arr.height(); val vidAspect = curW.toFloat() / curH
        val sx = if (vidAspect < arrAspect) vidAspect / arrAspect else 1f
        val sy = if (vidAspect > arrAspect) arrAspect / vidAspect else 1f
        val cx = (arr.width() * (0.5f + (bx - 0.5f) * sx)).toInt()
        val cy = (arr.height() * (0.5f + (by - 0.5f) * sy)).toInt()
        val half = (minOf(arr.width(), arr.height()) * 0.06f).toInt()
        val l = (cx - half).coerceIn(0, arr.width() - 2 * half - 1); val t = (cy - half).coerceIn(0, arr.height() - 2 * half - 1)
        return android.hardware.camera2.params.MeteringRectangle(l, t, 2 * half, 2 * half, 1000)
    }

    fun startRecording(withAudio: Boolean) {
        Log.i(tag, "gravacao: iniciar (audio=$withAudio)")
        recWanted = true
        recAudio = withAudio
        eng.post { beginRec() }
    }

    private fun beginRec() {
        if (!recWanted || recorder.active || eglCtx == EGL14.EGL_NO_CONTEXT) return
        if (recW > 0) { if (recCodec == null) createRecCodec() }
        else { val f = encFormat; if (f != null) { recorder.start(f, recAudio, takePre()); requestKey() } }
    }

    /** kbps que a gravacao usa (para estimar o tempo que cabe no armazenamento). */
    fun recKbps(): Int = when {
        recW <= 0 -> s.bitrate
        s.recBitrate > 0 -> s.recBitrate
        // o H.265 entrega a mesma qualidade com bem menos dados
        recW.toLong() * recH >= 3840L * 2160 -> if (recHevc()) 30000 else 50000
        recW.toLong() * recH >= 1920L * 1080 -> if (recHevc()) 12000 else 20000
        else -> if (recHevc()) maxOf(s.bitrate * 6 / 10, 6000) else maxOf(s.bitrate, 10000)
    }
    fun recCodecName(): String = if (recW > 0 && recHevc()) "H.265" else "H.264"

    /** Encoder so da gravacao: qualidade propria, sem os ajustes de baixa latencia da transmissao. */
    private fun createRecCodec() {
        try {
            val hevc = recHevc()
            val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
            fun fmt(high: Boolean) = MediaFormat.createVideoFormat(mime, recW, recH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, recKbps() * 1000)
                setInteger(MediaFormat.KEY_FRAME_RATE, s.fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                if (high && hevc) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
                else if (high) {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                    setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel51)
                }
            }
            val c = MediaCodec.createEncoderByType(mime)
            c.setCallback(recCb, encH)
            try { c.configure(fmt(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
            catch (e: Exception) { c.reset(); c.setCallback(recCb, encH); c.configure(fmt(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
            val sf = c.createInputSurface()
            c.start()
            recCodec = c; recSurface = sf
            eglRec = EGL14.eglCreateWindowSurface(dpy, eglCfg, sf, intArrayOf(EGL14.EGL_NONE), 0)
            if (eglRec == EGL14.EGL_NO_SURFACE) throw RuntimeException("superficie do encoder")
            EGL14.eglMakeCurrent(dpy, eglRec, eglRec, eglCtx)
            EGL14.eglSwapInterval(dpy, 0)
            EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx)
            recSep = true
            Log.i(tag, "gravacao: encoder " + (if (hevc) "H.265 " else "H.264 ") + recW + "x" + recH + " " + recKbps() + " kbps")
        } catch (e: Exception) {
            Log.e(tag, "encoder da gravacao", e)
            recorder.lastError = "gravacao nao iniciou: ${e.message}"
            recWanted = false
            releaseRec()
            onChange()
        }
    }

    private fun releaseRec() {
        recSep = false
        if (eglRec != EGL14.EGL_NO_SURFACE) {
            try { EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx); EGL14.eglDestroySurface(dpy, eglRec) } catch (_: Exception) {}
            eglRec = EGL14.EGL_NO_SURFACE
        }
        val c = recCodec
        recCodec = null
        try { c?.stop() } catch (_: Exception) {}
        try { c?.release() } catch (_: Exception) {}
        try { recSurface?.release() } catch (_: Exception) {}
        recSurface = null
    }

    private val recCb = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {}
        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                val buf = c.getOutputBuffer(index)
                if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    if (recorder.active) recorder.onVideo(buf, info, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                }
                c.releaseOutputBuffer(index, false)
            } catch (_: IllegalStateException) {
            }
        }
        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) { Log.e(tag, "encoder da gravacao", e) }
        override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) {
            if (recWanted && !recorder.active) recorder.start(f, recAudio)
        }
    }

    fun stopRecording() {
        Log.i(tag, "gravacao: parar")
        recWanted = false
        recorder.stop()
        eng.post { releaseRec() }
    }

    fun requestKey() {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (_: Exception) {}
    }

    fun setBitrate() {
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, s.bitrate * 1000) })
        } catch (_: Exception) {}
    }

    /** Giro sobre o quadro natural: compensacao automatica do acelerometro + ajuste manual. */
    fun effectiveRotation(): Int {
        val front = Lenses.resolve(lenses, s.lens)?.front == true
        val auto = if (!s.autoRotate) 0 else if (front) (360 - deviceRot) % 360 else deviceRot
        return (auto + s.rotation) % 360
    }

    fun caps(): JSONObject {
        val j = JSONObject()
        j.put("lenses", Lenses.toJson(lenses))
        val c = chars ?: return j
        try {
            if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { j.put("zoomMax", it.upper.toDouble()) }
            c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let { j.put("evMin", it.lower); j.put("evMax", it.upper) }
            c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.let { j.put("evStep", it.toDouble()) }
            c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { j.put("isoMin", it.lower); j.put("isoMax", it.upper) }
            c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let {
                j.put("shutterMinUs", it.lower / 1000); j.put("shutterMaxUs", minOf(it.upper / 1000, 1_000_000L / s.fps))
            }
            j.put("kelvin", c.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1) != null)
            j.put("hasFlash", c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true)
            j.put("minFocus", (c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f).toDouble())
            val fpsOpts = JSONArray()
            c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.filter { it.lower == it.upper }?.map { it.upper }?.distinct()?.sorted()?.forEach { fpsOpts.put(it) }
            j.put("fpsOptions", fpsOpts)
            val sizes = JSONArray()
            val have = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java)
            for (cand in listOf(Size(1920, 1080), Size(1280, 720), Size(960, 540), Size(864, 480)))
                if (have?.contains(cand) == true) sizes.put("${cand.width}x${cand.height}")
            j.put("sizes", sizes)
            val recSizes = JSONArray()
            for (cand in listOf(Size(1280, 720), Size(1920, 1080), Size(3840, 2160)))
                if (have?.contains(cand) == true) recSizes.put("${cand.width}x${cand.height}")
            j.put("recSizes", recSizes)
            j.put("hevc", hasHevc)
            j.put("isoAnalogMax", c.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY) ?: 0)
            j.put("faceAf", c.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true)
            j.put("focusCal", (c.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION) ?: 0) != CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED)
            val mics = JSONArray()
            for (m in micInputs()) mics.put(JSONObject().put("id", m.id.toString()).put("name", micName(m)))
            j.put("mics", mics)
            j.put("stab", c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                ?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true)
        } catch (_: Exception) {}
        return j
    }

    // ------------------------------------------------------------------ abrir / fechar

    @SuppressLint("MissingPermission")
    private fun open() {
        val myGen = ++gen
        lastError = ""
        try {
            val lens = Lenses.resolve(lenses, s.lens) ?: throw IllegalStateException("nenhuma camera disponivel")
            val id = lens.id
            s.lens = id
            val c = cm.getCameraCharacteristics(id)
            chars = c
            sensorRot = c.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            realtimeTs = c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                    CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val ok = map?.getOutputSizes(SurfaceTexture::class.java)?.contains(Size(s.width, s.height)) == true
            curW = if (ok) s.width else 1280
            curH = if (ok) s.height else 720
            rotNow = effectiveRotation()
            frontNow = lens.front
            mlRot = (sensorRot + rotNow) % 360
            val natW = if (sensorRot % 180 != 0) curH else curW
            val natH = if (sensorRot % 180 != 0) curW else curH
            if (rotNow % 180 != 0) { outW = natH; outH = natW } else { outW = natW; outH = natH }
            // gravacao em qualidade propria: a camera entrega o maior tamanho e a transmissao e reduzida na GPU
            camW = curW; camH = curH; recW = 0; recH = 0
            val rs = s.recSize.split("x").mapNotNull { it.toIntOrNull() }
            val recOk = rs.size == 2 && map?.getOutputSizes(SurfaceTexture::class.java)?.contains(Size(rs[0], rs[1])) == true &&
                    rs[0] * curH == rs[1] * curW && (s.fps <= 30 || rs[0] <= 1920) && rs[0] != curW
            if (recOk) {
                if (rs[0] > camW) { camW = rs[0]; camH = rs[1] }
                recW = outW * rs[0] / curW; recH = outH * rs[0] / curW
            } else if ((s.recBitrate > 0 && s.recBitrate != s.bitrate) || recHevc() || s.lapse > 0) { recW = outW; recH = outH }
            lapseIn = 0; lapseOut = 0
            lastGains = null; lastXform = null; baseGains = null; baseXform = null
            afPoint = null

            createCodec()
            initGl()
            if (recWanted && recW > 0) createRecCodec()     // a camera reabriu no meio da gravacao: segue num arquivo novo

            val t = SurfaceTexture(oesTex)
            t.setDefaultBufferSize(camW, camH)
            t.setOnFrameAvailableListener({ onFrame(myGen) }, eng)
            st = t
            camSurface = Surface(t)

            val yuv = map?.getOutputSizes(ImageFormat.YUV_420_888)
            val segSize = listOf(Size(864, 480), Size(640, 360), Size(640, 480)).firstOrNull { yuv?.contains(it) == true }
            if (segSize != null && s.blur) {
                val r = ImageReader.newInstance(segSize.width, segSize.height, ImageFormat.YUV_420_888, 2)
                r.setOnImageAvailableListener({ rd -> onSegImage(rd) }, segH)
                reader = r
            }

            cm.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (myGen != gen) { d.close(); return }
                    device = d
                    createSession(myGen)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); if (device === d) device = null; fail("camera desconectada") }
                override fun onError(d: CameraDevice, e: Int) { d.close(); if (device === d) device = null; fail("erro da camera $e") }
            }, eng)
        } catch (e: Exception) {
            fail("falha ao abrir: ${e.message}")
            Log.e(tag, "open", e)
        }
    }

    private fun fail(msg: String) {
        lastError = msg
        running = false
        Log.w(tag, msg)
        onChange()
    }

    private fun createSession(myGen: Int) {
        val d = device ?: return
        val outs = ArrayList<OutputConfiguration>()
        outs.add(OutputConfiguration(camSurface!!))
        reader?.let { outs.add(OutputConfiguration(it.surface)) }
        val cb = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(sess: CameraCaptureSession) {
                if (myGen != gen) { sess.close(); return }
                session = sess
                running = true
                pushRequest()
                onChange()
            }
            override fun onConfigureFailed(sess: CameraCaptureSession) { fail("sessao da camera recusada") }
        }
        d.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outs, Executor { eng.post(it) }, cb))
    }

    private fun close() {
        gen++
        running = false
        try { session?.stopRepeating() } catch (_: Exception) {}
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { device?.close() } catch (_: Exception) {}
        device = null
        try { reader?.close() } catch (_: Exception) {}
        reader = null
        try { camSurface?.release() } catch (_: Exception) {}
        camSurface = null
        try { st?.release() } catch (_: Exception) {}
        st = null
        if (recorder.active) recorder.stop()
        releaseRec()
        releaseGl()
        encFormat = null
        val c = codec
        codec = null
        try { c?.stop() } catch (_: Exception) {}
        try { c?.release() } catch (_: Exception) {}
        try { encSurface?.release() } catch (_: Exception) {}
        encSurface = null
        csd = null
    }

    // ------------------------------------------------------------------ encoder

    private fun createCodec() {
        // Cada grupo e testado sozinho; os aceitos entram todos na configuracao final.
        val groups: List<Pair<String, (MediaFormat) -> Unit>> = listOf(
            "lowlat" to { f -> if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1) },
            "nob" to { f -> f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0) },
            "cbr" to { f -> f.setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) },
            "prio" to { f -> f.setInteger(MediaFormat.KEY_PRIORITY, 0) },
            "oprate" to { f -> f.setInteger(MediaFormat.KEY_OPERATING_RATE, s.fps) },
            "high" to { f ->
                f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
            },
            "qti" to { f -> f.setInteger("vendor.qti-ext-enc-low-latency.enable", 1) }
        )
        fun base() = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, s.bitrate * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, s.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
        }
        val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val good = ArrayList<Pair<String, (MediaFormat) -> Unit>>()
        for (g in groups) {
            try {
                c.configure(base().also { g.second(it) }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                good.add(g)
            } catch (e: Exception) { Log.w(tag, "encoder recusou " + g.first) }
            c.reset()
        }
        c.setCallback(encCb, encH)
        try {
            c.configure(base().also { f -> good.forEach { it.second(f) } }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encMode = good.joinToString("+") { it.first }
        } catch (e: Exception) {
            c.reset(); c.setCallback(encCb, encH)
            c.configure(base(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encMode = "basico"
        }
        Log.i(tag, "encoder " + outW + "x" + outH + " modo=" + encMode)
        encSurface = c.createInputSurface()
        c.start()
        codec = c
    }

    private val encCb = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {}
        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            try {
                val buf = c.getOutputBuffer(index)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        csd = ByteArray(info.size).also { buf.get(it) }
                    } else {
                        val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        if (recorder.active && !recSep) recorder.onVideo(buf.duplicate(), info, isKey)
                        else if (s.preRoll > 0 && recW == 0 && !recorder.active) synchronized(pre) {
                            // guarda os ultimos segundos ja codificados; ao gravar, eles abrem o arquivo
                            val d = buf.duplicate(); val arr = ByteArray(d.remaining()); d.get(arr)
                            pre.addLast(Recorder.Frame(arr, info.presentationTimeUs, isKey))
                            // neste modo de baixa latencia o encoder so faz quadro-chave quando pedem; sem um a cada
                            // 2 s nao haveria por onde comecar o trecho guardado
                            if (isKey) preKeyAt = info.presentationTimeUs
                            else if (info.presentationTimeUs - preKeyAt > 2_000_000L) { preKeyAt = info.presentationTimeUs; requestKey() }
                            while (pre.size > 1 && info.presentationTimeUs - pre.first.ptsUs > (s.preRoll + 2) * 1_000_000L) pre.removeFirst()
                        } else if (pre.isNotEmpty()) synchronized(pre) { pre.clear() }
                        val head = if (isKey) csd else null
                        val hl = head?.size ?: 0
                        val p = ByteArray(9 + hl + info.size)
                        p[0] = if (isKey) 1 else 2
                        val wall = if (realtimeTs)
                            info.presentationTimeUs / 1000 + (System.currentTimeMillis() - SystemClock.elapsedRealtime())
                        else System.currentTimeMillis()
                        for (i in 0..7) p[8 - i] = (wall shr (8 * i)).toByte()
                        head?.copyInto(p, 9)
                        buf.get(p, 9 + hl, info.size)
                        framesOut++
                        val el = (System.currentTimeMillis() - wall).toInt()
                        encLatMs = if (encLatMs == 0) el else (encLatMs * 7 + el) / 8
                        if (server.video(p, isKey)) requestKey()
                    }
                }
                c.releaseOutputBuffer(index, false)
            } catch (_: IllegalStateException) {
            }
        }
        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) { Log.e(tag, "encoder", e) }
        override fun onOutputFormatChanged(c: MediaCodec, f: MediaFormat) {
            encFormat = f
            if (recWanted && !recorder.active && recW == 0) { recorder.start(f, recAudio); requestKey() }
            if (csd == null) {
                val a = f.getByteBuffer("csd-0")?.duplicate(); val b = f.getByteBuffer("csd-1")?.duplicate()
                if (a != null) {
                    val out = ByteArray(a.remaining() + (b?.remaining() ?: 0))
                    val an = a.remaining(); a.get(out, 0, an); b?.get(out, an, b.remaining())
                    csd = out
                }
            }
        }
    }

    // ------------------------------------------------------------------ request da camera

    private fun pushRequest() {
        val sess = session ?: return
        try {
            val b = buildRequest() ?: return
            sess.setRepeatingRequest(b.build(), capCb, eng)
        } catch (e: Exception) {
            Log.w(tag, "request: ${e.message}")
        }
    }

    private fun buildRequest(): CaptureRequest.Builder? {
        val d = device ?: return null
        val c = chars ?: return null
        run {
            val b = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
            b.addTarget(camSurface!!)
            reader?.let { b.addTarget(it.surface) }
            b.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            val canStab = c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                ?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
            b.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (s.stab && canStab) CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON else CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            fun pick(want: String, have: IntArray?, fast: Int, hq: Int): Int =
                when (want) { "hq" -> hq; "fast" -> fast; else -> 0 }.let { m -> if (have?.contains(m) == true) m else 0 }
            b.set(CaptureRequest.NOISE_REDUCTION_MODE, pick(s.nr, c.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES),
                CameraMetadata.NOISE_REDUCTION_MODE_FAST, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY))
            b.set(CaptureRequest.EDGE_MODE, pick(s.edge, c.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES),
                CameraMetadata.EDGE_MODE_FAST, CameraMetadata.EDGE_MODE_HIGH_QUALITY))
            if (s.nr == "off" && s.edge == "off") {
                b.set(CaptureRequest.HOT_PIXEL_MODE, CameraMetadata.HOT_PIXEL_MODE_OFF)
                b.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_OFF)
            }
            // foco pelo rosto: a camera informa os rostos e a regiao de foco acompanha o maior
            val canFace = c.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true
            b.set(CaptureRequest.STATISTICS_FACE_DETECT_MODE,
                if (s.faceAf && canFace) CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE else CameraMetadata.STATISTICS_FACE_DETECT_MODE_OFF)
            if (!s.faceAf) { faceRect = null; facePoint = null }

            val ranges = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            val range = ranges?.firstOrNull { it.lower == s.fps && it.upper == s.fps }
                ?: ranges?.filter { it.upper == s.fps }?.maxByOrNull { it.lower }
                ?: ranges?.firstOrNull { it.lower == 30 && it.upper == 30 }
            if (range != null) b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, range)

            if (Build.VERSION.SDK_INT >= 30) {
                val zr = c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
                if (zr != null) b.set(CaptureRequest.CONTROL_ZOOM_RATIO, s.zoom.toFloat().coerceIn(zr.lower, zr.upper))
            }

            val frameNs = 1_000_000_000L / s.fps
            if (s.aeManual) {
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                val ir = c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(100, 800)
                b.set(CaptureRequest.SENSOR_SENSITIVITY, s.iso.coerceIn(ir.lower, ir.upper))
                val er = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: Range(100_000L, frameNs)
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, (s.shutterUs * 1000L).coerceIn(er.lower, minOf(er.upper, frameNs)))
                b.set(CaptureRequest.SENSOR_FRAME_DURATION, frameNs)
            } else {
                b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                val cr = c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                if (cr != null) b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, s.ev.coerceIn(cr.lower, cr.upper))
                b.set(CaptureRequest.CONTROL_AE_LOCK, s.aeLock)
            }

            val hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            b.set(CaptureRequest.FLASH_MODE,
                if (s.torch && hasFlash) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF)

            val kg = if (s.awb == "manual") ColorScience.gainsFor(c, s.wbKelvin, s.wbTint) else null
            if (kg != null) {
                b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
                b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                b.set(CaptureRequest.COLOR_CORRECTION_GAINS, kg.first)
                (kg.second ?: lastXform)?.let { b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, it) }
            } else if (s.awb == "manual") {
                if (baseGains == null) { baseGains = lastGains; baseXform = lastXform }
                val g = baseGains; val x = baseXform
                if (g != null && x != null) {
                    val t = s.wbTemp.toFloat(); val ti = s.wbTint.toFloat()
                    b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_OFF)
                    b.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX)
                    b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, x)
                    b.set(CaptureRequest.COLOR_CORRECTION_GAINS, RggbChannelVector(
                        g.red * (1f + 0.45f * t), g.greenEven * (1f - 0.30f * ti),
                        g.greenOdd * (1f - 0.30f * ti), g.blue * (1f - 0.45f * t)))
                } else b.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            } else {
                baseGains = null; baseXform = null
                b.set(CaptureRequest.CONTROL_AWB_MODE, when (s.awb) {
                    "incandescent" -> CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT
                    "fluorescent" -> CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT
                    "daylight" -> CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT
                    "cloudy" -> CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
                    else -> CameraMetadata.CONTROL_AWB_MODE_AUTO
                })
                b.set(CaptureRequest.CONTROL_AWB_LOCK, s.awbLock)
            }

            val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            if (s.afManual && minFocus > 0f) {
                b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                b.set(CaptureRequest.LENS_FOCUS_DISTANCE, s.focus.toFloat() * minFocus)
            } else {
                val p = afPoint
                val fr = faceRect
                val rect = if (p != null) meteringRect(c, p)
                    else if (s.faceAf && fr != null) android.hardware.camera2.params.MeteringRectangle(fr, 1000) else null
                val hasAuto = afModes.contains(CameraMetadata.CONTROL_AF_MODE_AUTO)
                val scanning = p != null && rect != null && System.currentTimeMillis() < afScanUntil
                // AUTO sem gatilho deixa a lente parada: e a trava. Com gatilho (toque), foca o ponto e para.
                // Sem trava, passada a varredura, volta ao continuo acompanhando a regiao tocada.
                if (hasAuto && (s.afLock || scanning)) {
                    b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_AUTO)
                } else if (afModes.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
                    b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                }
                if (rect != null) {
                    if ((c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) b.set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(rect))
                    if ((c.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0 && !s.aeManual) b.set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(rect))
                }
            }
            return b
        }
    }

    private val capCb = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(sess: CameraCaptureSession, req: CaptureRequest, r: TotalCaptureResult) {
            r.get(TotalCaptureResult.SENSOR_SENSITIVITY)?.let { liveIso = it }
            r.get(TotalCaptureResult.SENSOR_EXPOSURE_TIME)?.let { liveExpUs = it / 1000 }
            r.get(TotalCaptureResult.TONEMAP_MODE)?.let { liveTonemap = it }
            r.get(TotalCaptureResult.LENS_FOCUS_DISTANCE)?.let { liveFocus = it }
            if (s.faceAf) onFaces(r.get(TotalCaptureResult.STATISTICS_FACES))
            if (r.get(TotalCaptureResult.CONTROL_AWB_MODE) != CameraMetadata.CONTROL_AWB_MODE_OFF) {
                r.get(TotalCaptureResult.COLOR_CORRECTION_GAINS)?.let { lastGains = it }
                r.get(TotalCaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { lastXform = it }
            }
        }
    }

    // ------------------------------------------------------------------ segmentacao (mascara da pessoa)

    private fun onSegImage(rd: ImageReader) {
        val img = try { rd.acquireLatestImage() } catch (_: Exception) { null } ?: return
        if (!s.blur || segBusy) { img.close(); return }
        segBusy = true
        try {
            segmenter.process(InputImage.fromMediaImage(img, mlRot))
                .addOnSuccessListener(segExec) { m -> onMask(m) }
                .addOnCompleteListener(segExec) { try { img.close() } catch (_: Exception) {}; segBusy = false }
        } catch (e: Exception) {
            try { img.close() } catch (_: Exception) {}
            segBusy = false
        }
    }

    private fun onMask(m: SegmentationMask) {
        val w = m.width; val h = m.height
        val bb = m.buffer
        bb.rewind()
        val f = bb.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val n = w * h
        if (f.remaining() < n) return
        val out = ByteBuffer.allocateDirect(n)
        for (i in 0 until n) out.put(i, (f.get(i) * 255f).toInt().coerceIn(0, 255).toByte())
        val myGen = gen
        eng.post {
            if (myGen != gen || eglCtx == EGL14.EGL_NO_CONTEXT) return@post
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_LUMINANCE, w, h, 0,
                GLES20.GL_LUMINANCE, GLES20.GL_UNSIGNED_BYTE, out)
            maskReady = true
        }
    }

    // ------------------------------------------------------------------ OpenGL

    private val vsSrc = """
        attribute vec2 aPos; varying vec2 vUv;
        void main(){ vUv = aPos*0.5+0.5; gl_Position = vec4(aPos,0.0,1.0); }
    """
    private val fsCopy = """
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        uniform samplerExternalOES uCam; uniform mat4 uSt; uniform vec3 uA; uniform vec3 uB; varying vec2 vUv;
        void main(){ vec3 p = vec3(vUv,1.0); vec2 sc = vec2(dot(p,uA),dot(p,uB));
          gl_FragColor = texture2D(uCam, (uSt*vec4(sc,0.0,1.0)).xy); }
    """
    private val fsBlur = """
        precision highp float;
        uniform sampler2D uTex; uniform vec2 uDir; varying vec2 vUv;
        void main(){
          vec4 c = texture2D(uTex, vUv)*0.227027;
          c += (texture2D(uTex, vUv+uDir*1.3846)+texture2D(uTex, vUv-uDir*1.3846))*0.316216;
          c += (texture2D(uTex, vUv+uDir*3.2308)+texture2D(uTex, vUv-uDir*3.2308))*0.070270;
          gl_FragColor = c;
        }
    """
    private val fsFinal = """
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        uniform samplerExternalOES uCam; uniform sampler2D uBlur; uniform sampler2D uMask;
        uniform mat4 uSt; uniform float uBlurOn; uniform vec3 uBCS; uniform float uSharp; uniform vec2 uTexel;
        uniform vec3 uA; uniform vec3 uB; uniform float uMir; uniform float uPeak; uniform float uZebra; uniform float uFalse;
        uniform sampler2D uLut; uniform float uLutN; uniform float uLutOn; uniform float uFlat; uniform float uTest;
        varying vec2 vUv;
        // LUT 3D guardada como N fatias de azul lado a lado; interpola entre as duas fatias vizinhas
        vec3 lut3(vec3 c){
          float n = uLutN; float bz = c.b*(n-1.0); float b0 = floor(bz); float b1 = min(b0+1.0, n-1.0);
          vec2 uv = vec2((c.r*(n-1.0)+0.5)/(n*n), (c.g*(n-1.0)+0.5)/n);
          return mix(texture2D(uLut, vec2(uv.x+b0/n, uv.y)).rgb, texture2D(uLut, vec2(uv.x+b1/n, uv.y)).rgb, bz-b0);
        }
        vec2 src(vec2 o){ vec3 p = vec3(o,1.0); return vec2(dot(p,uA),dot(p,uB)); }
        // padrao de teste: um quadriculado cinza no lugar da imagem da camera (quadrados de 120 pontos da saida)
        vec3 cam(vec2 uv){
          if (uTest > 0.5) { vec2 g = floor(uv / (uTexel * 120.0)); return vec3(mod(g.x + g.y, 2.0) < 0.5 ? 0.74 : 0.46); }
          return texture2D(uCam, (uSt*vec4(src(uv),0.0,1.0)).xy).rgb;
        }
        void main(){
          vec3 c = cam(vUv);
          float edge = 0.0;
          if (uSharp > 0.001 || uPeak > 0.5) {
            vec3 n = cam(vUv+vec2(uTexel.x,0.0))+cam(vUv-vec2(uTexel.x,0.0))+cam(vUv+vec2(0.0,uTexel.y))+cam(vUv-vec2(0.0,uTexel.y));
            edge = length(c*4.0-n);
            c = c + (c*4.0-n)*uSharp*0.6;
          }
          if (uBlurOn > 0.5) {
            float mx = mix(vUv.x, 1.0-vUv.x, uMir);
            float m = smoothstep(0.30, 0.70, texture2D(uMask, vec2(mx, 1.0-vUv.y)).r);
            c = mix(texture2D(uBlur, vUv).rgb, c, m);
          }
          if (uFlat > 0.5) { vec3 lin = pow(clamp(c,0.0,1.0), vec3(2.2)); c = 0.09 + 0.83*log(1.0+8.0*lin)/2.1972246; }
          c += uBCS.x*0.25;
          c = (c-0.5)*(1.0+uBCS.y)+0.5;
          float l = dot(c, vec3(0.299,0.587,0.114));
          c = mix(vec3(l), c, 1.0+uBCS.z);
          vec3 o = clamp(c,0.0,1.0);
          if (uLutOn > 0.5) o = lut3(o);
          if (uFalse > 0.5) {
            float fl = dot(o, vec3(0.299,0.587,0.114));
            vec3 fc = vec3(fl);
            if (fl < 0.02) fc = vec3(0.45,0.0,0.60);
            else if (fl < 0.10) fc = vec3(0.10,0.25,0.90);
            else if (fl > 0.38 && fl < 0.44) fc = vec3(0.10,0.75,0.20);
            else if (fl > 0.52 && fl < 0.58) fc = vec3(1.0,0.55,0.65);
            else if (fl > 0.97) fc = vec3(0.95,0.10,0.10);
            else if (fl > 0.90) fc = vec3(1.0,0.90,0.10);
            o = fc;
          }
          if (uZebra > 0.5 && dot(o, vec3(0.299,0.587,0.114)) > uZebra) {
            float st = step(0.5, fract((gl_FragCoord.x + gl_FragCoord.y) / 14.0));
            o = mix(o, vec3(st), 0.8);
          }
          if (uPeak > 0.5 && edge > 0.20) o = mix(o, vec3(0.20,1.0,0.35), 0.85);
          gl_FragColor = vec4(o,1.0);
        }
    """

    private fun shader(type: Int, src: String): Int {
        val sh = GLES20.glCreateShader(type)
        GLES20.glShaderSource(sh, src.trimIndent())
        GLES20.glCompileShader(sh)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) Log.e(tag, "shader: " + GLES20.glGetShaderInfoLog(sh))
        return sh
    }

    private fun program(fs: String): Int {
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vsSrc))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs))
        GLES20.glBindAttribLocation(p, 0, "aPos")
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) Log.e(tag, "link: " + GLES20.glGetProgramInfoLog(p))
        return p
    }

    private fun tex2d(w: Int, h: Int): Int {
        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (w > 0) GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        return t[0]
    }

    private fun initGl() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2)
        EGL14.eglInitialize(dpy, ver, 0, ver, 1)
        val attrs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
            0x3142 /* EGL_RECORDABLE_ANDROID */, 1, EGL14.EGL_NONE
        )
        val cfgs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        EGL14.eglChooseConfig(dpy, attrs, 0, cfgs, 0, 1, num, 0)
        val cfg = cfgs[0] ?: throw RuntimeException("sem config EGL")
        eglCfg = cfg
        eglCtx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
        eglSurf = EGL14.eglCreateWindowSurface(dpy, cfg, encSurface, intArrayOf(EGL14.EGL_NONE), 0)
        if (!EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx)) throw RuntimeException("eglMakeCurrent falhou")
        EGL14.eglSwapInterval(dpy, 0)

        val t = IntArray(1)
        GLES20.glGenTextures(1, t, 0)
        oesTex = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        bw = outW / 4; bh = outH / 4
        GLES20.glGenFramebuffers(2, fbo, 0)
        for (i in 0..1) {
            fboTex[i] = tex2d(bw, bh)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[i])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex[i], 0)
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        maskTex = tex2d(0, 0)
        maskReady = false
        lutTex = 0; lutReady = false
        pCopy = program(fsCopy); pBlur = program(fsBlur); pFinal = program(fsFinal)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_BLEND)
        uploadLut()
        createPreviewSurface()
    }

    private fun releaseGl() {
        if (dpy == EGL14.EGL_NO_DISPLAY) return
        try {
            if (eglPrev != EGL14.EGL_NO_SURFACE) { EGL14.eglDestroySurface(dpy, eglPrev); eglPrev = EGL14.EGL_NO_SURFACE }
            EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, eglSurf)
            if (eglCtx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, eglCtx)
        } catch (_: Exception) {}
        eglSurf = EGL14.EGL_NO_SURFACE
        eglCtx = EGL14.EGL_NO_CONTEXT
        maskReady = false
    }

    /** Le a copia reduzida do quadro e monta um histograma de luminancia de 64 faixas. */
    private fun readHistogram() {
        val n = bw * bh * 4
        val buf: ByteBuffer = histBuf?.takeIf { it.capacity() == n }
            ?: ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder()).also { histBuf = it }
        buf.position(0)
        GLES20.glReadPixels(0, 0, bw, bh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        val bins = IntArray(64)
        var i = 0
        while (i < n) {
            val r = buf.get(i).toInt() and 0xff; val g = buf.get(i + 1).toInt() and 0xff; val b = buf.get(i + 2).toInt() and 0xff
            bins[(r * 77 + g * 150 + b * 29) shr 10]++
            i += 16
        }
        if (histogramOn) onHistogram?.invoke(bins)
        if (scopesOn) {
            val wave = IntArray(96 * 64); val vec = IntArray(64 * 64)
            var y = 0
            while (y < bh) {
                var x = 0
                while (x < bw) {
                    val k = (y * bw + x) * 4
                    val r = buf.get(k).toInt() and 0xff; val g = buf.get(k + 1).toInt() and 0xff; val b = buf.get(k + 2).toInt() and 0xff
                    wave[(x * 96 / bw) * 64 + ((r * 77 + g * 150 + b * 29) shr 10)]++
                    val cb = ((-43 * r - 85 * g + 128 * b) shr 8) + 128; val cr = ((128 * r - 107 * g - 21 * b) shr 8) + 128
                    vec[(cr.coerceIn(0, 255) shr 2) * 64 + (cb.coerceIn(0, 255) shr 2)]++
                    x += 2
                }
                y += 2
            }
            onScopes?.invoke(wave, vec)
        }
        if (probe) {
            var sr = 0L; var sg = 0L; var sb = 0L; var cnt = 0
            for (yy in bh * 2 / 5 until bh * 3 / 5) for (xx in bw * 2 / 5 until bw * 3 / 5) {
                val k = (yy * bw + xx) * 4
                sr += buf.get(k).toInt() and 0xff; sg += buf.get(k + 1).toInt() and 0xff; sb += buf.get(k + 2).toInt() and 0xff; cnt++
            }
            if (cnt > 0) centerRgb = floatArrayOf(sr.toFloat() / cnt, sg.toFloat() / cnt, sb.toFloat() / cnt)
        }
    }

    // ---- foto: o quadro atual, no tamanho que a camera esta entregando, salvo em Pictures/AfincCam
    @Volatile private var photoWanted = false
    @Volatile var onPhoto: ((String?) -> Unit)? = null
    fun takePhoto() { photoWanted = true }

    private fun savePhoto() {
        photoWanted = false
        var name: String? = null
        val fb = IntArray(1); val tx = IntArray(1)
        try {
            val k = maxOf(1, camW / curW)
            val w = outW * k; val h = outH * k
            GLES20.glGenFramebuffers(1, fb, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            tx[0] = tex2d(w, h)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tx[0], 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex[0])           // a unidade 1 volta a ser a do desfoque
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pFinal, "uTexel"), 1f / w, 1f / h)
            quadDraw()
            val px = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pFinal, "uTexel"), 1f / outW, 1f / outH)
            Thread({
                try {
                    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                    px.position(0); bmp.copyPixelsFromBuffer(px)
                    val m = android.graphics.Matrix().apply { postScale(1f, -1f) }      // o GL le de baixo para cima
                    val up = android.graphics.Bitmap.createBitmap(bmp, 0, 0, w, h, m, false)
                    val file = "AfincCam_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".jpg"
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, file)
                        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AfincCam")
                    }
                    val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) { ctx.contentResolver.openOutputStream(uri)?.use { up.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }; name = file }
                    bmp.recycle(); up.recycle()
                } catch (e: Exception) { Log.w(tag, "foto: " + e.message) }
                onPhoto?.invoke(name)
            }, "afc-foto").start()
        } catch (e: Exception) {
            Log.w(tag, "foto: " + e.message)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            onPhoto?.invoke(null)
        } finally {
            GLES20.glDeleteFramebuffers(1, fb, 0)
            if (tx[0] != 0) GLES20.glDeleteTextures(1, tx, 0)
        }
    }

    private fun quadDraw() {
        GLES20.glEnableVertexAttribArray(0)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun onFrame(myGen: Int) {
        if (myGen != gen || eglCtx == EGL14.EGL_NO_CONTEXT) return
        val t = st ?: return
        try {
            t.updateTexImage()
            t.getTransformMatrix(stM)
            if (realtimeTs) {
                val cl = ((SystemClock.elapsedRealtimeNanos() - t.timestamp) / 1_000_000L).toInt()
                camLatMs = if (camLatMs == 0) cl else (camLatMs * 7 + cl) / 8
            }
            val blurOn = s.blur && maskReady
            // saida(u,v) -> origem(su,sv): gira a imagem no sentido horario por rotNow; espelho inverte u
            val a = FloatArray(3); val b = FloatArray(3)
            when (rotNow) {
                90 -> { a[1] = -1f; a[2] = 1f; b[0] = 1f }
                180 -> { a[0] = -1f; a[2] = 1f; b[1] = -1f; b[2] = 1f }
                270 -> { a[1] = 1f; b[0] = -1f; b[2] = 1f }
                else -> { a[0] = 1f; b[1] = 1f }
            }
            if (s.mirror) { a[2] += a[0]; a[0] = -a[0]; b[2] += b[0]; b[0] = -b[0] }

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)

            frameNo++
            val histDue = (probe || ((histogramOn || scopesOn) && eglPrev != EGL14.EGL_NO_SURFACE)) && frameNo % 6 == 0
            if (blurOn || histDue) {
                GLES20.glViewport(0, 0, bw, bh)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
                GLES20.glUseProgram(pCopy)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pCopy, "uCam"), 0)
                GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pCopy, "uSt"), 1, false, stM, 0)
                GLES20.glUniform3fv(GLES20.glGetUniformLocation(pCopy, "uA"), 1, a, 0)
                GLES20.glUniform3fv(GLES20.glGetUniformLocation(pCopy, "uB"), 1, b, 0)
                quadDraw()
                if (histDue) readHistogram()
            }
            if (blurOn) {
                GLES20.glUseProgram(pBlur)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(pBlur, "uTex"), 1)
                val spread = 0.6f + s.blurAmount.toFloat() * 2.4f
                val uDir = GLES20.glGetUniformLocation(pBlur, "uDir")
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                repeat(2) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[1])
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex[0])
                    GLES20.glUniform2f(uDir, spread / bw, 0f)
                    quadDraw()
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex[1])
                    GLES20.glUniform2f(uDir, 0f, spread / bh)
                    quadDraw()
                }
            }

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, outW, outH)
            GLES20.glUseProgram(pFinal)
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pFinal, "uA"), 1, a, 0)
            GLES20.glUniform3fv(GLES20.glGetUniformLocation(pFinal, "uB"), 1, b, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex[0])
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(pFinal, "uCam"), 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(pFinal, "uBlur"), 1)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(pFinal, "uMask"), 2)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(pFinal, "uSt"), 1, false, stM, 0)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uBlurOn"), if (blurOn) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uMir"), if (s.mirror != frontNow) 1f else 0f)
            GLES20.glUniform3f(GLES20.glGetUniformLocation(pFinal, "uBCS"),
                s.brightness.toFloat(), s.contrast.toFloat(), s.saturation.toFloat())
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uSharp"), s.sharpen.toFloat())
            GLES20.glUniform2f(GLES20.glGetUniformLocation(pFinal, "uTexel"), 1f / outW, 1f / outH)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uTest"), if (testPattern) 1f else 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uPeak"), 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uZebra"), 0f)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uFalse"), 0f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(pFinal, "uLut"), 3)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uLutN"), lutN.toFloat())
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uFlat"), if (s.profile == "flat" && !flatByCam) 1f else 0f)
            // na saida (OBS e gravacao) a LUT so entra se pedirem; no monitor ela entra sempre
            GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uLutOn"), if (lutReady && s.lutOut) 1f else 0f)
            quadDraw()

            EGLExt.eglPresentationTimeANDROID(dpy, eglSurf, t.timestamp)
            EGL14.eglSwapBuffers(dpy, eglSurf)
            if (photoWanted) savePhoto()

            // gravacao em qualidade propria: o mesmo quadro, no tamanho da gravacao
            // timelapse: so um quadro a cada intervalo vai para o arquivo, com o relogio refeito para tocar na taxa normal
            val lapseEvery = if (s.lapse > 0) maxOf(1L, Math.round(s.lapse * s.fps)) else 0L
            val lapseSkip = lapseEvery > 0 && (lapseIn++ % lapseEvery) != 0L
            if (eglRec != EGL14.EGL_NO_SURFACE && recW > 0 && !lapseSkip) {
                if (EGL14.eglMakeCurrent(dpy, eglRec, eglRec, eglCtx)) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    GLES20.glViewport(0, 0, recW, recH)
                    GLES20.glUniform2f(GLES20.glGetUniformLocation(pFinal, "uTexel"), 1f / recW, 1f / recH)
                    quadDraw()
                    EGLExt.eglPresentationTimeANDROID(dpy, eglRec, if (lapseEvery > 0) (lapseOut++) * (1_000_000_000L / s.fps) else t.timestamp)
                    EGL14.eglSwapBuffers(dpy, eglRec)
                }
                EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx)
                GLES20.glUniform2f(GLES20.glGetUniformLocation(pFinal, "uTexel"), 1f / outW, 1f / outH)
            }

            // monitor do telefone: mesmo quadro, com os assistentes; a transmissao ja saiu acima
            if (eglPrev != EGL14.EGL_NO_SURFACE && prevW > 0 && prevH > 0) {
                if (EGL14.eglMakeCurrent(dpy, eglPrev, eglPrev, eglCtx)) {
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    GLES20.glViewport(0, 0, prevW, prevH)
                    GLES20.glClearColor(0.043f, 0.043f, 0.047f, 1f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                    val sc = minOf(prevW.toFloat() / outW, prevH.toFloat() / outH)
                    val vw = (outW * sc).toInt(); val vh = (outH * sc).toInt()
                    val vx = (prevW - vw) / 2; val vy = (prevH - vh) / 2
                    if (magnify) {
                        // amplia 3x em volta do ponto de foco, sem sair da area da imagem
                        val k = 3
                        val c = afPoint
                        val cx = c?.get(0) ?: 0.5f; val cy = 1f - (c?.get(1) ?: 0.5f)
                        val mx = (vx + vw / 2f - cx * vw * k).toInt().coerceIn(vx + vw - vw * k, vx)
                        val my = (vy + vh / 2f - cy * vh * k).toInt().coerceIn(vy + vh - vh * k, vy)
                        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
                        GLES20.glScissor(vx, vy, vw, vh)
                        GLES20.glViewport(mx, my, vw * k, vh * k)
                    } else GLES20.glViewport(vx, vy, vw, vh)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uPeak"), if (peaking) 1f else 0f)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uZebra"), if (zebra && !falseColor) zebraLevel.coerceIn(0.55f, 0.985f) else 0f)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uFalse"), if (falseColor) 1f else 0f)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(pFinal, "uLutOn"), if (lutReady) 1f else 0f)
                    quadDraw()
                    GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
                    EGL14.eglSwapBuffers(dpy, eglPrev)
                }
                EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx)
            }
        } catch (e: Exception) {
            Log.w(tag, "frame: ${e.message}")
        }
    }
}
