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

// Perguntas e menus desenhados na propria tela (funcionam tambem pelo espelho do painel).
/** Pergunta de sim/nao desenhada na propria tela (nao e um dialogo do sistema), para tambem funcionar pelo espelho. */
internal fun MainActivity.confirm(msg: String, yes: () -> Unit) {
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

/**
 * Menu de segurar na tela: liga/desliga a camera, trava o foco no ponto e apaga a tela.
 * Desenhado no proprio app (como as confirmacoes), para tambem funcionar pelo espelho.
 */
internal fun MainActivity.holdMenu(lockFocus: (() -> Unit)?) {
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
    if (standby) item("LIGAR TELA", false) { applyStandby(false) } else item("DESLIGAR TELA", false) { applyStandby(true) }
    // quanto tempo sem ninguem vendo, gravando ou mexendo ate a camera se desligar sozinha
    val steps = listOf(0, 2, 5, 10, 30)
    val cur = sv.autoOff
    item("ESPERA AUTOMÁTICA: " + (if (cur == 0) "NUNCA" else "$cur MIN"), false) {
        sv.setAutoOff(steps[(steps.indexOf(cur).coerceAtLeast(0) + 1) % steps.size])
        h.postDelayed({ holdMenu(lockFocus) }, 150)
    }
    item("COPIAR DIAGNÓSTICO", false) {
        val cb = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cb.setPrimaryClip(android.content.ClipData.newPlainText("Afinc Cam", sv.diagText()))
        Toast.makeText(this, L.t("Diagnóstico copiado"), Toast.LENGTH_SHORT).show()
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
