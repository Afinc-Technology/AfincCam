package br.com.afinc.cam

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Grava no telefone o mesmo H.264 que vai para o OBS (sem recodificar, custo zero de CPU),
 * em Movies/AfincCam. Audio do microfone do telefone e opcional.
 */
class Recorder(private val ctx: Context, private val mic: Mic) {
    private val tag = "AfincCam"
    private val lock = Any()
    private var muxer: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var vFormat: MediaFormat? = null
    private var vTrack = -1
    private var aTrack = -1
    private var started = false
    private var gotKey = false
    private var basePts = 0L
    private var lastAudioPts = -1L

    @Volatile var active = false
    @Volatile var fileName = ""
    @Volatile var startedAt = 0L
    @Volatile var bytes = 0L
    @Volatile var withAudio = false
    @Volatile var lastError = ""
        set(v) { if (v.isNotEmpty() && v != field) Diag.i("gravacao: $v"); field = v }
    /** Trecho extra do nome do arquivo (cena e tomada), definido antes de gravar. */
    @Volatile var label = ""

    fun canRecordAudio() = mic.allowed()

    /** Um quadro ja codificado, guardado para a pre-gravacao. */
    class Frame(val data: ByteArray, val ptsUs: Long, val key: Boolean)
    private var preroll: List<Frame> = emptyList()

    fun start(videoFormat: MediaFormat, wantAudio: Boolean, before: List<Frame> = emptyList()): Boolean {
      synchronized(lock) {
        if (active) return true
        lastError = ""
        try {
            val name = "AfincCam_" + label + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AfincCam")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val u = ctx.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("sem acesso ao armazenamento")
            val fd = ctx.contentResolver.openFileDescriptor(u, "rw") ?: throw IllegalStateException("arquivo nao abriu")
            uri = u; pfd = fd
            muxer = MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            vFormat = videoFormat
            preroll = before
            vTrack = -1; aTrack = -1; started = false; gotKey = false; bytes = 0; lastAudioPts = -1
            fileName = name
            startedAt = System.currentTimeMillis()
            withAudio = wantAudio && canRecordAudio()
            active = true
            if (withAudio) {
                mic.startAac(::onAudioFormat, ::onAudio)
            } else beginLocked(null)
            return true
        } catch (e: Exception) {
            lastError = "gravacao nao iniciou: ${e.message}"
            Log.e(tag, "rec start", e)
            cleanupLocked(false)
            return false
        }
      }
    }

