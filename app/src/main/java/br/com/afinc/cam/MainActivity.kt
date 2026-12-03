package br.com.afinc.cam

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.GestureDetector
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.ScaleGestureDetector
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.OverScroller
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan

/**
 * Monitor de camera em tela cheia, no modelo das cameras de cinema:
 *  - faixa de leituras no topo (lente, fps, obturador, ISO, EV, branco, matiz, foco, zoom); tocar abre o ajuste;
 *  - ajuste por valores prontos, com ajuste fino por - / + e regua;
 *  - botao de gravar e seletor rapido de lente a direita;
 *  - barra de ferramentas embaixo (zebra, foco, false color, grade, guias...), com timecode.
 */
class MainActivity : Activity(), SurfaceHolder.Callback, SensorEventListener {
    private val ink = Color.rgb(11, 11, 12)
    private val ink2 = Color.rgb(26, 26, 29)
    private val ink3 = Color.rgb(44, 44, 48)
    private val blue = Color.rgb(45, 107, 235)
    private val blueL = Color.rgb(91, 141, 240)
    private val gray = Color.rgb(154, 154, 161)
    private val red = Color.rgb(215, 50, 40)
    private val green = Color.rgb(60, 220, 120)
    private val amber = Color.rgb(240, 190, 60)
    private val bar = Color.argb(150, 11, 11, 12)

    private lateinit var surface: SurfaceView
    private lateinit var overlay: Overlay
    private lateinit var hudRow: LinearLayout
    private lateinit var storage: TextView
    private lateinit var battery: TextView
    private lateinit var strip: LinearLayout
    private lateinit var presetRow: LinearLayout
    private lateinit var presetScroll: HorizontalScrollView
    private lateinit var wheel: Wheel
    private lateinit var rightCol: LinearLayout
    private lateinit var lensCol: LinearLayout
    private lateinit var recView: RecButton
    private lateinit var recTime: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var toolRow: LinearLayout
    private lateinit var tc: TextView
    private lateinit var lockView: TextView
    private lateinit var standbyView: TextView
    private lateinit var pairView: TextView
    private lateinit var camOffView: TextView
    private var menuView: View? = null
    private val h = Handler(Looper.getMainLooper())
    private val ui by lazy { getSharedPreferences("afinccam_ui", Context.MODE_PRIVATE) }

    private val hudKeys = listOf("lens", "fps", "shutter", "iso", "ev", "wb", "tint", "focus", "zoom", "look", "rec")
    private val hudLabels = mapOf("lens" to "LENTE", "fps" to "FPS", "shutter" to "OBTURADOR", "iso" to "ISO", "ev" to "EV",
        "wb" to "WB", "tint" to "MATIZ", "focus" to "FOCO", "zoom" to "ZOOM", "look" to "COR", "rec" to "GRAVAÇÃO")
    private val hudValues = HashMap<String, TextView>()
    private val hudCells = HashMap<String, LinearLayout>()
    private var param: String? = null
    private var wheelActs: List<() -> Unit> = emptyList()
    private var wheelLive = true
    private var wheelApplied = -1
    private var lastSent = 0L
    private var stripSig = ""

    private var grid = true
    private var level = true
    private var safe = false
    private var peaking = false
    private var zebra = false
    private var falseColor = false
    private var histo = false
    private var audioMeter = true
    private var guide = 0
    private val guideNames = arrayOf("GUIA", "16:9", "9:16", "1:1", "4:5", "2.39")
    private val guideRatios = floatArrayOf(0f, 16f / 9f, 9f / 16f, 1f, 4f / 5f, 2.39f)
    private var standby = false

    private var attached = false
    private var surfW = 0
    private var surfH = 0
    private var lensSig = ""
    private var roll = 0f
    private var focusAtMs = 0L
    private var lastZoomSent = 0L
    private var meterDb = -90f
    private var meterPeak = -90f
    private var meterPeakAt = 0L
    private var recording = false
    private var afLocked = false
    private var toolSig = ""
    private var magnify = false
    private var waveOn = false
    private var vecOn = false
    private var tallyShow = true
    private var volMode = 0                              // o que as teclas de volume fazem
    private val volNames = arrayOf("VOLUME", "GRAVAR", "ZOOM", "FOCO")
    private var rackA = -1.0                             // marcas da transicao de foco (0..1), -1 = nao marcada
    private var rackB = -1.0
    private var rackMs = 2000L
    private var zebraLevel = 95
    private val zebraLevels = intArrayOf(100, 95, 90, 80, 70)

