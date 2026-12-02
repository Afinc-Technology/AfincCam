package br.com.afinc.cam

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.OrientationEventListener
import org.json.JSONObject

/** Servico em primeiro plano: mantem camera + servidor vivos com a tela apagada ou o app em segundo plano. */
class CamService : Service() {
    companion object {
        const val PORT = 8080
        @Volatile var instance: CamService? = null
    }

    private val settings = Settings()
    private lateinit var server: Server
    private lateinit var engine: CamEngine
    private val main = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private lateinit var auth: Auth
    private var presets = JSONObject()
    @Volatile private var lastStats = "{}"
    @Volatile private var fpsOut = 0
    private var prevFrames = 0
    private var orient: OrientationEventListener? = null
    private var pendingRot = -1
    private val prefs by lazy { getSharedPreferences("afinccam", Context.MODE_PRIVATE) }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cam", "Afinc Cam", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "cam")
            .setContentTitle("Afinc Cam ativo")
            .setContentText("Transmitindo na porta $PORT")
            .setSmallIcon(R.drawable.ic_stat_cam)
            .setContentIntent(pi).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 30) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(1, n, type)
        } else startForeground(1, n)

        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "afinccam:stream").apply { acquire() }

        try { prefs.getString("settings", null)?.let { settings.load(JSONObject(it)) } } catch (_: Exception) {}
        try { prefs.getString("presets", null)?.let { presets = JSONObject(it) } } catch (_: Exception) {}

        auth = Auth(this)
        server = Server(PORT, assets, ::onText, ::onJoin, ::httpJson, auth)
        engine = CamEngine(this, server, settings) { main.post { broadcastState() } }
        try { server.start() } catch (e: Exception) { Log.e("AfincCam", "porta $PORT ocupada", e) }

        orient = object : OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o < 0) return                       // deitado na mesa: mantem a ultima
                val b = ((o + 45) / 90 * 90) % 360
                val d = Math.abs(((o - b + 540) % 360) - 180)   // histerese: so troca perto do centro do quadrante
                if (b == pendingRot || d > 25) return
                pendingRot = b
                main.removeCallbacks(applyRot)
                main.postDelayed(applyRot, 700)
            }
        }.also { if (it.canDetectOrientation()) it.enable() }

        engine.start()
        main.postDelayed(tick, 1000)
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        instance = null
        main.removeCallbacksAndMessages(null)
        try { orient?.disable() } catch (_: Exception) {}
        engine.stopRecording()
        engine.stop()
        server.stop()
        try { wake?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    private val applyRot = Runnable {
        if (pendingRot >= 0 && pendingRot != engine.deviceRot) {
            engine.deviceRot = pendingRot
            if (settings.autoRotate) engine.restart()
            broadcastState()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val f = engine.framesOut
            fpsOut = f - prevFrames
            prevFrames = f
            server.broadcast(live().put("t", "live").toString())
            main.postDelayed(this, 1000)
        }
    }

    // ---- usado pela tela do telefone
    fun engineOrNull(): CamEngine? = if (::engine.isInitialized) engine else null
    fun currentLensId(): String = Lenses.resolve(engine.lenses, settings.lens)?.id ?: ""
    fun zoom(): Double = settings.zoom
    fun snapshot(): JSONObject = settings.toJson()
    fun fps(): Int = fpsOut
    fun bitrateKbps(): Int = engine.recKbps()
    fun capsJson(): JSONObject = engine.caps()
    fun liveIso(): Int = engine.liveIso
    fun liveExpUs(): Long = engine.liveExpUs
    /** Passa para exposicao manual partindo do que o automatico estava usando, para a imagem nao pular. */
    fun enterManualExposure() = main.post {
        if (!settings.aeManual) {
            if (engine.liveIso > 0) settings.iso = engine.liveIso
            if (engine.liveExpUs > 0) settings.shutterUs = engine.liveExpUs.toInt()
            settings.aeManual = true
            engine.applyRequest(); save(); broadcastState()
        }
    }
    fun uiSet(k: String, v: Any) = main.post { applyImpact(settings.set(k, v)); save(); broadcastState() }
    fun infoLine(): String = "ISO ${engine.liveIso}  1/${if (engine.liveExpUs > 0) 1_000_000 / engine.liveExpUs else 0}  ${engine.outW}×${engine.outH}  $fpsOut fps"
    fun statusLine(): String =
        if (engine.lastError.isNotEmpty()) "Erro: ${engine.lastError}"
        else "${engine.outW}×${engine.outH} · $fpsOut fps · ${server.streams.size} receptor(es)"
    fun lensLabel(): String = Lenses.resolve(engine.lenses, settings.lens)?.label ?: ""
    fun isRecording() = engine.recorder.active
    fun recSeconds(): Long = if (engine.recorder.active) (System.currentTimeMillis() - engine.recorder.startedAt) / 1000 else 0
    fun toggleRecording() = main.post { if (engine.recorder.active) engine.stopRecording() else engine.startRecording(settings.recAudio); broadcastState() }

    private fun rec(): JSONObject = engine.recorder.let { r ->
        JSONObject().put("active", r.active).put("file", r.fileName)
            .put("secs", if (r.active) (System.currentTimeMillis() - r.startedAt) / 1000 else 0)
            .put("mb", Math.round(r.bytes / 104857.6) / 10.0).put("audio", r.withAudio)
            .put("micOk", r.canRecordAudio()).put("error", r.lastError)
            .put("w", if (engine.recW > 0) engine.recW else engine.outW).put("h", if (engine.recW > 0) engine.recH else engine.outH)
            .put("kbps", engine.recKbps()).put("own", engine.recW > 0).put("codec", engine.recCodecName())
    }

    private fun live(): JSONObject = JSONObject().apply {
        put("running", engine.running); put("error", engine.lastError)
        put("fps", fpsOut); put("iso", engine.liveIso); put("expUs", engine.liveExpUs)
        put("encLat", engine.encLatMs); put("camLat", engine.camLatMs); put("encMode", engine.encMode)
        put("rotEff", engine.effectiveRotation()); put("deviceRot", engine.deviceRot)
        put("w", engine.outW); put("h", engine.outH)
        put("receivers", server.streams.size)
        put("camOn", engine.enabled); put("standby", screenStandby)
        put("screenOff", !(getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive)
        put("flatByCam", engine.flatByCam); put("tonemap", engine.liveTonemap)
        put("rec", rec())
        put("stats", try { JSONObject(lastStats) } catch (_: Exception) { JSONObject() })
    }

    private fun state(): String = JSONObject().apply {
        put("t", "state")
        put("app", "Afinc Cam"); put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
        put("s", settings.toJson())
        put("caps", engine.caps())
        put("live", live())
        put("presets", presets)
        put("luts", org.json.JSONArray(Luts.names(this@CamService)))
    }.toString()

    private fun broadcastState() = server.broadcast(state())

    private fun save() {
        prefs.edit().putString("settings", settings.toJson().toString())
            .putString("presets", presets.toString()).apply()
    }

    private fun httpJson(path: String): String? = when (path) {
        "/state" -> state()
        "/stats" -> lastStats
        else -> null
    }

    private fun onJoin(c: WsClient) {
        c.sendText(state())
        if (c.path.startsWith("/stream")) engine.requestKey()
    }

    private fun applyImpact(impact: Int) {
        when (impact) {
            Settings.REOPEN -> engine.restart()
            Settings.REQ -> engine.applyRequest()
            Settings.BITRATE -> engine.setBitrate()
            Settings.MIC -> engine.micChanged()
            Settings.LUT -> engine.lutChanged()
        }
    }

    private fun onText(c: WsClient, txt: String) {
        val j = JSONObject(txt)
        when (j.optString("t")) {
            "ping" -> c.sendText(JSONObject().put("t", "pong").put("c", j.optDouble("c")).put("s", System.currentTimeMillis()).toString())
            "idr" -> engine.requestKey()
            "stats" -> lastStats = txt
            "get" -> c.sendText(state())
            "set" -> main.post {
                applyImpact(settings.set(j.optString("k"), j.opt("v")))
                save(); broadcastState()
            }
            "rec_start" -> main.post { engine.startRecording(j.optBoolean("audio", settings.recAudio)); main.postDelayed({ broadcastState() }, 400) }
            // toque vindo do espelho no dock: a = down | move | up | cancel; x, y de 0 a 1 na tela do telefone
            "touch" -> main.post { onTouch?.invoke(j.optString("a"), j.optDouble("x", 0.0).toFloat(), j.optDouble("y", 0.0).toFloat()) }
            // ligar/desligar a camera e a tela a distancia
            "cam" -> main.post { engine.setCameraOn(j.optBoolean("on", true)); main.postDelayed({ broadcastState() }, 600) }
            "screen" -> main.post {
                val on = j.optBoolean("on", true)
                val h = onScreen
                if (h != null) h(on) else wantStandby = !on        // tela apagada: vale quando a tela voltar
                broadcastState()
            }
            "rec_stop" -> main.post { engine.stopRecording(); broadcastState() }
            "preset_save" -> savePreset(j.optString("name"))
            "preset_load" -> loadPreset(j.optString("name"))
            "preset_del" -> deletePreset(j.optString("name"))
            "reset" -> resetCamera()
            // LUT enviada pelo dock, ja convertida, em pedacos de texto base64
            "lut_chunk" -> main.post {
                if (j.optInt("i") == 0) lutUpload.setLength(0)
                lutUpload.append(j.optString("data"))
                if (j.optInt("i") == j.optInt("n") - 1) {
                    val ok = try { importLut(j.optString("name"), android.util.Base64.decode(lutUpload.toString(), android.util.Base64.DEFAULT)) } catch (_: Exception) { null }
                    lutUpload.setLength(0)
                    c.sendText(JSONObject().put("t", "lut_result").put("ok", ok != null).put("name", ok ?: "").toString())
                }
            }
            "lut_del" -> deleteLut(j.optString("name"))
        }
    }

    // ---- presets e reset: usados pelo dock (acima) e pela tela do telefone

    /** A tela do app recebe "ligar/desligar o monitor"; se ela nao estiver aberta, o pedido fica guardado. */
    @Volatile var onScreen: ((Boolean) -> Unit)? = null
    @Volatile var wantStandby: Boolean? = null
    @Volatile var screenStandby = false

    /** Quem recebe os toques do espelho (a tela, enquanto aberta). */
    @Volatile var onTouch: ((String, Float, Float) -> Unit)? = null

    fun setScreenSource(f: (() -> ByteArray?)?) { server.screenJpeg = f }

    // ---- pareamento (rede): a tela mostra o codigo e deixa trocar
    fun pairPin(): String = auth.pin
    fun pairAsked(): Boolean = System.currentTimeMillis() - auth.askedAt < 60_000
    fun pairedCount(): Int = auth.count()
    fun resetPairing() { auth.reset(); server.dropRemote() }

    private val lutUpload = StringBuilder()
    fun lutNames(): List<String> = Luts.names(this)

    /** Guarda a LUT (formato interno) e ja a escolhe. Devolve o nome final, ou null se os dados nao servem. */
    fun importLut(name: String, data: ByteArray): String? {
        val nm = Luts.save(this, name, data) ?: return null
        main.post { settings.lut = nm; engine.lutChanged(); save(); broadcastState() }
        return nm
    }
    fun importCube(name: String, text: String): String? = Luts.parseCube(text)?.let { importLut(name, it) }

    fun deleteLut(name: String) = main.post {
        Luts.delete(this, name)
        if (settings.lut == name) { settings.lut = "none"; engine.lutChanged() }
        save(); broadcastState()
    }

    fun presetNames(): List<String> = presets.keys().asSequence().toList().sorted()

    fun savePreset(raw: String) = main.post {
        val name = raw.trim()
        if (name.isNotEmpty()) {
            // o preset guarda o TIPO da lente, para valer em outro aparelho
            val p = settings.toJson()
            Lenses.resolve(engine.lenses, settings.lens)?.let { p.put("lens", it.kind.takeIf { k -> engine.lenses.count { l -> l.kind == k } == 1 } ?: it.id) }
            presets.put(name, p); save(); broadcastState()
        }
    }

    private fun shape() = "${Lenses.resolve(engine.lenses, settings.lens)?.id}|${settings.width}x${settings.height}|${settings.fps}|${settings.blur}|${settings.rotation}|${settings.autoRotate}|${settings.recSize}|${settings.recBitrate}"

    private fun loadJson(p: JSONObject) {
        val before = shape()
        settings.load(p)
        if (before != shape()) engine.restart() else { engine.setBitrate(); engine.applyRequest() }
        engine.micChanged(); engine.lutChanged()
        save(); broadcastState()
    }

    fun loadPreset(name: String) = main.post { presets.optJSONObject(name)?.let { loadJson(it) } }

    fun deletePreset(name: String) = main.post { presets.remove(name); save(); broadcastState() }

    /** Volta os controles de imagem ao padrao (tudo automatico). Lente, resolucao, fps, bitrate e giro ficam como estao. */
    fun resetCamera() = main.post {
        val d = Settings().toJson()
        for (k in listOf("lens", "size", "fps", "bitrate", "rotation", "autoRotate", "mirror", "recAudio")) d.remove(k)
        engine.resetFocus()
        loadJson(d)
    }
}
