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

// O rodape de ferramentas da tela.
internal fun MainActivity.buildTools() {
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
    toolRow.addView(tool("TELA", false) { applyStandby(true) })
    overlay.invalidate()
}