    private fun beginLocked(audioFormat: MediaFormat?) {
        val m = muxer ?: return
        vTrack = m.addTrack(vFormat!!)
        if (audioFormat != null) aTrack = m.addTrack(audioFormat)
        m.start()
        started = true
        // pre-gravacao: o que aconteceu antes de apertar gravar, a partir do primeiro quadro-chave guardado
        val pre = preroll
        preroll = emptyList()
        val from = pre.indexOfFirst { it.key }
        if (from >= 0) try {
            gotKey = true
            basePts = pre[from].ptsUs
            for (i in from until pre.size) {
                val fr = pre[i]
                val bi = MediaCodec.BufferInfo()
                bi.set(0, fr.data.size, maxOf(0L, fr.ptsUs - basePts), if (fr.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                m.writeSampleData(vTrack, ByteBuffer.wrap(fr.data), bi)
                bytes += bi.size
            }
        } catch (e: Exception) { Log.w(tag, "pre-gravacao: " + e.message) }
    }

    private fun onAudioFormat(f: MediaFormat) { synchronized(lock) { if (active && !started) beginLocked(f) } }

    /** true enquanto a gravacao ainda espera o primeiro keyframe. */
    fun needsKey() = active && started && !gotKey

    fun onVideo(buf: ByteBuffer, info: MediaCodec.BufferInfo, isKey: Boolean) {
      synchronized(lock) {
        if (!active) return
        // o microfone nao respondeu a tempo: grava sem audio em vez de perder a tomada
        if (!started && System.currentTimeMillis() - startedAt > 2000) { withAudio = false; beginLocked(null) }
        if (!started) return
        if (!gotKey) {
            if (!isKey) return
            gotKey = true
            basePts = info.presentationTimeUs
        }
        try {
            val bi = MediaCodec.BufferInfo()
            bi.set(buf.position(), buf.remaining(), maxOf(0L, info.presentationTimeUs - basePts),
                if (isKey) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            muxer?.writeSampleData(vTrack, buf, bi)
            bytes += bi.size
        } catch (e: Exception) { Log.w(tag, "rec video: ${e.message}") }
      }
    }

    private fun onAudio(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
      synchronized(lock) {
        if (!active || !started || !gotKey || aTrack < 0) return
        val pts = info.presentationTimeUs - basePts
        if (pts < 0 || pts <= lastAudioPts) return
        try {
            val bi = MediaCodec.BufferInfo()
            bi.set(buf.position(), buf.remaining(), pts, 0)
            muxer?.writeSampleData(aTrack, buf, bi)
            lastAudioPts = pts
            bytes += bi.size
        } catch (e: Exception) { Log.w(tag, "rec audio: ${e.message}") }
      }
    }

    fun stop() {
        val hadAudio: Boolean
        synchronized(lock) { if (!active) return; hadAudio = withAudio }
        if (hadAudio) mic.stopAac()
        synchronized(lock) { cleanupLocked(gotKey) }
    }

    private fun cleanupLocked(keep: Boolean) {
        active = false
        try { if (started) muxer?.stop() } catch (e: Exception) { Log.w(tag, "muxer stop: ${e.message}") }
        try { muxer?.release() } catch (_: Exception) {}
        muxer = null
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
        val u = uri
        uri = null
        if (u != null) try {
            if (keep) ctx.contentResolver.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            else ctx.contentResolver.delete(u, null, null)
        } catch (err: Exception) { Diag.e(err) }
        started = false
    }
}

/** Pico em dBFS de um bloco PCM de 16 bits. */
internal fun peakDb(peak: Int): Float = if (peak <= 0) -90f else (20.0 * Math.log10(peak / 32768.0)).toFloat().coerceIn(-90f, 0f)

/**
 * O microfone do telefone, lido uma vez so e repartido entre quem precisa:
 * medidor de nivel, audio ao vivo para o OBS (PCM) e gravacao (AAC).
 * O relogio do AAC e o mesmo do sensor da camera (elapsedRealtime).
 */
class Mic(private val ctx: Context) {
    companion object { const val RATE = 48000; const val BLOCK = 1920 /* 20 ms, 16 bits mono */ }

    @Volatile var db = -90f
    @Volatile var meter = false
    /** Ganho linear aplicado ao sinal (1 = sem ganho). */
    @Volatile var gain = 1f
    /** Entrada preferida (microfone USB, fone com fio...); null = a que o Android escolher. */
    @Volatile var device: android.media.AudioDeviceInfo? = null
    @Volatile private var restart = false
    /** Troca a entrada com a leitura em andamento. */
    fun reopen() { restart = true }
    /** Bloco PCM de 20 ms e o relogio de parede (ms) do seu inicio. */
    @Volatile var onPcm: ((ByteArray, Long) -> Unit)? = null
    @Volatile private var aacFormat: ((MediaFormat) -> Unit)? = null
    @Volatile private var aacData: ((ByteBuffer, MediaCodec.BufferInfo) -> Unit)? = null
    @Volatile private var aacOn = false
    @Volatile private var aacLive = false
    private var worker: Thread? = null
    private val lock = Any()

    fun allowed() = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    private fun wanted() = meter || onPcm != null || aacOn

    /** Liga a leitura se alguem precisa; ela se encerra sozinha quando ninguem mais precisa. */
    fun update() {
        synchronized(lock) {
            if (allowed() && wanted() && worker == null) worker = thread(name = "afc-mic") { loop() }
        }
    }

    fun startAac(onFormat: (MediaFormat) -> Unit, onData: (ByteBuffer, MediaCodec.BufferInfo) -> Unit) {
        aacFormat = onFormat; aacData = onData; aacOn = true
        update()
    }

    fun stopAac() {
        aacOn = false
        val until = System.currentTimeMillis() + 1200
        while (aacLive && System.currentTimeMillis() < until) try { Thread.sleep(15) } catch (_: Exception) { break }
        aacFormat = null; aacData = null
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        var rec: AudioRecord? = null
        var enc: MediaCodec? = null
        var failed = false
        try {
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, 8192))
            device?.let { try { rec.preferredDevice = it } catch (err: Exception) { Diag.e(err) } }
            restart = false
            rec.startRecording()
            val buf = ByteArray(BLOCK)
            val info = MediaCodec.BufferInfo()
            while (wanted() && !restart) {
                var n = 0
                while (n < buf.size) { val r = rec.read(buf, n, buf.size - n); if (r <= 0) break; n += r }
                if (n < buf.size) { Thread.sleep(5); continue }
                val endUs = SystemClock.elapsedRealtimeNanos() / 1000
                val wall = System.currentTimeMillis() - 20
                var pk = 0
                var i = 0
                val g = gain
                if (g != 1f) {
                    // ganho no proprio bloco, com corte no limite: vale para o medidor, o OBS e a gravacao
                    while (i + 1 < n) {
                        var v = (((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xff)) * g).toInt()
                        // limitador: acima de ~-3 dB o sinal e comprimido em vez de cortar seco
                        if (v > 23000) v = 23000 + (v - 23000) / 5 else if (v < -23000) v = -23000 + (v + 23000) / 5
                        v = v.coerceIn(-32768, 32767)
                        buf[i] = v.toByte(); buf[i + 1] = (v shr 8).toByte()
                        val a = Math.abs(v); if (a > pk) pk = a
                        i += 2
                    }
                } else while (i + 1 < n) { val v = Math.abs((buf[i + 1].toInt() shl 8) or (buf[i].toInt() and 0xff)); if (v > pk) pk = v; i += 8 }
                db = peakDb(pk)
                onPcm?.invoke(buf.copyOf(), wall)

                if (aacOn && enc == null) {
                    val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                        setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                        setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
                        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                    }
                    enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { it.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); it.start() }
                    aacLive = true
                }
                val e = enc
                if (e != null && !aacOn) {
                    try { e.stop() } catch (_: Exception) {}
                    try { e.release() } catch (_: Exception) {}
                    enc = null; aacLive = false
                } else if (e != null) {
                    val ii = e.dequeueInputBuffer(5_000)
                    if (ii >= 0) {
                        val ib = e.getInputBuffer(ii)!!
                        ib.clear(); ib.put(buf, 0, n)
                        e.queueInputBuffer(ii, 0, n, endUs - 20_000, 0)
                    }
                    while (true) {
                        val oi = e.dequeueOutputBuffer(info, 0)
                        if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) aacFormat?.invoke(e.outputFormat)
                        else if (oi >= 0) {
                            val ob = e.getOutputBuffer(oi)
                            if (ob != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                ob.position(info.offset); ob.limit(info.offset + info.size)
                                aacData?.invoke(ob, info)
                            }
                            e.releaseOutputBuffer(oi, false)
                        } else break
                    }
                }
            }
        } catch (e: Exception) {
            failed = true
            Log.e("AfincCam", "microfone", e)
        } finally {
            try { rec?.stop() } catch (_: Exception) {}
            try { rec?.release() } catch (_: Exception) {}
            try { enc?.stop() } catch (_: Exception) {}
            try { enc?.release() } catch (_: Exception) {}
            aacLive = false
            db = -90f
            if (failed) try { Thread.sleep(1500) } catch (_: Exception) {}      // nao insistir em laco se o microfone esta ocupado
            synchronized(lock) { worker = null }
            if (wanted()) update()
        }
    }
}
