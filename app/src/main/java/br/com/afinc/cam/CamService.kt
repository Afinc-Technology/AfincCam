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
        const val PORT = Proto.HTTP_PORT
        @Volatile var instance: CamService? = null
    }

    private val settings = Settings()
    private lateinit var server: Server
    private lateinit var engine: CamEngine
    private val main = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private lateinit var auth: Auth
    private lateinit var secure: Secure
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
        L.set(getSharedPreferences("afinccam", Context.MODE_PRIVATE).getString("lang", "pt") ?: "pt")
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cam", "Afinc Cam", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "cam")
            .setContentTitle(L.t("Afinc Cam ativo"))
            .setContentText(L.t("Transmitindo na porta $PORT"))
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

        try { prefs.getString("settings", null)?.let { settings.load(JSONObject(it)) } } catch (err: Exception) { Diag.e(err) }
        try { prefs.getString("presets", null)?.let { presets = JSONObject(it) } } catch (err: Exception) { Diag.e(err) }

        auth = Auth(this)
        server = Server(PORT, assets, ::onText, ::onJoin, ::httpJson, auth)
        engine = CamEngine(this, server, settings) { main.post { broadcastState() } }
        try { server.start() } catch (e: Exception) { Log.e("AfincCam", "porta $PORT ocupada", e) }
        secure = Secure(auth, PORT, Server.GUEST_PORT)
        try { secure.start() } catch (e: Exception) { Log.e("AfincCam", "canal cifrado nao abriu", e) }
        server.onDo = { j -> command(null, j) }
        server.diagText = ::diagText
        server.openFile = ::openFile
        server.deleteFile = ::deleteFile
        applyNet(prefs.getBoolean("net", false))
        autoOff = prefs.getInt("autoOff", 10)
        lastUse = System.currentTimeMillis()
        server.onTally = { on -> tallyOn = on; tallyAt = System.currentTimeMillis() }
        engine.onPhoto = { name -> main.post { onPhotoUi?.invoke(name) } }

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
        try { secure.stop() } catch (_: Exception) {}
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
            autoStandby()
            server.broadcast(live().put("t", "live").toString())
            main.postDelayed(this, 1000)
        }
    }

    // ---- rede opcional: por padrao so o cabo USB; pelo Wi-Fi so quando ligado aqui
    @Volatile var netOn = false
        private set
    private fun applyNet(on: Boolean) {
        netOn = on; server.netOn = on; secure.enabled = on
        if (!on) { server.dropRemote(); secure.dropAll() }
    }
    fun setNet(on: Boolean) = main.post { applyNet(on); prefs.edit().putBoolean("net", on).apply(); broadcastState() }

    // ---- idioma da interface (do app e, por tabela, das paginas do painel): pt (padrao) ou en; fica guardado
    fun setLang(lang: String) = main.post { L.set(lang); prefs.edit().putString("lang", L.code()).apply(); broadcastState() }

    // ---- espera automatica: sem ninguem vendo, gravando ou mexendo por um tempo, a camera se desliga para poupar
    // bateria; volta sozinha quando alguem passa a ver a imagem ou toca na tela
    @Volatile var autoOff = 10                  // minutos; 0 = nunca
        private set
    @Volatile private var lastUse = 0L
    @Volatile var autoSlept = false
        private set

    fun setAutoOff(min: Int) = main.post {
        autoOff = min.coerceIn(0, 120); prefs.edit().putInt("autoOff", autoOff).apply()
        lastUse = System.currentTimeMillis(); broadcastState()
    }

    /** Alguem tocou na tela do telefone. */
    fun touched() {
        lastUse = System.currentTimeMillis()
        if (autoSlept) main.post { wakeIfSlept() }
    }

    private fun wakeIfSlept() {
        if (!autoSlept) return
        autoSlept = false
        lastUse = System.currentTimeMillis()
        if (!engine.enabled) { engine.setCameraOn(true); main.postDelayed({ broadcastState() }, 600) }
    }

    private fun autoStandby() {
        val now = System.currentTimeMillis()
        val busy = server.watchers() > 0 || engine.recorder.active || wbCard
        if (busy) lastUse = now
        if (autoSlept) { if (busy) wakeIfSlept(); return }
        if (autoOff > 0 && engine.enabled && now - lastUse > autoOff * 60_000L) {
            autoSlept = true
            engine.setCameraOn(false)
            main.postDelayed({ broadcastState() }, 300)
        }
    }

    // ---- diagnostico: um texto para copiar e enviar quando algo nao funciona. Nao leva codigo de pareamento, chaves
    // nem nomes de arquivos; so o aparelho, a versao, o que a camera oferece, os ajustes e as ultimas ocorrencias.
    fun diagText(): String {
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (err: Exception) { "?" }
        val sb = StringBuilder()
        sb.append("Afinc Cam ").append(version).append('\n')
        sb.append("Aparelho: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" (").append(Build.DEVICE).append(")\n")
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("Idioma: ").append(L.code()).append(" | rede: ").append(if (netOn) "ligada" else "desligada").append('\n')
        sb.append("\nLentes:\n")
        for (l in engine.lenses) sb.append("  ").append(l.id).append(' ').append(l.kind).append(' ').append(l.label).append(" fov=").append(l.fov).append(" mp=").append(l.megapixels).append('\n')
        sb.append("\nCamera: ").append(engine.caps().toString()).append('\n')
        sb.append("\nAjustes: ").append(settings.toJson().toString()).append('\n')
        sb.append("\nEstado: ").append(live().toString()).append('\n')
        sb.append("\nOcorrencias:\n").append(Diag.dump().ifEmpty { "(nenhuma)" }).append('\n')
        return sb.toString()
    }

    // ---- gravacoes e fotos feitas pelo app: listar, baixar e apagar pelo painel
    private fun mediaUri(kind: String) =
        if (kind == "p") android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI else android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    private fun files(): String {
        val out = org.json.JSONArray()
        for (kind in listOf("v", "p")) {
            try {
                val cols = arrayOf(android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                    android.provider.MediaStore.MediaColumns.SIZE, android.provider.MediaStore.MediaColumns.DATE_ADDED)
                contentResolver.query(mediaUri(kind), cols, android.provider.MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    arrayOf("%AfincCam%"), android.provider.MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
                    while (c.moveToNext() && out.length() < 400)
                        out.put(JSONObject().put("kind", kind).put("id", c.getLong(0)).put("name", c.getString(1) ?: "").put("size", c.getLong(2)).put("date", c.getLong(3)))
                }
            } catch (err: Exception) { Diag.e(err);
            }
        }
        return JSONObject().put("files", out).put("recording", if (engine.recorder.active) engine.recorder.fileName else "").toString()
    }

    private fun openFile(kind: String, id: Long): Triple<java.io.InputStream, Long, String>? {
        val uri = android.content.ContentUris.withAppendedId(mediaUri(kind), id)
        var name = ""; var size = -1L
        contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, android.provider.MediaStore.MediaColumns.SIZE,
            android.provider.MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
            if (c.moveToFirst() && (c.getString(2) ?: "").contains("AfincCam")) { name = c.getString(0) ?: ""; size = c.getLong(1) }
        }
        if (size < 0) return null
        val ins = contentResolver.openInputStream(uri) ?: return null
        return Triple(ins, size, name)
    }

    private fun deleteFile(kind: String, id: Long): Boolean {
        val uri = android.content.ContentUris.withAppendedId(mediaUri(kind), id)
        var ours = false
        contentResolver.query(uri, arrayOf(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.provider.MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            ours = c.moveToFirst() && (c.getString(0) ?: "").contains("AfincCam") && !(engine.recorder.active && c.getString(1) == engine.recorder.fileName)
        }
        return ours && contentResolver.delete(uri, null, null) > 0
    }

    // ---- usado pela tela do telefone
    fun engineOrNull(): CamEngine? = if (::engine.isInitialized) engine else null
    fun currentLensId(): String = Lenses.resolve(engine.lenses, settings.lens)?.id ?: ""
    fun zoom(): Double = settings.zoom
    fun camOn(): Boolean = engine.enabled
    /** Liga ou desliga a camera pela tela do telefone. */
    fun uiCam(on: Boolean) = main.post { setCam(on) }
    /** Liga ou desliga a camera a pedido de alguem (tela, painel, atalho): deixa de ser a espera automatica. */
    private fun setCam(on: Boolean) {
        autoSlept = false; lastUse = System.currentTimeMillis()
        engine.setCameraOn(on); broadcastState(); main.postDelayed({ broadcastState() }, 600)
    }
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
    fun toggleRecording() = main.post { if (engine.recorder.active) engine.stopRecording() else startRec(settings.recAudio); broadcastState() }

    /** Comeca a gravar; com a claquete ligada, cena e tomada entram no nome do arquivo e a tomada avanca. */
    private fun startRec(audio: Boolean) {
        val withAudio = audio && settings.lapse <= 0           // timelapse nao tem som
        engine.recorder.label = if (settings.scene > 0) "C%02d_T%02d_".format(settings.scene, settings.take) else ""
        if (settings.scene > 0) { settings.take = (settings.take + 1).coerceAtMost(999); save() }
        engine.startRecording(withAudio)
    }

    /** Temperatura da bateria em graus e o nivel de aquecimento que o Android informa (0 = normal ... 3+ = serio). */
    fun batteryTemp(): Float = (registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
    fun thermal(): Int = if (Build.VERSION.SDK_INT >= 29) (getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus else 0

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
        put("autoOff", autoOff); put("autoSlept", autoSlept); put("watchers", server.watchers()); put("net", netOn); put("test", engine.testPattern); put("lang", L.code())
        put("temp", batteryTemp().toDouble()); put("thermal", thermal())
        registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { b ->
            val scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            put("battery", b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100 / scale)
            put("charging", b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0)
        }
        put("face", engine.facePoint != null); put("wbCard", wbCard); put("tally", tally())
        put("screenOff", !(getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive)
        put("flatByCam", engine.flatByCam); put("tonemap", engine.liveTonemap)
        put("rec", rec())
        put("stats", try { JSONObject(lastStats) } catch (err: Exception) { Diag.e(err); JSONObject() })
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
        "/files" -> files()
        else -> null
    }

    private fun onJoin(c: WsClient) {
        c.sendText(state())
        if (c.audioOnly) return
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
            Proto.Cmd.PING -> c.sendText(JSONObject().put("t", "pong").put("c", j.optDouble("c")).put("s", System.currentTimeMillis()).toString())
            Proto.Cmd.IDR -> engine.requestKey()
            Proto.Cmd.STATS -> lastStats = txt
            Proto.Cmd.GET -> c.sendText(state())
            // a pagina que recebe o video avisa quando deixa de estar a vista (fonte do OBS fora de cena)
            Proto.Cmd.VIS -> c.watching = j.optBoolean("on", true)
            else -> command(c, j)
        }
    }

    /** Comandos de quem controla: pelo painel (WebSocket), por HTTP (/do?t=...) ou pelos atalhos do computador. */
    private fun command(c: WsClient?, j: JSONObject) {
        lastUse = System.currentTimeMillis()
        // mexer nos controles acorda a camera que dormiu sozinha (menos os comandos que tratam disso eles mesmos)
        if (autoSlept && j.optString("t") !in setOf("cam", "cam_toggle", "auto_off")) main.post { wakeIfSlept() }
        when (j.optString("t")) {
            Proto.Cmd.AUTO_OFF -> setAutoOff(j.optInt("min", 10))
            Proto.Cmd.NET -> setNet(j.optBoolean("on", false))
            Proto.Cmd.LANG -> setLang(j.optString("v", "pt"))
            Proto.Cmd.TEST -> main.post { engine.testPattern = j.optBoolean("on", false); broadcastState() }
            Proto.Cmd.REC_TOGGLE -> main.post { if (engine.recorder.active) engine.stopRecording() else startRec(settings.recAudio); main.postDelayed({ broadcastState() }, 400) }
            Proto.Cmd.CAM_TOGGLE -> main.post { setCam(!engine.enabled) }
            // preset pela posicao na lista (1 = primeiro, em ordem alfabetica)
            Proto.Cmd.PRESET_INDEX -> presetNames().getOrNull(j.optInt("n", 1) - 1)?.let { loadPreset(it) }
            Proto.Cmd.LENS_NEXT -> main.post {
                val ids = engine.lenses.map { it.id }
                if (ids.size > 1) {
                    val cur = ids.indexOf(currentLensId())
                    applyImpact(settings.set("lens", ids[(cur + 1) % ids.size])); save(); broadcastState()
                }
            }
            Proto.Cmd.SET -> main.post {
                applyImpact(settings.set(j.optString("k"), j.opt("v")))
                save(); broadcastState()
            }
            Proto.Cmd.REC_START -> main.post { startRec(j.optBoolean("audio", settings.recAudio)); main.postDelayed({ broadcastState() }, 400) }
            // toque vindo do espelho no dock: a = down | move | up | cancel; x, y de 0 a 1 na tela do telefone
            Proto.Cmd.TOUCH -> main.post { onTouch?.invoke(j.optString("a"), j.optDouble("x", 0.0).toFloat(), j.optDouble("y", 0.0).toFloat()) }
            // ligar/desligar a camera e a tela a distancia
            Proto.Cmd.CAM -> main.post { setCam(j.optBoolean("on", true)) }
            Proto.Cmd.SCREEN -> main.post {
                val on = j.optBoolean("on", true)
                val h = onScreen
                if (h != null) h(on) else wantStandby = !on        // tela apagada: vale quando a tela voltar
                broadcastState()
            }
            Proto.Cmd.REC_STOP -> main.post { engine.stopRecording(); broadcastState() }
            Proto.Cmd.PRESET_SAVE -> savePreset(j.optString("name"))
            Proto.Cmd.PRESET_LOAD -> loadPreset(j.optString("name"))
            Proto.Cmd.PRESET_DEL -> deletePreset(j.optString("name"))
            Proto.Cmd.RESET -> resetCamera()
            Proto.Cmd.PHOTO -> engine.takePhoto()
            Proto.Cmd.WB_CARD -> wbFromCard()
            // LUT enviada pelo dock, ja convertida, em pedacos de texto base64
            Proto.Cmd.LUT_CHUNK -> main.post {
                if (j.optInt("i") == 0) lutUpload.setLength(0)
                lutUpload.append(j.optString("data"))
                if (j.optInt("i") == j.optInt("n") - 1) {
                    val ok = try { importLut(j.optString("name"), android.util.Base64.decode(lutUpload.toString(), android.util.Base64.DEFAULT)) } catch (err: Exception) { Diag.e(err); null }
                    lutUpload.setLength(0)
                    c?.sendText(JSONObject().put("t", "lut_result").put("ok", ok != null).put("name", ok ?: "").toString())
                }
            }
            Proto.Cmd.LUT_DEL -> deleteLut(j.optString("name"))
        }
    }

    // ---- presets e reset: usados pelo dock (acima) e pela tela do telefone

    // ---- tally: o PC renova o aviso a cada poucos segundos; sem renovar, ele expira
    @Volatile private var tallyOn = false
    @Volatile private var tallyAt = 0L
    fun tally(): Boolean = tallyOn && System.currentTimeMillis() - tallyAt < 8000

    // ---- foto
    @Volatile var onPhotoUi: ((String?) -> Unit)? = null
    fun takePhoto() = engine.takePhoto()

    // ---- ajustes continuos (teclas de volume, transicao de foco): mexem na camera sem gravar a cada passo
    fun nudgeZoom(factor: Double) = main.post { settings.zoom = (settings.zoom * factor).coerceIn(1.0, 10.0); engine.applyRequest() }
    fun nudgeFocus(delta: Double) = main.post {
        if (!settings.afManual) { settings.afManual = true; settings.focus = focusNow() }
        settings.focus = (settings.focus + delta).coerceIn(0.0, 1.0); engine.applyRequest()
    }
    fun commitNudge() = main.post { save(); broadcastState() }
    /** Onde a lente esta agora, na escala 0 (infinito) a 1 (mais perto). */
    fun focusNow(): Double {
        val min = engine.caps().optDouble("minFocus", 0.0)
        return if (min > 0) (engine.liveFocus / min).coerceIn(0.0, 1.0) else 0.0
    }

    /** Transicao de foco: vai de um ponto a outro, suavizando o comeco e o fim, no tempo pedido. */
    private var rackToken = 0
    fun rackFocus(from: Double, to: Double, ms: Long) = main.post {
        val token = ++rackToken
        val t0 = android.os.SystemClock.uptimeMillis()
        settings.afManual = true
        val step = object : Runnable {
            override fun run() {
                if (token != rackToken) return
                val k = ((android.os.SystemClock.uptimeMillis() - t0).toDouble() / ms).coerceIn(0.0, 1.0)
                val e = k * k * (3 - 2 * k)
                settings.focus = from + (to - from) * e
                engine.applyRequest()
                if (k < 1.0) main.postDelayed(this, 33) else { save(); broadcastState() }
            }
        }
        step.run()
    }

    /**
     * Branco pelo cartao: com um cartao cinza ou branco no centro da imagem, ajusta temperatura e matiz ate o
     * centro ficar neutro. Mede, corrige um pouco, mede de novo; para quando acerta ou depois de algumas tentativas.
     */
    @Volatile private var wbCard = false
    fun wbCardActive() = wbCard
    fun wbFromCard() = main.post {
        if (wbCard) return@post
        wbCard = true
        if (settings.awb != "manual") { settings.awb = "manual"; settings.wbTint = 0.0 }
        engine.centerRgb = null
        engine.probe = true
        engine.applyRequest()
        var tries = 0
        val step = object : Runnable {
            override fun run() {
                val c = engine.centerRgb
                engine.centerRgb = null
                var done = ++tries > 16
                if (c != null && c[0] > 8 && c[1] > 8 && c[2] > 8) {
                    val rb = c[0] / c[2]; val gm = c[1] / ((c[0] + c[2]) / 2f)
                    if (Math.abs(rb - 1f) < 0.025f && Math.abs(gm - 1f) < 0.025f) done = true
                    else {
                        // mais Kelvin no ajuste = imagem mais quente; sobra de vermelho pede menos Kelvin
                        settings.wbKelvin = (settings.wbKelvin * Math.pow((1.0 / rb), 0.6)).toInt().coerceIn(2000, 12000)
                        settings.wbTint = (settings.wbTint + (gm - 1.0) * 1.6).coerceIn(-1.0, 1.0)
                        engine.applyRequest()
                    }
                }
                if (done) { wbCard = false; engine.probe = false; save(); broadcastState() }
                else main.postDelayed(this, 380)
            }
        }
        main.postDelayed(step, 500)
    }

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
    fun resetPairing() { auth.reset(); server.dropRemote(); secure.dropAll() }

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