    private var shMode = 0                       // 0 velocidade, 1 angulo, 2 anti-flicker 60 Hz, 3 anti-flicker 50 Hz
    private val shModeNames = arrayOf("1/x", "ÂNGULO", "60 Hz", "50 Hz")
    private val shutterDens = intArrayOf(30, 40, 50, 60, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1600, 2000, 4000, 8000)
    private val shutterAngles = doubleArrayOf(360.0, 270.0, 216.0, 180.0, 172.8, 144.0, 108.0, 90.0, 72.0, 45.0, 22.5, 11.25)
    private val isoStops = intArrayOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 6400)
    private val wbPresets = listOf("Tungstênio" to 3200, "Fluoresc." to 4000, "Sol" to 5600, "Nublado" to 6500, "Sombra" to 7500)

    private fun dp(v: Float) = v * resources.displayMetrics.density
    private fun dpi(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Float = 999f, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r); if (stroke != 0) setStroke(dpi(1), stroke)
    }
    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun svc(): CamService? = CamService.instance
    private fun engine(): CamEngine? = svc()?.engineOrNull()
    private var langShown = L.en
    private fun label(t: String, size: Float, color: Int, bold: Boolean = false, mono: Boolean = false, raw: Boolean = false) = TextView(this).apply {
        text = if (raw) t else L.t(t); textSize = size; setTextColor(color); maxLines = 1; includeFontPadding = false
        typeface = if (mono) Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
        else Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // o idioma precisa estar definido antes de montar a tela (o servico pode ainda nao ter subido)
        L.set(getSharedPreferences("afinccam", Context.MODE_PRIVATE).getString("lang", "pt") ?: "pt")
        langShown = L.en
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        window.attributes = window.attributes.apply {
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        shMode = ui.getInt("shMode", 0)
        grid = ui.getBoolean("grid", true); level = ui.getBoolean("level", true); safe = ui.getBoolean("safe", false)
        peaking = ui.getBoolean("peaking", false); zebra = ui.getBoolean("zebra", false); falseColor = ui.getBoolean("falseColor", false)
        histo = ui.getBoolean("histo", false); audioMeter = ui.getBoolean("audioMeter", true); guide = ui.getInt("guide", 0)
        zebraLevel = ui.getInt("zebraLevel", 95)
        waveOn = ui.getBoolean("waveOn", false); vecOn = ui.getBoolean("vecOn", false); tallyShow = ui.getBoolean("tallyShow", true)
        volMode = ui.getInt("volMode", 0)
        rackA = ui.getFloat("rackA", -1f).toDouble(); rackB = ui.getFloat("rackB", -1f).toDouble(); rackMs = ui.getLong("rackMs", 2000L)

        val root = FrameLayout(this).apply { setBackgroundColor(ink) }
        rootView = root
        surface = SurfaceView(this).also { it.holder.addCallback(this) }
        root.addView(surface, FrameLayout.LayoutParams(-1, -1))
        overlay = Overlay(this)
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))

        // ---------- topo: leituras tocaveis + espaco livre + bateria; logo abaixo, o ajuste do item aberto
        val topWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(10), dpi(6), dpi(14), dpi(6)); setBackgroundColor(bar)
        }
        hudRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (k in hudKeys) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dpi(11), dpi(4), dpi(11), dpi(5)); minimumWidth = dpi(58)
                setOnClickListener { selectParam(if (param == k) null else k) }
            }
            cell.addView(label(hudLabels[k] ?: k, 9f, gray).apply { letterSpacing = 0.12f; gravity = Gravity.CENTER })
            val v = label("—", 16f, Color.WHITE, bold = true).apply { gravity = Gravity.CENTER; setPadding(0, dpi(3), 0, 0) }
            cell.addView(v)
            hudValues[k] = v; hudCells[k] = cell
            hudRow.addView(cell)
        }
        top.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(hudRow) }, LinearLayout.LayoutParams(0, -2, 1f))
        storage = label("", 11f, gray, mono = true).apply { setPadding(dpi(10), 0, dpi(8), 0) }
        top.addView(storage)
        battery = label("", 12f, Color.WHITE, mono = true)
        top.addView(battery)
        topWrap.addView(top)

        strip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dpi(104), dpi(8), dpi(104), dpi(8))     // livra as lentes (esquerda) e a roleta (direita)
            setBackgroundColor(Color.argb(190, 11, 11, 12)); visibility = View.GONE
        }
        presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        presetScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(presetRow) }
        strip.addView(presetScroll)
        topWrap.addView(strip)
        root.addView(topWrap, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        // ---------- direita: lentes e gravar
        rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dpi(30), 0, 0, 0) }
        lensCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        rightCol.addView(lensCol)
        recView = RecButton(this)
        rightCol.addView(recView, LinearLayout.LayoutParams(dpi(68), dpi(68)).apply { topMargin = dpi(10) })
        recTime = label("", 12f, Color.WHITE, bold = true, mono = true).apply { gravity = Gravity.CENTER; setPadding(0, dpi(4), 0, 0) }
        rightCol.addView(recTime)
        root.addView(rightCol, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
        wheel = Wheel(this).apply { visibility = View.GONE }
        root.addView(wheel, FrameLayout.LayoutParams(dpi(96), -1, Gravity.END).apply { topMargin = dpi(50); bottomMargin = dpi(46) })

        // ---------- embaixo: ferramentas + timecode
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dpi(10), dpi(6), dpi(14), dpi(8)); setBackgroundColor(bar)
        }
        toolRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottomBar.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(toolRow) }, LinearLayout.LayoutParams(0, -2, 1f))
        tc = label("00:00:00:00", 17f, Color.WHITE, bold = true, mono = true).apply { setPadding(dpi(14), 0, 0, 0) }
        bottomBar.addView(tc)
        root.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        lockView = label("TRAVADO  ·  segure para destravar", 12f, Color.WHITE).apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding(0, 0, 0, dpi(64)); letterSpacing = 0.08f; visibility = View.GONE; isClickable = true
            setOnLongClickListener { visibility = View.GONE; true }
        }
        root.addView(lockView, FrameLayout.LayoutParams(-1, -1))
        // aparece sozinho quando um computador da rede pede para conectar
        pairView = label("", 15f, Color.WHITE, bold = true, mono = true).apply {
            gravity = Gravity.CENTER; setPadding(dpi(18), dpi(10), dpi(18), dpi(10))
            background = round(Color.argb(235, 11, 11, 12), 6f, blueL); visibility = View.GONE
        }
        root.addView(pairView, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = dpi(64) })
        camOffView = label("câmera desligada\n\nsegure na tela para ligar", 14f, gray).apply {
            maxLines = 4; gravity = Gravity.CENTER; visibility = View.GONE; setBackgroundColor(ink)
        }
        // logo acima da imagem e abaixo dos controles: cobre o ultimo quadro, que ficaria congelado na tela
        root.addView(camOffView, root.indexOfChild(overlay) + 1, FrameLayout.LayoutParams(-1, -1))
        standbyView = label("monitor desligado\n\ntoque para ligar  ·  segure para o menu", 14f, gray).apply {
            maxLines = 4; gravity = Gravity.CENTER
            setBackgroundColor(ink); visibility = View.GONE; isClickable = true
            setOnClickListener { setStandby(false) }
            setOnLongClickListener { holdMenu(null); true }
        }
        root.addView(standbyView, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        buildTools()
        goImmersive()
        ensureStarted()
    }

    private fun goImmersive() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) goImmersive() }

    // ------------------------------------------------------------------ pecas de interface

    /** Valor pronto (ISO 400, 1/60, Sol 5600 K...). Selecionado fica azul; "trava" ligada fica ambar. */
    private fun preset(text: String, on: Boolean, color: Int = blue, raw: Boolean = false, click: () -> Unit) = label(text, 14f, Color.WHITE, bold = on, raw = raw).apply {
        gravity = Gravity.CENTER
        setPadding(dpi(14), dpi(9), dpi(14), dpi(9)); background = round(if (on) color else Color.argb(150, 44, 44, 48), 6f)
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(6) }
    }

    /** Botao liga/desliga da barra de ferramentas. */
    private fun tool(text: String, on: Boolean, click: () -> Unit) = label(text, 11f, if (on) Color.WHITE else gray, bold = on).apply {
        gravity = Gravity.CENTER; letterSpacing = 0.08f
        // ligada = texto branco sobre um fundo discreto; desligada = so o texto cinza. O azul fica para o valor escolhido.
        setPadding(dpi(11), dpi(9), dpi(11), dpi(9)); background = if (on) round(Color.argb(52, 255, 255, 255), 5f) else null
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(2) }
    }

    private fun buildTools() {
        toolRow.removeAllViews()
        fun toggle(name: String, key: String, get: () -> Boolean, set: (Boolean) -> Unit) =
            toolRow.addView(tool(name, get()) { set(!get()); ui.edit().putBoolean(key, get()).apply(); applyAssists(); buildTools() })
        toolRow.addView(tool("CONEXÃO", false) { selectParam(if (param == "conn") null else "conn") })
        toolRow.addView(tool("PRESETS", false) { selectParam(if (param == "presets") null else "presets") })
        // toque liga/desliga; segurar troca o nivel a partir do qual a zebra aparece
        toolRow.addView(tool("ZEBRA " + zebraLevel, zebra) { zebra = !zebra; ui.edit().putBoolean("zebra", zebra).apply(); applyAssists(); buildTools() }.apply {
            setOnLongClickListener {
                zebraLevel = zebraLevels[(zebraLevels.indexOf(zebraLevel) + 1) % zebraLevels.size]; zebra = true
                ui.edit().putInt("zebraLevel", zebraLevel).putBoolean("zebra", true).apply(); applyAssists(); buildTools(); true
            }
        })
        toggle("FOCO", "peaking", { peaking }, { peaking = it })
        // lupa: amplia o monitor em volta do ponto de foco, para conferir a nitidez
        toolRow.addView(tool("LUPA", magnify) { magnify = !magnify; applyAssists(); buildTools() })
        toggle("FALSE COLOR", "falseColor", { falseColor }, { falseColor = it })
        toggle("GRADE", "grid", { grid }, { grid = it })
        toolRow.addView(tool(guideNames[guide], guide != 0) { guide = (guide + 1) % guideNames.size; ui.edit().putInt("guide", guide).apply(); buildTools() })
        toggle("SEGURA", "safe", { safe }, { safe = it })
        toggle("NÍVEL", "level", { level }, { level = it })
        toggle("HISTOGRAMA", "histo", { histo }, { histo = it })
        toggle("WAVEFORM", "waveOn", { waveOn }, { waveOn = it })
        toggle("VECTOR", "vecOn", { vecOn }, { vecOn = it })
        // toque liga/desliga o medidor; segurar abre o ganho e a escolha do microfone
        toolRow.addView(tool("ÁUDIO", audioMeter) { audioMeter = !audioMeter; ui.edit().putBoolean("audioMeter", audioMeter).apply(); applyAssists(); buildTools() }.apply {
            setOnLongClickListener { selectParam(if (param == "audio") null else "audio"); true }
        })
        // estes dois sao ajustes da camera (valem para o OBS e a gravacao), nao so do monitor
        fun camToggle(name: String, key: String) {
            val on = svc()?.snapshot()?.optBoolean(key) == true
            toolRow.addView(tool(name, on) { svc()?.uiSet(key, !on); h.postDelayed({ buildTools() }, 300) })
        }
        camToggle("ESTAB.", "stab")
        camToggle("MIC → OBS", "micLive")
        toolSig = svc()?.snapshot()?.let { "${it.optBoolean("stab")}${it.optBoolean("micLive")}" } ?: ""
        toolRow.addView(tool("FOTO", false) { svc()?.takePhoto() })
        toggle("TALLY", "tallyShow", { tallyShow }, { tallyShow = it })
        // teclas de volume do aparelho: volume normal, gravar, zoom continuo ou foco continuo
        toolRow.addView(tool("TECLAS: " + volNames[volMode], volMode != 0) { volMode = (volMode + 1) % volNames.size; ui.edit().putInt("volMode", volMode).apply(); buildTools() })
        toolRow.addView(tool("TRAVAR", false) { lockView.visibility = View.VISIBLE })
        toolRow.addView(tool("TELA", false) { setStandby(true) })
        overlay.invalidate()
    }

    // ------------------------------------------------------------------ ajuste do item aberto

    private fun selectParam(k: String?) {
        param = k
        wheel.stop()
        strip.visibility = View.GONE
        wheel.visibility = if (k == null) View.GONE else View.VISIBLE
        stripSig = ""
        if (k != null) buildStrip()
        updateHud()
    }

    private fun zoomMax(caps: JSONObject) = caps.optDouble("zoomMax", 10.0).coerceAtLeast(1.01)
    private fun angleOf(us: Long, fps: Int) = us * fps * 360.0 / 1_000_000.0
    private fun shutterLabel(us: Long, fps: Int) = if (shMode == 1) "%.0f°".format(angleOf(us, fps)) else "1/${(1_000_000.0 / us).roundToInt()}"

    private fun shutterList(caps: JSONObject, fps: Int): List<Int> {
        val maxUs = caps.optLong("shutterMaxUs", 33333); val minUs = caps.optLong("shutterMinUs", 100).coerceAtLeast(60)
        val raw: List<Long> = when (shMode) {
            1 -> shutterAngles.map { (it / 360.0 * 1_000_000.0 / fps).toLong() }
            2 -> (1..4).map { it * 1_000_000L / 120 }       // multiplos de meio ciclo de 60 Hz: sem cintilacao
            3 -> (1..4).map { it * 1_000_000L / 100 }
            else -> shutterDens.map { 1_000_000L / it }
        }
        return raw.filter { it in minUs..maxUs + 50 }.map { it.coerceAtMost(maxUs).toInt() }.distinct().sortedDescending()
    }

    private fun later(ms: Long = 250) { h.postDelayed({ if (!wheel.busy()) { stripSig = ""; buildStrip(); updateHud() } }, ms) }

    private val vib by lazy { getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator }
    /** Um "clique" curto a cada valor que passa pela roleta. */
    private fun tick() {
        try {
            if (Build.VERSION.SDK_INT >= 29) vib?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            else wheel.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {}
    }

    /** A roleta parou num valor (final) ou passou por ele (ao vivo). Lente e fps so valem ao soltar: reabrem a camera. */
    private fun onWheel(i: Int, final: Boolean) {
        val now = System.currentTimeMillis()
        if (!final && (!wheelLive || now - lastSent < 50)) return
        if (i != wheelApplied) {
            lastSent = now; wheelApplied = i
            wheelActs.getOrNull(i)?.invoke()
            updateHud()
        }
        if (final) later(if (wheelLive) 300 else 800)
    }

    /** Monta a roleta do item aberto e, abaixo dela, os atalhos (travas, presets com nome). */
    private fun buildStrip() {
        val sv = svc() ?: return
        val k = param ?: return
        if (wheel.busy()) return
        val s = sv.snapshot(); val caps = sv.capsJson()
        val man = s.optBoolean("aeManual"); val fps = s.optInt("fps", 30)
        val sig = "$k|$s|$shMode|${sv.currentLensId()}|${sv.presetNames()}|${sv.lutNames()}|${sv.pairPin()}${sv.pairedCount()}"
        if (sig == stripSig) return
        stripSig = sig
        presetRow.removeAllViews()
        val labels = ArrayList<String>(); val acts = ArrayList<() -> Unit>()
        var cur = 0; var live = true
        fun item(t: String, a: () -> Unit) { labels.add(t); acts.add(a) }
        fun chip(v: View) = presetRow.addView(v)
        when (k) {
            "lens" -> {
                live = false
                val id = sv.currentLensId()
                for (l in sv.engineOrNull()?.lenses ?: emptyList()) { if (l.id == id) cur = labels.size; item(l.label) { sv.uiSet("lens", l.id) } }
            }
            "fps" -> {
                live = false
                val opts = caps.optJSONArray("fpsOptions")
                val list = if (opts != null && opts.length() > 0) (0 until opts.length()).map { opts.getInt(it) } else listOf(fps)
                for (f in list) { if (f == fps) cur = labels.size; item("$f") { sv.uiSet("fps", f) } }
            }
            "shutter" -> {
                item("AUTO") { sv.uiSet("aeManual", false) }
                val list = shutterList(caps, fps); val us = s.optLong("shutterUs")
                val near = list.minByOrNull { abs(it - us) }
                for (v in list) { if (man && v == near) cur = labels.size; item(shutterLabel(v.toLong(), fps)) { sv.enterManualExposure(); sv.uiSet("shutterUs", v) } }
                chip(preset(shModeNames[shMode], false, color = ink3) { shMode = (shMode + 1) % shModeNames.size; ui.edit().putInt("shMode", shMode).apply(); later(0) }
                    .apply { background = round(Color.TRANSPARENT, 6f, gray) })
                chip(lockChip(s, "aeLock", "TRAVA AE"))
            }
            "iso" -> {
                item("AUTO") { sv.uiSet("aeManual", false) }
                val lo = caps.optInt("isoMin", 50); val hi = caps.optInt("isoMax", 800)
                val list = (isoStops.filter { it in lo..hi } + hi).distinct()
                val near = list.minByOrNull { abs(it - s.optInt("iso")) }
                for (v in list) { if (man && v == near) cur = labels.size; item("$v") { sv.enterManualExposure(); sv.uiSet("iso", v) } }
                chip(lockChip(s, "aeLock", "TRAVA AE"))
                val analog = caps.optInt("isoAnalogMax", 0)
                if (analog > 0) chip(label("  acima de ISO $analog o ganho é digital: mais ruído", 11f, gray))
            }
            "ev" -> {
                val step = caps.optDouble("evStep", 1.0 / 6.0); val lo = caps.optInt("evMin", -12); val hi = caps.optInt("evMax", 12)
                for (n in lo..hi) item(if (n == 0) "0" else "%+.1f".format(n * step)) { sv.uiSet("ev", n) }
                cur = (s.optInt("ev") - lo).coerceIn(0, hi - lo)
                chip(lockChip(s, "aeLock", "TRAVA AE"))
                if (man) chip(label("  exposição em manual: o EV só vale no automático", 11f, gray))
            }
            "wb" -> {
                val manual = s.optString("awb", "auto") == "manual"; val kel = s.optInt("wbKelvin", 5600)
                item("AUTO") { sv.uiSet("awb", "auto") }
                for (kv in 2500..9000 step 100) item("${kv}K") { if (sv.snapshot().optString("awb") != "manual") sv.uiSet("awb", "manual"); sv.uiSet("wbKelvin", kv) }
                if (manual) cur = (((kel - 2500) / 100.0).roundToInt() + 1).coerceIn(1, labels.size - 1)
                for ((name, kv) in wbPresets) chip(preset(name, manual && kv == kel) { sv.uiSet("awb", "manual"); sv.uiSet("wbKelvin", kv); later(0) })
                chip(preset("CARTÃO", sv.wbCardActive()) { sv.wbFromCard(); later(400) })
                chip(lockChip(s, "awbLock", "TRAVA WB"))
            }
            "tint" -> {
                for (t in -50..50 step 2) item(if (t == 0) "0" else "%+d".format(t)) { sv.uiSet("wbTint", t / 50.0) }
                cur = ((s.optDouble("wbTint", 0.0) * 50 + 50) / 2).roundToInt().coerceIn(0, labels.size - 1)
                chip(preset("ZERAR", false) { sv.uiSet("wbTint", 0.0); later(0) })
                if (s.optString("awb", "auto") != "manual") chip(label("  o matiz só vale com o WB em Kelvin", 11f, gray))
            }
            "focus" -> {
                val can = caps.optDouble("minFocus", 0.0) > 0.0
                val afm = s.optBoolean("afManual")
                item(if (can) "AF" else "FIXO") { sv.uiSet("afManual", false) }
                if (can) {
                    for (i in 0..50) item(focusLabel(i / 50.0, caps)) { if (!sv.snapshot().optBoolean("afManual")) sv.uiSet("afManual", true); sv.uiSet("focus", i / 50.0) }
                    if (afm) cur = (s.optDouble("focus", 0.0) * 50).roundToInt().coerceIn(0, 50) + 1
                    if (!afm) chip(lockChip(s, "afLock", "TRAVA AF"))
                    if (!afm && caps.optBoolean("faceAf")) chip(preset("ROSTO", s.optBoolean("faceAf")) { sv.uiSet("faceAf", !s.optBoolean("faceAf")); later(300) })
                    if (afm) {
                        // transicao de foco: marque dois pontos e va de um ao outro no tempo escolhido
                        val now = s.optDouble("focus", 0.0)
                        chip(preset("A " + (if (rackA >= 0) focusLabel(rackA, caps) else "marcar"), false) { rackA = now; ui.edit().putFloat("rackA", now.toFloat()).apply(); later(0) })
                        chip(preset("B " + (if (rackB >= 0) focusLabel(rackB, caps) else "marcar"), false) { rackB = now; ui.edit().putFloat("rackB", now.toFloat()).apply(); later(0) })
                        if (rackA >= 0 && rackB >= 0) {
                            chip(preset("A → B", false) { sv.rackFocus(rackA, rackB, rackMs); later(rackMs + 300) })
                            chip(preset("B → A", false) { sv.rackFocus(rackB, rackA, rackMs); later(rackMs + 300) })
                            chip(preset((rackMs / 1000).toString() + " s", false, color = ink3) { rackMs = when (rackMs) { 1000L -> 2000L; 2000L -> 4000L; else -> 1000L }; ui.edit().putLong("rackMs", rackMs).apply(); later(0) }
                                .apply { background = round(Color.TRANSPARENT, 6f, gray) })
                        }
                    }
                }
                chip(label("  toque: foca o ponto · toque longo: menu · dois toques: automático", 11f, gray))
            }
            "look" -> {
                // perfil de imagem (vale para OBS e gravacao) e LUT (no monitor; na saida so se pedirem)
                live = false
                val flat = s.optString("profile") == "flat"
                val curLut = s.optString("lut", "none")
                val luts = listOf("none", Luts.REC709) + sv.lutNames()
                for (n in luts) { if (n == curLut) cur = labels.size; item(lutName(n)) { sv.uiSet("lut", n) } }
                chip(preset("NORMAL", !flat) { sv.uiSet("profile", "normal"); later(400) })
                chip(preset("FLAT", flat) { sv.uiSet("profile", "flat"); later(400) })
                chip(preset("LUT NA SAÍDA", s.optBoolean("lutOut"), color = amber) { sv.uiSet("lutOut", !s.optBoolean("lutOut")); later(300) }
                    .apply { if (s.optBoolean("lutOut")) setTextColor(ink) })
                for ((key, name) in listOf("nr" to "RUÍDO", "edge" to "NITIDEZ")) {
                    val lv = s.optString(key, "off")
                    chip(preset(name + " " + when (lv) { "fast" -> "RÁPIDA"; "hq" -> "ALTA"; else -> "OFF" }, lv != "off") {
                        sv.uiSet(key, when (lv) { "off" -> "fast"; "fast" -> "hq"; else -> "off" }); later(400) })
                }
                chip(preset("+ .cube", false, color = ink3) { pickLut() }.apply { background = round(Color.TRANSPARENT, 6f, blueL) })
                if (curLut != "none" && curLut != Luts.REC709)
                    chip(preset("✕ LUT", false) { confirm("Excluir a LUT \"$curLut\"?") { sv.deleteLut(curLut); later(400) } }.apply { setTextColor(Color.rgb(255, 120, 105)) })
            }
            "rec" -> {
                // qualidade do arquivo gravado, independente do que vai para o OBS
                live = false
                val curSize = s.optString("recSize", "same")
                val opts = ArrayList<String>().apply { add("same"); caps.optJSONArray("recSizes")?.let { a -> for (i in 0 until a.length()) add(a.getString(i)) } }
                for (o in opts) { if (o == curSize) cur = labels.size; item(sizeName(o)) { sv.uiSet("recSize", o) } }
                val br = s.optInt("recBitrate", 0)
                chip(preset("AUTO", br == 0) { sv.uiSet("recBitrate", 0); later(900) })
                for (mb in listOf(10, 20, 35, 50, 80, 100)) chip(preset("$mb Mb", br == mb * 1000) { sv.uiSet("recBitrate", mb * 1000); later(900) })
                if (caps.optBoolean("hevc")) {
                    val h265 = s.optString("recCodec") == "h265"
                    chip(preset("H.264", !h265) { sv.uiSet("recCodec", "h264"); later(900) })
                    chip(preset("H.265", h265) { sv.uiSet("recCodec", "h265"); later(900) })
                }
                val pr = s.optInt("preRoll", 0)
                chip(preset(if (pr == 0) "PRÉ-GRAV." else "PRÉ $pr s", pr > 0) { sv.uiSet("preRoll", when (pr) { 0 -> 3; 3 -> 5; 5 -> 10; else -> 0 }); later(300) })
                val lp = s.optDouble("lapse", 0.0)
                chip(preset(if (lp <= 0) "TIMELAPSE" else "LAPSO " + (if (lp < 1) "0,5" else lp.toInt().toString()) + " s", lp > 0) {
                    sv.uiSet("lapse", when { lp <= 0 -> 0.5; lp < 1 -> 1.0; lp < 2 -> 2.0; lp < 5 -> 5.0; lp < 10 -> 10.0; else -> 0.0 }); later(900) })
                // claquete: cena e tomada no nome do arquivo; a tomada avanca sozinha a cada gravacao
                val sc = s.optInt("scene", 0)
                chip(preset(if (sc == 0) "CLAQUETE" else "CENA $sc", sc > 0) { sv.uiSet("scene", sc + 1); later(300) }.apply {
                    setOnLongClickListener { sv.uiSet("scene", 0); later(300); true }
                })
                if (sc > 0) chip(preset("TOMADA " + s.optInt("take", 1), false) { sv.uiSet("take", s.optInt("take", 1) + 1); later(300) }.apply {
                    setOnLongClickListener { sv.uiSet("take", 1); later(300); true }
                })
                chip(label("  grava a ${sv.bitrateKbps() / 1000} Mb/s", 11f, gray))
            }
            "audio" -> {
                val g = s.optInt("micGain", 0)
                for (db in -12..24 step 3) { if (db == g) cur = labels.size; item(if (db == 0) "0 dB" else "%+d dB".format(db)) { sv.uiSet("micGain", db) } }
                val src = s.optString("micSource", "auto")
                chip(preset("MIC AUTO", src == "auto") { sv.uiSet("micSource", "auto"); later(400) })
                caps.optJSONArray("mics")?.let { a ->
                    for (i in 0 until a.length()) { val m = a.getJSONObject(i); val id = m.optString("id")
                        chip(preset(m.optString("name").take(22), src == id) { sv.uiSet("micSource", id); later(400) }) }
                }
            }
            "conn" -> {
                // o cabo USB sempre funciona; a rede (Wi-Fi) so quando ligada aqui
                val net = sv.netOn
                chip(preset(if (net) "WI-FI LIGADO" else "WI-FI DESLIGADO", net) { sv.setNet(!net); later(300) })
                if (net) {
                    chip(label("CÓDIGO  " + sv.pairPin().chunked(3).joinToString(" ") + "  ", 17f, Color.WHITE, bold = true, mono = true))
                    chip(label("pedido uma vez a cada computador na rede (" + sv.pairedCount() + " pareado" + (if (sv.pairedCount() == 1) "" else "s") + ")   ", 11f, gray))
                    chip(preset("NOVO CÓDIGO", false) { confirm("Gerar um código novo? Os computadores pareados pela rede terão de parear de novo.") { sv.resetPairing(); later(250) } }
                        .apply { setTextColor(Color.rgb(255, 120, 105)) })
                } else chip(label("  só o cabo USB conecta · ligue para usar pela rede, sem cabo", 11f, gray))
            }
            "presets" -> {
                chip(preset("+ SALVAR", false, color = ink3) { askPresetName() }.apply { background = round(Color.TRANSPARENT, 6f, blueL) })
                for (n in sv.presetNames()) {
                    val del = { confirm("Excluir o preset \"$n\"?") { sv.deletePreset(n); later(250) } }
                    // nome (aplica) + X (exclui), colados como um botao so
                    chip(preset(n, false, raw = true) { sv.loadPreset(n); Toast.makeText(this, L.t("Preset \"$n\" aplicado"), Toast.LENGTH_SHORT).show(); later(700) }.apply {
                        setOnLongClickListener { del(); true }
                        (layoutParams as LinearLayout.LayoutParams).rightMargin = dpi(1)
                    })
                    chip(preset("✕", false) { del() }.apply { setTextColor(Color.rgb(255, 120, 105)); setPadding(dpi(12), dpi(9), dpi(12), dpi(9)) })
                }
                chip(preset("RESETAR", false) { confirm("Voltar todos os controles de imagem ao automático?") { sv.resetCamera(); later(700) } }
                    .apply { setTextColor(Color.rgb(255, 120, 105)) })
                chip(label("  toque no nome aplica · ✕ exclui", 11f, gray))
            }
            "zoom" -> {
                val n = ((zoomMax(caps) - 1.0) / 0.1 + 0.001).toInt().coerceAtLeast(0)
                for (i in 0..n) { val z = Math.round((1.0 + i * 0.1) * 10) / 10.0; item("%.1f×".format(z)) { sv.uiSet("zoom", z) } }
                cur = ((s.optDouble("zoom", 1.0) - 1.0) / 0.1).roundToInt().coerceIn(0, n)
            }
        }
        strip.visibility = if (presetRow.childCount == 0) View.GONE else View.VISIBLE
        wheelActs = acts; wheelLive = live; wheelApplied = cur
        wheel.set(labels.map { L.t(it) }, cur)
        wheel.visibility = if (labels.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Pergunta de sim/nao desenhada na propria tela (nao e um dialogo do sistema), para tambem funcionar pelo espelho. */
    private fun confirm(msg: String, yes: () -> Unit) {
        val scrim = FrameLayout(this).apply { setBackgroundColor(Color.argb(150, 0, 0, 0)); isClickable = true }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dpi(22), dpi(18), dpi(22), dpi(14))
            background = round(Color.rgb(20, 20, 22), 6f, ink3)
        }
        box.addView(label(msg, 15f, Color.WHITE).apply { maxLines = 4 }, LinearLayout.LayoutParams(dpi(360), -2))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        fun close() { rootView.removeView(scrim) }
        row.addView(preset("NÃO", false) { close() })
        row.addView(preset("SIM", true) { close(); yes() })
        box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dpi(16) })
        scrim.addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        rootView.addView(scrim, FrameLayout.LayoutParams(-1, -1))
    }

    /** Qualquer toque conta como uso (adia a espera automatica) e acorda a camera que dormiu sozinha. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) svc()?.touched()
        return super.dispatchTouchEvent(ev)
    }

    /**
     * Menu de segurar na tela: liga/desliga a camera, trava o foco no ponto e apaga a tela.
     * Desenhado no proprio app (como as confirmacoes), para tambem funcionar pelo espelho.
     */
    private fun holdMenu(lockFocus: (() -> Unit)?) {
        val sv = svc() ?: return
        menuView?.let { rootView.removeView(it) }
        val on = sv.camOn()
        val scrim = FrameLayout(this).apply { setBackgroundColor(Color.argb(150, 0, 0, 0)); isClickable = true }
        fun close() { rootView.removeView(scrim); menuView = null }
        scrim.setOnClickListener { close() }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dpi(10), dpi(10), dpi(10), dpi(10))
            background = round(Color.rgb(20, 20, 22), 6f, ink3); isClickable = true
        }
        fun item(text: String, strong: Boolean, act: () -> Unit) =
            box.addView(preset(text, strong) { close(); act() }.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dpi(260), -2).apply { topMargin = dpi(4); bottomMargin = dpi(4) })
        item(if (on) "DESLIGAR CÂMERA" else "LIGAR CÂMERA", true) {
            sv.uiCam(!on)
            camOffView.visibility = if (on) View.VISIBLE else View.GONE
            later(900)
        }
        if (on && lockFocus != null) item("TRAVAR FOCO AQUI", false) { lockFocus() }
        if (standby) item("LIGAR TELA", false) { setStandby(false) } else item("DESLIGAR TELA", false) { setStandby(true) }
        // quanto tempo sem ninguem vendo, gravando ou mexendo ate a camera se desligar sozinha
        val steps = listOf(0, 2, 5, 10, 30)
        val cur = sv.autoOff
        item("ESPERA AUTOMÁTICA: " + (if (cur == 0) "NUNCA" else "$cur MIN"), false) {
            sv.setAutoOff(steps[(steps.indexOf(cur).coerceAtLeast(0) + 1) % steps.size])
            h.postDelayed({ holdMenu(lockFocus) }, 150)
        }
        item(if (L.en) "LANGUAGE: EN  (PT-BR)" else "IDIOMA: PT-BR  (EN)", false) {
            sv.setLang(if (L.en) "pt" else "en")
            h.postDelayed({ if (L.en != langShown) { langShown = L.en; recreate() } else holdMenu(lockFocus) }, 200)
        }
        item("FECHAR", false) { }
        scrim.addView(box, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        rootView.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        menuView = scrim
    }

    /** Salva o estado atual com o proximo nome livre ("Preset 3"); o nome pode ser trocado salvando pelo painel. */
    private fun askPresetName() {
        val sv = svc() ?: return
        val have = sv.presetNames().toSet()
        var n = 1
        while ("Preset $n" in have) n++
        sv.savePreset("Preset $n")
        Toast.makeText(this, L.t("Salvo como \"Preset $n\""), Toast.LENGTH_SHORT).show()
        later(300)
    }

    private fun lutName(v: String) = when (v) { "none" -> "SEM LUT"; Luts.REC709 -> "REC.709"; else -> v.uppercase().take(16) }

    /** Abre o seletor de arquivos do Android para importar uma LUT .cube. */
    private fun pickLut() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 77)
        } catch (_: Exception) { Toast.makeText(this, L.t("Nenhum seletor de arquivos disponível"), Toast.LENGTH_SHORT).show() }
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data
        if (req != 77 || res != RESULT_OK || uri == null) return
        Thread {
            var msg = "Não é uma LUT 3D .cube válida (até 65 pontos)"
            try {
                var name = "LUT"
                contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) ?: name }
                val text = contentResolver.openInputStream(uri)?.use { ins ->
                    val out = ByteArrayOutputStream(); val buf = ByteArray(65536)
                    while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 40_000_000) break }
                    out.toString("UTF-8")
                } ?: ""
                svc()?.importCube(name, text)?.let { msg = "LUT \"$it\" importada" }
            } catch (_: Exception) {}
            h.post { Toast.makeText(this, L.t(msg), Toast.LENGTH_LONG).show(); goImmersive(); later(500) }
        }.start()
    }

    private fun sizeName(v: String) = when (v) { "3840x2160" -> "4K"; "1920x1080" -> "1080p"; "1280x720" -> "720p"; "same" -> "= OBS"; else -> v }

    private fun lockChip(s: JSONObject, key: String, name: String) =
        preset(name, s.optBoolean(key), color = amber) { svc()?.let { it.uiSet(key, !it.snapshot().optBoolean(key)) }; later(0) }
            .apply { if (s.optBoolean(key)) setTextColor(ink) }

    /** Valores da faixa de leituras. Automatico mostra o que o sensor esta fazendo, com "A". */
    private fun updateHud() {
        if (L.en != langShown) { langShown = L.en; h.post { recreate() }; return }
        val sv = svc() ?: return
        camOffView.visibility = if (sv.camOn()) View.GONE else View.VISIBLE
        val offText = if (sv.autoSlept) "câmera em espera (ninguém estava usando)\n\ntoque na tela para ligar" else "câmera desligada\n\nsegure na tela para ligar"
        if (camOffView.text.toString() != L.t(offText)) camOffView.text = L.t(offText)
        val s = sv.snapshot(); val caps = sv.capsJson()
        val man = s.optBoolean("aeManual"); val fps = s.optInt("fps", 30)
        val us = if (man) s.optLong("shutterUs") else sv.liveExpUs()
        val a = if (man) "" else " ᴬ"
        val manualWb = s.optString("awb", "auto") == "manual"
        val txt = mapOf(
            "lens" to sv.lensLabel().uppercase(),
            "fps" to "$fps",
            "shutter" to (if (us <= 0) "—" else shutterLabel(us, fps) + a),
            "iso" to "${if (man) s.optInt("iso") else sv.liveIso()}$a",
            "ev" to "%+.1f".format(s.optInt("ev") * caps.optDouble("evStep", 1.0 / 6.0)),
            "wb" to (if (manualWb) "${s.optInt("wbKelvin", 5600)}K" else "AUTO"),
            "tint" to "%+d".format((s.optDouble("wbTint", 0.0) * 50).roundToInt()),
            "focus" to (if (s.optBoolean("afManual")) focusLabel(s.optDouble("focus"), caps) else if (s.optBoolean("afLock")) "AF-L" else if (s.optBoolean("faceAf")) "ROSTO" else "AF"),
            "zoom" to "%.1f×".format(s.optDouble("zoom", 1.0)),
            "look" to ((if (s.optString("profile") == "flat") "FLAT" else "NORMAL") + (if (s.optString("lut", "none") != "none") " + LUT" else "")),
            "rec" to (sizeName(s.optString("recSize", "same")) + (if (s.optString("recCodec") == "h265") " H.265" else ""))
        )
        val aeL = s.optBoolean("aeLock"); val wbL = s.optBoolean("awbLock")
        for (k in hudKeys) {
            val v = hudValues[k] ?: continue
            v.text = L.t(txt[k] ?: "")
            afLocked = s.optBoolean("afLock") && !s.optBoolean("afManual")
            val locked = (aeL && (k == "iso" || k == "shutter" || k == "ev")) || (wbL && k == "wb") || (afLocked && k == "focus")
            val noisy = k == "iso" && caps.optInt("isoAnalogMax", 0).let { a -> a > 0 && (if (man) s.optInt("iso") else sv.liveIso()) > a }
            v.setTextColor(if (k == param) blueL else if (locked) amber else if (noisy) Color.rgb(255, 150, 110) else Color.WHITE)
            hudCells[k]?.background = if (k == param) round(Color.argb(70, 45, 107, 235), 5f) else null
        }
    }

    /** Botoes rapidos de lente: fator em relacao a principal (0.6x, 1x, 3x), M para macro, F para frontal. */
    private fun buildLensButtons(sv: CamService, e: CamEngine) {
        val cur = sv.currentLensId()
        val sig = e.lenses.joinToString("|") { it.id } + "#" + cur
        if (sig == lensSig) return
        lensSig = sig
        lensCol.removeAllViews()
        val main = e.lenses.firstOrNull { it.kind == "main" }
        for (l in e.lenses) {
            val t = when (l.kind) {
                "front" -> "F"; "macro" -> "M"; "main" -> "1×"
                else -> if (main != null && main.fov > 0 && l.fov > 0)
                    "%.1f×".format(tan(Math.toRadians(main.fov / 2)) / tan(Math.toRadians(l.fov / 2))).replace(".0×", "×") else l.label.take(2)
            }
            val on = l.id == cur
            lensCol.addView(label(t, 12f, if (on) ink else Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) Color.WHITE else Color.argb(150, 11, 11, 12)); setStroke(dpi(1), if (on) Color.WHITE else gray) }
                layoutParams = LinearLayout.LayoutParams(dpi(42), dpi(42)).apply { bottomMargin = dpi(7) }
                setOnClickListener { sv.uiSet("lens", l.id) }
            })
        }
    }

    // ------------------------------------------------------------------ ferramentas, servico, monitor

    private fun applyAssists() {
        val e = engine() ?: return
        e.peaking = peaking; e.zebra = zebra; e.falseColor = falseColor; e.histogramOn = histo
        e.zebraLevel = if (zebraLevel >= 100) 0.985f else zebraLevel / 100f
        e.magnify = magnify
        e.scopesOn = waveOn || vecOn
        e.onScopes = if (waveOn || vecOn) ({ w: IntArray, v: IntArray -> overlay.wave = w; overlay.vec = v; overlay.postInvalidate() }) else null
        if (!waveOn) overlay.wave = null
        if (!vecOn) overlay.vec = null
        e.onHistogram = if (histo) ({ bins: IntArray -> overlay.hist = bins; overlay.postInvalidate() }) else null
        if (!histo) overlay.hist = null
        e.setMeter(audioMeter && !standby)
    }

    private fun setStandby(v: Boolean) {
        standby = v
        svc()?.screenStandby = v
        standbyView.visibility = if (v) View.VISIBLE else View.GONE
        window.attributes = window.attributes.apply { screenBrightness = if (v) 0.02f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        if (v) { detach(); engine()?.setMeter(false) } else attach()
    }

    private fun ensureStarted() {
        val need = ArrayList<String>()
        if (!granted(Manifest.permission.CAMERA)) need.add(Manifest.permission.CAMERA)
        if (!granted(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) need.add(Manifest.permission.POST_NOTIFICATIONS)
        if (need.isNotEmpty()) requestPermissions(need.toTypedArray(), 1)
        else startForegroundService(Intent(this, CamService::class.java))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(code, perms, res)
        if (granted(Manifest.permission.CAMERA)) startForegroundService(Intent(this, CamService::class.java))
    }

    private fun attach() {
        val e = engine() ?: return
        if (standby || surfW <= 0 || !surface.holder.surface.isValid) return
        e.setPreview(surface.holder.surface, surfW, surfH)
        attached = true
        applyAssists()
    }

    private fun detach() { engine()?.setPreview(null, 0, 0); attached = false }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, hgt: Int) { surfW = w; surfH = hgt; attached = false; attach() }
    override fun surfaceDestroyed(holder: SurfaceHolder) { surfW = 0; surfH = 0; detach() }

    // ------------------------------------------------------------------ espelho da tela para o dock do OBS
    // A imagem do monitor (com zebra, false color etc.) vem do SurfaceView por PixelCopy; os controles sao
    // desenhados por cima. Vira um JPEG pequeno, so enquanto o dock estiver pedindo.

    private lateinit var rootView: FrameLayout
    @Volatile private var mirrorJpeg: ByteArray? = null
    @Volatile private var mirrorAskedAt = 0L
    private var mirrorBusy = false
    private var mirrorBmp: Bitmap? = null
    private val mirrorThread = HandlerThread("afc-mirror").apply { start() }
    private val mirrorH by lazy { Handler(mirrorThread.looper) }
    private val mirrorSource: () -> ByteArray? = { mirrorAskedAt = System.currentTimeMillis(); mirrorJpeg }

    // toques feitos no espelho do dock viram toques de verdade na tela (toque, toque longo, arrastar a roleta)
    private var remoteDown = 0L
    private val remoteTouch: (String, Float, Float) -> Unit = { a, x, y ->
        val now = SystemClock.uptimeMillis()
        if (a == "down") remoteDown = now
        if (remoteDown != 0L && rootView.width > 0) {
            val act = when (a) { "down" -> MotionEvent.ACTION_DOWN; "move" -> MotionEvent.ACTION_MOVE; "up" -> MotionEvent.ACTION_UP; else -> MotionEvent.ACTION_CANCEL }
            val ev = MotionEvent.obtain(remoteDown, now, act, x.coerceIn(0f, 1f) * rootView.width, y.coerceIn(0f, 1f) * rootView.height, 0)
            ev.source = InputDevice.SOURCE_TOUCHSCREEN
            try { rootView.dispatchTouchEvent(ev) } catch (_: Exception) {}
            ev.recycle()
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) remoteDown = 0L
        }
    }

    private val photoDone: (String?) -> Unit = { name ->
        Toast.makeText(this, L.t(if (name != null) "Foto salva em Pictures/AfincCam" else "Não foi possível salvar a foto"), Toast.LENGTH_SHORT).show()
    }

    // ---- teclas de volume: gravar num toque, ou zoom/foco continuos enquanto a tecla fica apertada
    private var keyDir = 0
    private val keyRamp = object : Runnable {
        override fun run() {
            val sv = svc()
            if (keyDir == 0 || sv == null) return
            if (volMode == 2) sv.nudgeZoom(if (keyDir > 0) 1.012 else 1 / 1.012) else if (volMode == 3) sv.nudgeFocus(keyDir * 0.004)
            h.postDelayed(this, 33)
        }
    }

    override fun onKeyDown(code: Int, e: KeyEvent): Boolean {
        if (volMode == 0 || (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN)) return super.onKeyDown(code, e)
        if (e.repeatCount == 0) {
            if (volMode == 1) svc()?.toggleRecording()
            else { keyDir = if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1; h.removeCallbacks(keyRamp); h.post(keyRamp) }
        }
        return true
    }

    override fun onKeyUp(code: Int, e: KeyEvent): Boolean {
        if (volMode == 0 || (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN)) return super.onKeyUp(code, e)
        keyDir = 0
        if (volMode >= 2) { svc()?.commitNudge(); later(300) }
        return true
    }

    /** Foco manual (0..1) escrito como distancia, quando a lente informa a escala. */
    private fun focusLabel(v: Double, caps: JSONObject): String {
        val min = caps.optDouble("minFocus", 0.0)
        if (v <= 0.0005) return "∞"
        if (min <= 0 || !caps.optBoolean("focusCal")) return "%.2f".format(v)
        val m = 1.0 / (v * min)
        return if (m >= 1.0) "%.1f m".format(m) else "%.0f cm".format(m * 100)
    }

    private val screenRequest: (Boolean) -> Unit = { on -> if (on == standby) setStandby(!on) }

    private val mirrorTick = object : Runnable {
        override fun run() {
            svc()?.let { sv ->
                sv.setScreenSource(mirrorSource); sv.onTouch = remoteTouch
                sv.onScreen = screenRequest
                sv.onPhotoUi = photoDone
                sv.wantStandby?.let { w -> sv.wantStandby = null; if (w != standby) setStandby(w) }
            }
            if (System.currentTimeMillis() - mirrorAskedAt < 2500) grabScreen() else mirrorJpeg = null
            h.postDelayed(this, 140)
        }
    }

    private fun grabScreen() {
        if (mirrorBusy || Build.VERSION.SDK_INT < 26) return
        val w0 = rootView.width; val h0 = rootView.height
        if (w0 <= 0 || h0 <= 0) return
        val scale = 960f / maxOf(w0, h0)
        val w = (w0 * scale).toInt(); val hh = (h0 * scale).toInt()
        val bmp = mirrorBmp?.takeIf { it.width == w && it.height == hh } ?: Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888).also { mirrorBmp = it }
        mirrorBusy = true
        val finish = {
            try {
                val c = Canvas(bmp)
                // os controles numa camada: o SurfaceView abre um furo transparente nela e a imagem aparece por baixo
                val layer = c.saveLayer(null, null)
                c.scale(scale, scale)
                rootView.draw(c)
                c.restoreToCount(layer)
                mirrorH.post {
                    try {
                        val o = ByteArrayOutputStream(96 * 1024)
                        bmp.compress(Bitmap.CompressFormat.JPEG, 72, o)
                        mirrorJpeg = o.toByteArray()
                    } catch (_: Exception) {}
                    h.post { mirrorBusy = false }
                }
            } catch (_: Exception) { mirrorBusy = false }
        }
        if (standby || !attached || !surface.holder.surface.isValid) { bmp.eraseColor(Color.BLACK); finish() }
        else try {
            PixelCopy.request(surface, bmp, { r -> if (r != PixelCopy.SUCCESS) bmp.eraseColor(Color.BLACK); finish() }, h)
        } catch (_: Exception) { bmp.eraseColor(Color.BLACK); finish() }
    }

    override fun onDestroy() { super.onDestroy(); mirrorThread.quitSafely() }

    private fun batteryText(): String {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return ""
        val lvl = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1); val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        return if (lvl < 0) "" else "${if (charging) "⚡" else ""}${lvl * 100 / scale}%"
    }

    private fun storageText(bitrateKbps: Int): String = try {
        @Suppress("DEPRECATION") val free = StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        val mins = if (bitrateKbps > 0) free * 8 / (bitrateKbps * 1000L + 128_000L) / 60 else 0
        "%.0f GB · %s".format(free / 1e9, if (mins >= 60) "${mins / 60}h%02d".format(mins % 60) else "$mins min")
    } catch (_: Exception) { "" }

    // timecode e medidor de audio pedem atualizacao mais rapida que o resto
    private val fast = object : Runnable {
        override fun run() {
            val sv = svc()
            if (sv != null && !standby) {
                val c = Calendar.getInstance()
                val fps = sv.snapshot().optInt("fps", 30).coerceAtLeast(1)
                tc.text = "%02d:%02d:%02d:%02d".format(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND), c.get(Calendar.MILLISECOND) * fps / 1000)
                if (audioMeter) {
                    val db = sv.engineOrNull()?.audioDb() ?: -90f
                    meterDb = if (db > meterDb) db else meterDb - 2.5f
                    val now = System.currentTimeMillis()
                    if (db >= meterPeak || now - meterPeakAt > 1500) { meterPeak = db; meterPeakAt = now }
                    overlay.invalidate()
                }
            }
            h.postDelayed(this, 66)
        }
    }

    private var tick = 0
    private val refresh = object : Runnable {
        override fun run() {
            val sv = svc()
            if (tick++ % 10 == 0) {
                val bt = batteryText()
                battery.text = bt
                battery.setTextColor(if (!bt.startsWith("⚡") && (bt.trimEnd('%').toIntOrNull() ?: 100) <= 15) red else Color.WHITE)
                if (sv != null) {
                    val hot = sv.thermal() >= 2 || sv.batteryTemp() >= 43f
                    storage.text = L.t(storageText(sv.bitrateKbps()) + " · %.0f°".format(sv.batteryTemp()) + (if (hot) " QUENTE" else ""))
                    storage.setTextColor(if (hot) red else gray)
                }
            }
            if (sv != null) {
                if (!attached) attach()
                val rec = sv.isRecording()
                if (rec != recording) { recording = rec; recView.invalidate() }
                val s = sv.recSeconds()
                recTime.text = if (rec) "%02d:%02d".format(s / 60, s % 60) else ""
                recTime.setTextColor(red)
                tc.setTextColor(if (rec) Color.rgb(255, 120, 105) else Color.WHITE)
                sv.engineOrNull()?.let { buildLensButtons(sv, it) }
                sv.snapshot().let { if ("${it.optBoolean("stab")}${it.optBoolean("micLive")}" != toolSig) buildTools() }
                val asked = sv.pairAsked()
                if (asked) pairView.text = L.t("CÓDIGO PARA CONECTAR   " + sv.pairPin().chunked(3).joinToString(" "))
                pairView.visibility = if (asked) View.VISIBLE else View.GONE
                if (!wheel.busy()) { updateHud(); if (param != null) buildStrip() }
                overlay.invalidate()
            }
            h.postDelayed(this, 400)
        }
    }

    override fun onResume() {
        super.onResume()
        goImmersive()
        h.post(refresh); h.post(fast); h.post(mirrorTick)
        applyAssists()
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        (sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))
            ?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    override fun onPause() {
        super.onPause()
        h.removeCallbacks(refresh); h.removeCallbacks(fast); h.removeCallbacks(mirrorTick)
        svc()?.let { it.setScreenSource(null); it.onTouch = null; it.onScreen = null; it.onPhotoUi = null }; mirrorJpeg = null
        engine()?.setMeter(false)
        (getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(ev: SensorEvent) {
        val gx = ev.values[0]; val gy = ev.values[1]
        if (abs(gx) < 1.5f && abs(gy) < 1.5f) return
        @Suppress("DEPRECATION") val rot = windowManager.defaultDisplay.rotation * 90
        var a = Math.toDegrees(atan2(gx.toDouble(), gy.toDouble())).toFloat() - rot
        while (a > 180f) a -= 360f
        while (a < -180f) a += 360f
        roll = roll * 0.8f + a * 0.2f
        if (level) overlay.invalidate()
    }

    /**
     * Roleta de valores, em pe na borda direita: arrasta (ou da um impulso) e o valor do centro e o escolhido.
     * Vibra a cada valor que passa; tocar num valor acima ou abaixo leva ate ele.
     */
    inner class Wheel(ctx: Context) : View(ctx) {
        private var items: List<String> = emptyList()
        private var index = 0
        private var pos = 0f                         // posicao continua, em px (indice * gap)
        private val gap = dp(46f)
        private var touching = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val scroller = OverScroller(ctx)
        private val bold = Typeface.create("sans-serif-medium", Typeface.BOLD)
        private val normal = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        fun busy() = touching || !scroller.isFinished
        fun stop() { scroller.forceFinished(true); touching = false }

        fun set(list: List<String>, i: Int) {
            items = list
            p.textSize = dp(19f); p.typeface = bold
            val w = maxOf(dp(84f), (list.maxOfOrNull { p.measureText(it) } ?: 0f) + dp(40f)).toInt()
            if (layoutParams.width != w) { layoutParams.width = w; requestLayout() }
            index = i.coerceIn(0, (list.size - 1).coerceAtLeast(0))
            pos = index * gap
            invalidate()
        }

        private fun maxPos() = (items.size - 1).coerceAtLeast(0) * gap

        private fun moveTo(np: Float) {
            pos = np.coerceIn(0f, maxPos())
            val i = (pos / gap).roundToInt()
            if (i != index) { index = i; tick(); onWheel(i, false) }
            invalidate()
        }

        /** Encaixa no valor mais proximo e avisa que parou. */
        private fun settle() {
            val target = index * gap
            if (abs(pos - target) > 1f) { scroller.startScroll(0, pos.toInt(), 0, (target - pos).toInt(), 140); postInvalidateOnAnimation() }
            else { pos = target; invalidate(); onWheel(index, true) }
        }

        private val det = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); return true }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean { moveTo(pos + dy); return true }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                scroller.fling(0, pos.toInt(), 0, (-vy * 0.7f).toInt(), 0, 0, 0, maxPos().toInt())
                postInvalidateOnAnimation(); return true
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val t = (index + ((e.y - height / 2f) / gap).roundToInt()).coerceIn(0, (items.size - 1).coerceAtLeast(0))
                if (t != index) { scroller.startScroll(0, pos.toInt(), 0, (t * gap - pos).toInt(), 180); postInvalidateOnAnimation() }
                return true
            }
        })

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (items.isEmpty()) return true
            touching = e.actionMasked != MotionEvent.ACTION_UP && e.actionMasked != MotionEvent.ACTION_CANCEL
            det.onTouchEvent(e)
            if (!touching && scroller.isFinished) settle()
            return true
        }

        override fun computeScroll() {
            if (scroller.isFinished) return
            if (scroller.computeScrollOffset()) {
                moveTo(scroller.currY.toFloat())
                if (scroller.isFinished) { if (!touching) settle() } else postInvalidateOnAnimation()
            } else if (!touching) settle()
        }

        override fun onDraw(c: Canvas) {
            if (items.isEmpty()) return
            val cy = height / 2f
            val edge = width - dp(6f)                 // os tracos da regua ficam na borda direita
            val tx = (width - dp(16f)) / 2f
            p.style = Paint.Style.FILL; p.color = Color.argb(170, 11, 11, 12)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
            // janela do valor escolhido
            p.color = Color.argb(70, 45, 107, 235)
            c.drawRoundRect(dp(5f), cy - gap / 2 + dp(3f), width - dp(18f), cy + gap / 2 - dp(3f), dp(5f), dp(5f), p)
            val first = ((pos - cy) / gap).toInt().coerceAtLeast(0)
            val last = (((pos + cy) / gap).toInt() + 1).coerceAtMost(items.size - 1)
            p.textAlign = Paint.Align.CENTER
            for (i in first..last) {
                val y = cy + i * gap - pos
                val fade = (1f - abs(y - cy) / cy).coerceIn(0.12f, 1f)
                val sel = i == index
                p.typeface = if (sel) bold else normal
                p.textSize = dp(if (sel) 19f else 15f)
                p.color = if (sel) Color.WHITE else Color.argb((fade * 230).toInt(), 200, 200, 206)
                c.drawText(items[i], tx, y - (p.descent() + p.ascent()) / 2f, p)
                p.color = Color.argb((fade * 200).toInt(), 154, 154, 161)
                c.drawRect(edge - dp(7f), y - dp(0.75f), edge, y + dp(0.75f), p)
            }
            p.color = blueL
            c.drawRect(edge - dp(12f), cy - dp(1.25f), edge, cy + dp(1.25f), p)
        }
    }

    /** Botao de gravar: anel branco com circulo vermelho; gravando, vira um quadrado vermelho. */
    inner class RecButton(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { setOnClickListener { svc()?.toggleRecording(); postDelayed({ invalidate() }, 300) } }
        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy)
            p.style = Paint.Style.FILL; p.color = Color.argb(120, 11, 11, 12); c.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = dp(3f); p.color = Color.WHITE; c.drawCircle(cx, cy, r - dp(2.5f), p)
            p.style = Paint.Style.FILL; p.color = red
            if (recording) { val q = r * 0.36f; c.drawRoundRect(cx - q, cy - q, cx + q, cy + q, dp(5f), dp(5f), p) }
            else c.drawCircle(cx, cy, r - dp(9f), p)
        }
    }

    // ------------------------------------------------------------------ desenho das ferramentas e toques na imagem

    inner class Overlay(ctx: Context) : View(ctx) {
        var hist: IntArray? = null
        var wave: IntArray? = null
        var vec: IntArray? = null
        private val waveBmp = android.graphics.Bitmap.createBitmap(96, 64, android.graphics.Bitmap.Config.ARGB_8888)
        private val vecBmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        private val wavePx = IntArray(96 * 64)
        private val vecPx = IntArray(64 * 64)
        private val soft = Paint().apply { isFilterBitmap = true }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val img = RectF()
        private var focusX = 0.5f
        private var focusY = 0.5f

        private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!img.contains(e.x, e.y)) return false
                focusX = (e.x - img.left) / img.width(); focusY = (e.y - img.top) / img.height()
                engine()?.focusAt(focusX, focusY)
                focusAtMs = System.currentTimeMillis()
                invalidate()
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                val inside = img.contains(e.x, e.y) && img.width() > 0
                val fx = if (inside) (e.x - img.left) / img.width() else 0.5f
                val fy = if (inside) (e.y - img.top) / img.height() else 0.5f
                holdMenu(if (!inside) null else ({
                    focusX = fx; focusY = fy
                    svc()?.let { it.uiSet("afManual", false); it.uiSet("afLock", true) }
                    afLocked = true
                    engine()?.focusAt(focusX, focusY)
                    focusAtMs = System.currentTimeMillis()
                    later(); invalidate()
                }))
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                svc()?.uiSet("afLock", false); afLocked = false
                engine()?.resetFocus(); focusAtMs = 0; later(); invalidate(); return true
            }
        })
        private val pinch = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var z = 1.0
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean { z = svc()?.zoom() ?: 1.0; return true }
            override fun onScale(d: ScaleGestureDetector): Boolean {
                z = (z * d.scaleFactor).coerceIn(1.0, 10.0)
                val now = System.currentTimeMillis()
                if (now - lastZoomSent > 60) { lastZoomSent = now; svc()?.uiSet("zoom", Math.round(z * 20) / 20.0) }
                return true
            }
        })

        override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); taps.onTouchEvent(e); return true }

        private fun frame(c: Canvas, r: RectF, color: Int, w: Float) {
            p.style = Paint.Style.STROKE; p.strokeWidth = w; p.color = color; c.drawRect(r, p)
        }

        override fun onDraw(c: Canvas) {
            val e = engine() ?: return
            val ow = e.outW.toFloat(); val oh = e.outH.toFloat()
            if (ow <= 0f || width == 0) return
            val sc = minOf(width / ow, height / oh)
            img.set((width - ow * sc) / 2f, (height - oh * sc) / 2f, (width + ow * sc) / 2f, (height + oh * sc) / 2f)
            val line = dp(1f)

            var area = img
            if (guide != 0) {
                val r = guideRatios[guide]
                var gw = img.width(); var gh = gw / r
                if (gh > img.height()) { gh = img.height(); gw = gh * r }
                val g = RectF(img.centerX() - gw / 2, img.centerY() - gh / 2, img.centerX() + gw / 2, img.centerY() + gh / 2)
                p.style = Paint.Style.FILL; p.color = Color.argb(140, 0, 0, 0)
                c.drawRect(img.left, img.top, img.right, g.top, p); c.drawRect(img.left, g.bottom, img.right, img.bottom, p)
                c.drawRect(img.left, g.top, g.left, g.bottom, p); c.drawRect(g.right, g.top, img.right, g.bottom, p)
                frame(c, g, Color.argb(230, 91, 141, 240), line * 1.5f)
                area = g
            }
            if (safe) {
                for ((k, a) in listOf(0.90f to 170, 0.80f to 110)) {
                    val w = area.width() * k; val hh = area.height() * k
                    frame(c, RectF(area.centerX() - w / 2, area.centerY() - hh / 2, area.centerX() + w / 2, area.centerY() + hh / 2), Color.argb(a, 255, 255, 255), line)
                }
            }
            if (grid) {
                p.style = Paint.Style.STROKE; p.strokeWidth = line; p.color = Color.argb(110, 255, 255, 255)
                for (i in 1..2) {
                    val x = area.left + area.width() * i / 3f; c.drawLine(x, area.top, x, area.bottom, p)
                    val y = area.top + area.height() * i / 3f; c.drawLine(area.left, y, area.right, y, p)
                }
                val k = dp(9f)
                p.color = Color.argb(190, 255, 255, 255)
                c.drawLine(img.centerX() - k, img.centerY(), img.centerX() + k, img.centerY(), p)
                c.drawLine(img.centerX(), img.centerY() - k, img.centerX(), img.centerY() + k, p)
            }
            if (level) {
                val ok = abs(roll) < 1.0f
                val len = minOf(img.width(), img.height()) * 0.22f
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(2f); p.color = if (ok) green else Color.argb(230, 255, 255, 255)
                c.save(); c.rotate(-roll, img.centerX(), img.centerY())
                c.drawLine(img.centerX() - len, img.centerY(), img.centerX() - dp(14f), img.centerY(), p)
                c.drawLine(img.centerX() + dp(14f), img.centerY(), img.centerX() + len, img.centerY(), p)
                c.restore()
                p.style = Paint.Style.FILL; p.textSize = dp(12f); p.typeface = Typeface.MONOSPACE; p.textAlign = Paint.Align.CENTER
                c.drawText("%+.1f°".format(roll), img.centerX(), img.centerY() + dp(30f), p)
            }
            if (e.afPoint != null) {
                val fresh = System.currentTimeMillis() - focusAtMs < 1200
                val fx = img.left + focusX * img.width(); val fy = img.top + focusY * img.height()
                val hs = dp(if (fresh) 34f else 26f)
                frame(c, RectF(fx - hs, fy - hs, fx + hs, fy + hs), if (afLocked) amber else if (fresh) blueL else Color.argb(200, 255, 255, 255), dp(if (fresh || afLocked) 2f else 1.3f))
                if (afLocked) {
                    p.style = Paint.Style.FILL; p.color = amber; p.textSize = dp(10f); p.typeface = Typeface.MONOSPACE; p.textAlign = Paint.Align.CENTER
                    c.drawText("AF-L", fx, fy - hs - dp(5f), p)
                }
                if (fresh) postInvalidateDelayed(120)
            }

            // canto inferior esquerdo, acima da barra de ferramentas: medidor de audio e, sobre ele, o histograma
            val x0 = dp(128f); val w = dp(150f)
            var bottom = bottomBar.top - dp(12f)
            if (audioMeter) {
                val mh = dp(7f); val y = bottom - mh
                p.style = Paint.Style.FILL; p.color = Color.argb(150, 11, 11, 12)
                c.drawRoundRect(x0 - dp(6f), y - dp(16f), x0 + w + dp(6f), y + mh + dp(6f), dp(8f), dp(8f), p)
                p.color = gray; p.textSize = dp(9f); p.typeface = Typeface.MONOSPACE; p.textAlign = Paint.Align.LEFT
                c.drawText("MIC  %.0f dB".format(meterPeak.coerceAtLeast(-60f)), x0, y - dp(4f), p)
                fun xOf(db: Float) = x0 + w * ((db + 60f) / 60f).coerceIn(0f, 1f)
                p.color = ink3; c.drawRect(x0, y, x0 + w, y + mh, p)
                val lvl = xOf(meterDb)
                p.color = green; c.drawRect(x0, y, minOf(lvl, xOf(-18f)), y + mh, p)
                if (meterDb > -18f) { p.color = amber; c.drawRect(xOf(-18f), y, minOf(lvl, xOf(-6f)), y + mh, p) }
                if (meterDb > -6f) { p.color = red; c.drawRect(xOf(-6f), y, lvl, y + mh, p) }
                p.color = Color.WHITE; val px = xOf(meterPeak); c.drawRect(px - dp(1f), y, px + dp(1f), y + mh, p)
                bottom = y - dp(24f)
            }
            val hg = hist
            if (hg != null) {
                val hh = dp(60f); val y0 = bottom - hh
                p.style = Paint.Style.FILL; p.color = Color.argb(150, 11, 11, 12)
                c.drawRoundRect(x0 - dp(6f), y0 - dp(6f), x0 + w + dp(6f), y0 + hh + dp(6f), dp(8f), dp(8f), p)
                val max = (hg.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
                val bw = w / hg.size
                for (i in hg.indices) {
                    p.color = when { i >= 60 -> red; i <= 2 -> blueL; else -> Color.argb(230, 255, 255, 255) }
                    val bh = hh * Math.sqrt((hg[i] / max).toDouble()).toFloat()
                    c.drawRect(x0 + i * bw, y0 + hh - bh, x0 + (i + 1) * bw, y0 + hh, p)
                }
            }
            // rosto acompanhado pelo foco
            val fp = e.facePoint
            if (fp != null && e.afPoint == null) {
                val fx = img.left + fp[0] * img.width(); val fy = img.top + fp[1] * img.height(); val hs = fp[2] * maxOf(img.width(), img.height())
                frame(c, RectF(fx - hs, fy - hs, fx + hs, fy + hs), Color.argb(220, 60, 220, 120), dp(1.5f))
            }
            // branco pelo cartao: onde por o cartao
            if (svc()?.wbCardActive() == true) {
                val hs = minOf(img.width(), img.height()) * 0.1f
                frame(c, RectF(img.centerX() - hs, img.centerY() - hs, img.centerX() + hs, img.centerY() + hs), amber, dp(2f))
                p.style = Paint.Style.FILL; p.color = amber; p.textSize = dp(12f); p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
                c.drawText(L.t("cartão cinza ou branco aqui"), img.centerX(), img.centerY() + hs + dp(18f), p)
                postInvalidateDelayed(200)
            }
            // waveform e vectorscope, no canto inferior direito (a esquerda da roleta, se ela estiver aberta)
            var sx1 = (if (wheel.visibility == View.VISIBLE) wheel.left.toFloat() else width.toFloat()) - dp(18f)
            val sBottom = bottomBar.top - dp(12f)
            val vv = vec
            if (vv != null) {
                val sz = dp(104f); val r = RectF(sx1 - sz, sBottom - sz, sx1, sBottom)
                var mx = 1; for (q in vv) if (q > mx) mx = q
                for (i in 0 until 64 * 64) { val q = vv[i]; val row = 63 - i / 64
                    vecPx[row * 64 + i % 64] = if (q == 0) 0 else Color.argb((60 + 195 * Math.sqrt(q.toDouble() / mx)).toInt().coerceAtMost(255), 190, 255, 205) }
                vecBmp.setPixels(vecPx, 0, 64, 0, 0, 64, 64)
                p.style = Paint.Style.FILL; p.color = Color.argb(170, 11, 11, 12); c.drawRoundRect(r.left - dp(5f), r.top - dp(5f), r.right + dp(5f), r.bottom + dp(5f), dp(5f), dp(5f), p)
                c.drawBitmap(vecBmp, null, r, soft)
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = Color.argb(110, 255, 255, 255)
                c.drawCircle(r.centerX(), r.centerY(), sz * 0.46f, p)
                c.drawLine(r.centerX() - dp(4f), r.centerY(), r.centerX() + dp(4f), r.centerY(), p); c.drawLine(r.centerX(), r.centerY() - dp(4f), r.centerX(), r.centerY() + dp(4f), p)
                // linha do tom de pele
                p.color = Color.argb(200, 240, 190, 60)
                c.drawLine(r.centerX(), r.centerY(), r.centerX() - 0.545f * sz * 0.46f, r.centerY() - 0.839f * sz * 0.46f, p)
                sx1 = r.left - dp(16f)
            }
            val ww = wave
            if (ww != null) {
                val wd = dp(200f); val ht = dp(104f); val r = RectF(sx1 - wd, sBottom - ht, sx1, sBottom)
                var mx = 1; for (q in ww) if (q > mx) mx = q
                for (col in 0 until 96) for (lv in 0 until 64) { val q = ww[col * 64 + lv]
                    wavePx[(63 - lv) * 96 + col] = if (q == 0) 0 else Color.argb((50 + 205 * Math.sqrt(q.toDouble() / mx)).toInt().coerceAtMost(255), 190, 255, 205) }
                waveBmp.setPixels(wavePx, 0, 96, 0, 0, 96, 64)
                p.style = Paint.Style.FILL; p.color = Color.argb(170, 11, 11, 12); c.drawRoundRect(r.left - dp(5f), r.top - dp(5f), r.right + dp(5f), r.bottom + dp(5f), dp(5f), dp(5f), p)
                c.drawBitmap(waveBmp, null, r, soft)
                // linhas de referencia: 100%, 50% e 0%
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(1f); p.color = Color.argb(70, 255, 255, 255)
                for (k in 0..2) { val yy = r.top + ht * k / 2f; c.drawLine(r.left, yy, r.right, yy, p) }
            }
            // tally: esta camera esta no ar no OBS
            if (tallyShow && svc()?.tally() == true) {
                p.style = Paint.Style.STROKE; p.strokeWidth = dp(6f); p.color = red; c.drawRect(dp(3f), dp(3f), width - dp(3f), height - dp(3f), p)
                p.style = Paint.Style.FILL; p.textSize = dp(12f); p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
                val tw = dp(64f); val ty = (if (strip.visibility == View.VISIBLE) strip.bottom.toFloat() else img.top) + dp(64f)
                c.drawRoundRect(width / 2f - tw / 2, ty - dp(16f), width / 2f + tw / 2, ty + dp(6f), dp(4f), dp(4f), p)
                p.color = Color.WHITE; c.drawText(L.t("NO AR"), width / 2f, ty, p)
            }
            // gravando: moldura vermelha em volta da tela inteira
            if (recording) { p.style = Paint.Style.STROKE; p.strokeWidth = dp(4f); p.color = red; c.drawRect(dp(2f), dp(2f), width - dp(2f), height - dp(2f), p) }
        }
    }
}
