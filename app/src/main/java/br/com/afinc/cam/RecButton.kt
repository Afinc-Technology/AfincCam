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

// O botao de gravar.
/** Botao de gravar: anel branco com circulo vermelho; gravando, vira um quadrado vermelho. */
class RecButton(private val a: MainActivity) : View(a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { setOnClickListener { a.svc()?.toggleRecording(); postDelayed({ invalidate() }, 300) } }
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = minOf(cx, cy)
        p.style = Paint.Style.FILL; p.color = Color.argb(120, 11, 11, 12); c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = a.dp(3f); p.color = Color.WHITE; c.drawCircle(cx, cy, r - a.dp(2.5f), p)
        p.style = Paint.Style.FILL; p.color = a.red
        if (a.recording) { val q = r * 0.36f; c.drawRoundRect(cx - q, cy - q, cx + q, cy + q, a.dp(5f), a.dp(5f), p) }
        else c.drawCircle(cx, cy, r - a.dp(9f), p)
    }
}
