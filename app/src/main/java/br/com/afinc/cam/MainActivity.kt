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
    internal val ink = Color.rgb(11, 11, 12)
    private val ink2 = Color.rgb(26, 26, 29)
    internal val ink3 = Color.rgb(44, 44, 48)
    private val blue = Color.rgb(45, 107, 235)
    internal val blueL = Color.rgb(91, 141, 240)
    internal val gray = Color.rgb(154, 154, 161)
    internal val red = Color.rgb(215, 50, 40)
    internal val green = Color.rgb(60, 220, 120)
    internal val amber = Color.rgb(240, 190, 60)
    private val bar = Color.argb(150, 11, 11, 12)

    private lateinit var surface: SurfaceView
    internal lateinit var overlay: Overlay
    private lateinit var hudRow: LinearLayout
    private lateinit var storage: TextView
    private lateinit var battery: TextView
    internal lateinit var strip: LinearLayout
    internal lateinit var presetRow: LinearLayout
    private lateinit var presetScroll: HorizontalScrollView
    internal lateinit var wheel: Wheel
    private lateinit var rightCol: LinearLayout
    private lateinit var lensCol: LinearLayout
    private lateinit var recView: RecButton
    private lateinit var recTime: TextView
    internal lateinit var bottomBar: LinearLayout
    internal lateinit var toolRow: LinearLayout
    private lateinit var tc: TextView
    internal lateinit var lockView: TextView
    private lateinit var standbyView: TextView
    private lateinit var pairView: TextView
    internal lateinit var camOffView: TextView
    internal var menuView: View? = null
    internal val h = Handler(Looper.getMainLooper())
    internal val ui by lazy { getSharedPreferences("afinccam_ui", Context.MODE_PRIVATE) }

    private val hudKeys = listOf("lens", "fps", "shutter", "iso", "ev", "wb", "tint", "focus", "zoom", "look", "rec")
    private val hudLabels = mapOf("lens" to "LENTE", "fps" to "FPS", "shutter" to "OBTURADOR", "iso" to "ISO", "ev" to "EV",
        "wb" to "WB", "tint" to "MATIZ", "focus" to "FOCO", "zoom" to "ZOOM", "look" to "COR", "rec" to "GRAV.")
    private val hudValues = HashMap<String, TextView>()
    private val hudCells = HashMap<String, LinearLayout>()
    internal var param: String? = null
    internal var wheelActs: List<() -> Unit> = emptyList()
    internal var wheelLive = true
    internal var wheelApplied = -1
    private var lastSent = 0L
    internal var stripSig = ""

    internal var grid = true
    internal var level = true
    internal var safe = false
    internal var peaking = false
    internal var zebra = false
    internal var falseColor = false
    internal var histo = false
    internal var audioMeter = true
    internal var guide = 0
    internal val guideNames = arrayOf("GUIA", "16:9", "9:16", "1:1", "4:5", "2.39")
    internal val guideRatios = floatArrayOf(0f, 16f / 9f, 9f / 16f, 1f, 4f / 5f, 2.39f)
    internal var standby = false

    private var attached = false
    private var surfW = 0
    private var surfH = 0
    private var lensSig = ""
    internal var roll = 0f
    internal var focusAtMs = 0L
    internal var lastZoomSent = 0L
    internal var meterDb = -90f
    internal var meterPeak = -90f
    private var meterPeakAt = 0L
    internal var recording = false
    internal var afLocked = false
    internal var toolSig = ""
    internal var magnify = false
    internal var waveOn = false
    internal var vecOn = false
    internal var tallyShow = true
    internal var volMode = 0                              // o que as teclas de volume fazem
    internal val volNames = arrayOf("VOLUME", "GRAVAR", "ZOOM", "FOCO")
    internal var rackA = -1.0                             // marcas da transicao de foco (0..1), -1 = nao marcada
    internal var rackB = -1.0
    internal var rackMs = 2000L
    internal var zebraLevel = 95
    internal val zebraLevels = intArrayOf(100, 95, 90, 80, 70)

    internal var shMode = 0                       // 0 velocidade, 1 angulo, 2 anti-flicker 60 Hz, 3 anti-flicker 50 Hz
    internal val shModeNames = arrayOf("1/x", "ÂNGULO", "60 Hz", "50 Hz")
    private val shutterDens = intArrayOf(30, 40, 50, 60, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1600, 2000, 4000, 8000)
    private val shutterAngles = doubleArrayOf(360.0, 270.0, 216.0, 180.0, 172.8, 144.0, 108.0, 90.0, 72.0, 45.0, 22.5, 11.25)
    internal val isoStops = intArrayOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 6400)
    internal val wbPresets = listOf("Tungstênio" to 3200, "Fluoresc." to 4000, "Sol" to 5600, "Nublado" to 6500, "Sombra" to 7500)

    internal fun dp(v: Float) = v * resources.displayMetrics.density
    internal fun dpi(v: Int) = (v * resources.displayMetrics.density).toInt()
    internal fun round(color: Int, r: Float = 999f, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(r); if (stroke != 0) setStroke(dpi(1), stroke)
    }
    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    internal fun svc(): CamService? = CamService.instance
    internal fun engine(): CamEngine? = svc()?.engineOrNull()
    internal var langShown = L.en
    internal fun label(t: String, size: Float, color: Int, bold: Boolean = false, mono: Boolean = false, raw: Boolean = false) = TextView(this).apply {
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
                setPadding(dpi(6), dpi(4), dpi(6), dpi(5)); minimumWidth = dpi(42)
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
            setOnClickListener { applyStandby(false) }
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
    internal fun preset(text: String, on: Boolean, color: Int = blue, raw: Boolean = false, click: () -> Unit) = label(text, 14f, Color.WHITE, bold = on, raw = raw).apply {
        gravity = Gravity.CENTER
        setPadding(dpi(14), dpi(9), dpi(14), dpi(9)); background = round(if (on) color else Color.argb(150, 44, 44, 48), 6f)
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(6) }
    }

    /** Botao liga/desliga da barra de ferramentas. */
    internal fun tool(text: String, on: Boolean, click: () -> Unit) = label(text, 11f, if (on) Color.WHITE else gray, bold = on).apply {
        gravity = Gravity.CENTER; letterSpacing = 0.08f
        // ligada = texto branco sobre um fundo discreto; desligada = so o texto cinza. O azul fica para o valor escolhido.
        setPadding(dpi(11), dpi(9), dpi(11), dpi(9)); background = if (on) round(Color.argb(52, 255, 255, 255), 5f) else null
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dpi(2) }
    }

    // ------------------------------------------------------------------ ajuste do item aberto

    internal fun selectParam(k: String?) {
        param = k
        wheel.stop()
        strip.visibility = View.GONE
        wheel.visibility = if (k == null) View.GONE else View.VISIBLE
        stripSig = ""
        if (k != null) buildStrip()
        updateHud()
    }

    internal fun zoomMax(caps: JSONObject) = caps.optDouble("zoomMax", 10.0).coerceAtLeast(1.01)
    private fun angleOf(us: Long, fps: Int) = us * fps * 360.0 / 1_000_000.0
    internal fun shutterLabel(us: Long, fps: Int) = if (shMode == 1) "%.0f°".format(angleOf(us, fps)) else "1/${(1_000_000.0 / us).roundToInt()}"

    internal fun shutterList(caps: JSONObject, fps: Int): List<Int> {
        val maxUs = caps.optLong("shutterMaxUs", 33333); val minUs = caps.optLong("shutterMinUs", 100).coerceAtLeast(60)
        val raw: List<Long> = when (shMode) {
            1 -> shutterAngles.map { (it / 360.0 * 1_000_000.0 / fps).toLong() }
            2 -> (1..4).map { it * 1_000_000L / 120 }       // multiplos de meio ciclo de 60 Hz: sem cintilacao
            3 -> (1..4).map { it * 1_000_000L / 100 }
            else -> shutterDens.map { 1_000_000L / it }
        }
        return raw.filter { it in minUs..maxUs + 50 }.map { it.coerceAtMost(maxUs).toInt() }.distinct().sortedDescending()
    }

    internal fun later(ms: Long = 250) { h.postDelayed({ if (!wheel.busy()) { stripSig = ""; buildStrip(); updateHud() } }, ms) }

    private val vib by lazy { getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator }
    /** Um "clique" curto a cada valor que passa pela roleta. */
    internal fun tick() {
        try {
            if (Build.VERSION.SDK_INT >= 29) vib?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            else wheel.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (err: Exception) { Diag.e(err) }
    }

    /** A roleta parou num valor (final) ou passou por ele (ao vivo). Lente e fps so valem ao soltar: reabrem a camera. */
    internal fun onWheel(i: Int, final: Boolean) {
        val now = System.currentTimeMillis()
        if (!final && (!wheelLive || now - lastSent < 50)) return
        if (i != wheelApplied) {
            lastSent = now; wheelApplied = i
            wheelActs.getOrNull(i)?.invoke()
            updateHud()
        }
        if (final) later(if (wheelLive) 300 else 800)
    }

    /** Qualquer toque conta como uso (adia a espera automatica) e acorda a camera que dormiu sozinha. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) svc()?.touched()
        return super.dispatchTouchEvent(ev)
    }

    /** Salva o estado atual com o proximo nome livre ("Preset 3"); o nome pode ser trocado salvando pelo painel. */
    internal fun askPresetName() {
        val sv = svc() ?: return
        val have = sv.presetNames().toSet()
        var n = 1
        while ("Preset $n" in have) n++
        sv.savePreset("Preset $n")
        Toast.makeText(this, L.t("Salvo como \"Preset $n\""), Toast.LENGTH_SHORT).show()
        later(300)
    }

    internal fun lutName(v: String) = when (v) { "none" -> "SEM LUT"; Luts.REC709 -> "REC.709"; else -> v.uppercase().take(16) }

    /** Abre o seletor de arquivos do Android para importar uma LUT .cube. */
    internal fun pickLut() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 77)
        } catch (err: Exception) { Diag.e(err); Toast.makeText(this, L.t("Nenhum seletor de arquivos disponível"), Toast.LENGTH_SHORT).show() }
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
            } catch (err: Exception) { Diag.e(err) }
            h.post { Toast.makeText(this, L.t(msg), Toast.LENGTH_LONG).show(); goImmersive(); later(500) }
        }.start()
    }

    internal fun sizeName(v: String) = when (v) { "3840x2160" -> "4K"; "1920x1080" -> "1080p"; "1280x720" -> "720p"; "same" -> "= OBS"; else -> v }

    internal fun lockChip(s: JSONObject, key: String, name: String) =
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

    internal fun applyAssists() {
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

    internal fun applyStandby(v: Boolean) {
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

    internal lateinit var rootView: FrameLayout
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
    internal fun focusLabel(v: Double, caps: JSONObject): String {
        val min = caps.optDouble("minFocus", 0.0)
        if (v <= 0.0005) return "∞"
        if (min <= 0 || !caps.optBoolean("focusCal")) return "%.2f".format(v)
        val m = 1.0 / (v * min)
        return if (m >= 1.0) "%.1f m".format(m) else "%.0f cm".format(m * 100)
    }

    private val screenRequest: (Boolean) -> Unit = { on -> if (on == standby) applyStandby(!on) }

    private val mirrorTick = object : Runnable {
        override fun run() {
            svc()?.let { sv ->
                sv.setScreenSource(mirrorSource); sv.onTouch = remoteTouch
                sv.onScreen = screenRequest
                sv.onPhotoUi = photoDone
                sv.wantStandby?.let { w -> sv.wantStandby = null; if (w != standby) applyStandby(w) }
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
                    } catch (err: Exception) { Diag.e(err) }
                    h.post { mirrorBusy = false }
                }
            } catch (err: Exception) { Diag.e(err); mirrorBusy = false }
        }
        if (standby || !attached || !surface.holder.surface.isValid) { bmp.eraseColor(Color.BLACK); finish() }
        else try {
            PixelCopy.request(surface, bmp, { r -> if (r != PixelCopy.SUCCESS) bmp.eraseColor(Color.BLACK); finish() }, h)
        } catch (err: Exception) { Diag.e(err); bmp.eraseColor(Color.BLACK); finish() }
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
    } catch (err: Exception) { Diag.e(err); "" }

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

    // ------------------------------------------------------------------ desenho das ferramentas e toques na imagem

}
