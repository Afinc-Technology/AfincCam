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

// A roleta de valores na borda da tela.
/**
 * Roleta de valores, em pe na borda direita: arrasta (ou da um impulso) e o valor do centro e o escolhido.
 * Vibra a cada valor que passa; tocar num valor acima ou abaixo leva ate ele.
 */
class Wheel(private val a: MainActivity) : View(a) {
    private var items: List<String> = emptyList()
    private var index = 0
    private var pos = 0f                         // posicao continua, em px (indice * gap)
    private val gap = a.dp(46f)
    private var touching = false
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scroller = OverScroller(a)
    private val bold = Typeface.create("sans-serif-medium", Typeface.BOLD)
    private val normal = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun busy() = touching || !scroller.isFinished
    fun stop() { scroller.forceFinished(true); touching = false }

    fun set(list: List<String>, i: Int) {
        items = list
        p.textSize = a.dp(19f); p.typeface = bold
        val w = maxOf(a.dp(84f), (list.maxOfOrNull { p.measureText(it) } ?: 0f) + a.dp(40f)).toInt()
        if (layoutParams.width != w) { layoutParams.width = w; requestLayout() }
        index = i.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        pos = index * gap
        invalidate()
    }

    private fun maxPos() = (items.size - 1).coerceAtLeast(0) * gap

    private fun moveTo(np: Float) {
        pos = np.coerceIn(0f, maxPos())
        val i = (pos / gap).roundToInt()
        if (i != index) { index = i; a.tick(); a.onWheel(i, false) }
        invalidate()
    }

    /** Encaixa no valor mais proximo e avisa que parou. */
    private fun settle() {
        val target = index * gap
        if (abs(pos - target) > 1f) { scroller.startScroll(0, pos.toInt(), 0, (target - pos).toInt(), 140); postInvalidateOnAnimation() }
        else { pos = target; invalidate(); a.onWheel(index, true) }
    }

    private val det = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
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
        val edge = width - a.dp(6f)                 // os tracos da regua ficam na borda direita
        val tx = (width - a.dp(16f)) / 2f
        p.style = Paint.Style.FILL; p.color = Color.argb(170, 11, 11, 12)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        // janela do valor escolhido
        p.color = Color.argb(70, 45, 107, 235)
        c.drawRoundRect(a.dp(5f), cy - gap / 2 + a.dp(3f), width - a.dp(18f), cy + gap / 2 - a.dp(3f), a.dp(5f), a.dp(5f), p)
        val first = ((pos - cy) / gap).toInt().coerceAtLeast(0)
        val last = (((pos + cy) / gap).toInt() + 1).coerceAtMost(items.size - 1)
        p.textAlign = Paint.Align.CENTER
        for (i in first..last) {
            val y = cy + i * gap - pos
            val fade = (1f - abs(y - cy) / cy).coerceIn(0.12f, 1f)
            val sel = i == index
            p.typeface = if (sel) bold else normal
            p.textSize = a.dp(if (sel) 19f else 15f)
            p.color = if (sel) Color.WHITE else Color.argb((fade * 230).toInt(), 200, 200, 206)
            c.drawText(items[i], tx, y - (p.descent() + p.ascent()) / 2f, p)
            p.color = Color.argb((fade * 200).toInt(), 154, 154, 161)
            c.drawRect(edge - a.dp(7f), y - a.dp(0.75f), edge, y + a.dp(0.75f), p)
        }
        p.color = a.blueL
        c.drawRect(edge - a.dp(12f), cy - a.dp(1.25f), edge, cy + a.dp(1.25f), p)
    }
}
