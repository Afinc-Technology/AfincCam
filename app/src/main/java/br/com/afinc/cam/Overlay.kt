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

// O que e desenhado por cima da imagem: guias, foco, escopos, medidores e avisos; e os toques na imagem.
class Overlay(private val a: MainActivity) : View(a) {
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

    private val taps = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!img.contains(e.x, e.y)) return false
            focusX = (e.x - img.left) / img.width(); focusY = (e.y - img.top) / img.height()
            a.engine()?.focusAt(focusX, focusY)
            a.focusAtMs = System.currentTimeMillis()
            invalidate()
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            val inside = img.contains(e.x, e.y) && img.width() > 0
            val fx = if (inside) (e.x - img.left) / img.width() else 0.5f
            val fy = if (inside) (e.y - img.top) / img.height() else 0.5f
            a.holdMenu(if (!inside) null else ({
                focusX = fx; focusY = fy
                a.svc()?.let { it.uiSet("afManual", false); it.uiSet("afLock", true) }
                a.afLocked = true
                a.engine()?.focusAt(focusX, focusY)
                a.focusAtMs = System.currentTimeMillis()
                a.later(); invalidate()
            }))
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            a.svc()?.uiSet("afLock", false); a.afLocked = false
            a.engine()?.resetFocus(); a.focusAtMs = 0; a.later(); invalidate(); return true
        }
    })
    private val pinch = ScaleGestureDetector(a, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var z = 1.0
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { z = a.svc()?.zoom() ?: 1.0; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            z = (z * d.scaleFactor).coerceIn(1.0, 10.0)
            val now = System.currentTimeMillis()
            if (now - a.lastZoomSent > 60) { a.lastZoomSent = now; a.svc()?.uiSet("zoom", Math.round(z * 20) / 20.0) }
            return true
        }
    })

    override fun onTouchEvent(e: MotionEvent): Boolean { pinch.onTouchEvent(e); taps.onTouchEvent(e); return true }

    private fun frame(c: Canvas, r: RectF, color: Int, w: Float) {
        p.style = Paint.Style.STROKE; p.strokeWidth = w; p.color = color; c.drawRect(r, p)
    }

    override fun onDraw(c: Canvas) {
        val e = a.engine() ?: return
        val ow = e.outW.toFloat(); val oh = e.outH.toFloat()
        if (ow <= 0f || width == 0) return
        val sc = minOf(width / ow, height / oh)
        img.set((width - ow * sc) / 2f, (height - oh * sc) / 2f, (width + ow * sc) / 2f, (height + oh * sc) / 2f)
        val line = a.dp(1f)

        var area = img
        if (a.guide != 0) {
            val r = a.guideRatios[a.guide]
            var gw = img.width(); var gh = gw / r
            if (gh > img.height()) { gh = img.height(); gw = gh * r }
            val g = RectF(img.centerX() - gw / 2, img.centerY() - gh / 2, img.centerX() + gw / 2, img.centerY() + gh / 2)
            p.style = Paint.Style.FILL; p.color = Color.argb(140, 0, 0, 0)
            c.drawRect(img.left, img.top, img.right, g.top, p); c.drawRect(img.left, g.bottom, img.right, img.bottom, p)
            c.drawRect(img.left, g.top, g.left, g.bottom, p); c.drawRect(g.right, g.top, img.right, g.bottom, p)
            frame(c, g, Color.argb(230, 91, 141, 240), line * 1.5f)
            area = g
        }
        if (a.safe) {
            for ((k, a) in listOf(0.90f to 170, 0.80f to 110)) {
                val w = area.width() * k; val hh = area.height() * k
                frame(c, RectF(area.centerX() - w / 2, area.centerY() - hh / 2, area.centerX() + w / 2, area.centerY() + hh / 2), Color.argb(a, 255, 255, 255), line)
            }
        }
        if (a.grid) {
            p.style = Paint.Style.STROKE; p.strokeWidth = line; p.color = Color.argb(110, 255, 255, 255)
            for (i in 1..2) {
                val x = area.left + area.width() * i / 3f; c.drawLine(x, area.top, x, area.bottom, p)
                val y = area.top + area.height() * i / 3f; c.drawLine(area.left, y, area.right, y, p)
            }
            val k = a.dp(9f)
            p.color = Color.argb(190, 255, 255, 255)
            c.drawLine(img.centerX() - k, img.centerY(), img.centerX() + k, img.centerY(), p)
            c.drawLine(img.centerX(), img.centerY() - k, img.centerX(), img.centerY() + k, p)
        }
        if (a.level) {
            val ok = abs(a.roll) < 1.0f
            val len = minOf(img.width(), img.height()) * 0.22f
            p.style = Paint.Style.STROKE; p.strokeWidth = a.dp(2f); p.color = if (ok) a.green else Color.argb(230, 255, 255, 255)
            c.save(); c.rotate(-a.roll, img.centerX(), img.centerY())
            c.drawLine(img.centerX() - len, img.centerY(), img.centerX() - a.dp(14f), img.centerY(), p)
            c.drawLine(img.centerX() + a.dp(14f), img.centerY(), img.centerX() + len, img.centerY(), p)
            c.restore()
            p.style = Paint.Style.FILL; p.textSize = a.dp(12f); p.typeface = Typeface.MONOSPACE; p.textAlign = Paint.Align.CENTER
            c.drawText("%+.1f°".format(a.roll), img.centerX(), img.centerY() + a.dp(30f), p)
        }
        if (e.afPoint != null) {
            val fresh = System.currentTimeMillis() - a.focusAtMs < 1200
            val fx = img.left + focusX * img.width(); val fy = img.top + focusY * img.height()
            val hs = a.dp(if (fresh) 34f else 26f)
            frame(c, RectF(fx - hs, fy - hs, fx + hs, fy + hs), if (a.afLocked) a.amber else if (fresh) a.blueL else Color.argb(200, 255, 255, 255), a.dp(if (fresh || a.afLocked) 2f else 1.3f))
            if (a.afLocked) {
                p.style = Paint.Style.FILL; p.color = a.amber; p.textSize = a.dp(10f); p.typeface = Typeface.MONOSPACE; p.textAlign = Paint.Align.CENTER
                c.drawText("AF-L", fx, fy - hs - a.dp(5f), p)
            }
            if (fresh) postInvalidateDelayed(120)
        }

        // canto inferior esquerdo, acima da barra de ferramentas: medidor de audio e, sobre ele, o histograma
        val x0 = a.dp(128f); val w = a.dp(150f)
        var bottom = a.bottomBar.top - a.dp(12f)
        if (a.audioMeter) {
            val mh = a.dp(7f); val y = bottom - mh
            p.style = Paint.Style.FILL; p.color = Color.argb(150, 11, 11, 12)
            c.drawRoundRect(x0 - a.dp(6f), y - a.dp(16f), x0 + w + a.dp(6f), y + mh + a.dp(6f), a.dp(8f), a.dp(8f), p)
            p.color = a.gray; p.textSize = a.dp(9f); p.typeface = Typeface.MONOSPACE; p.textAlign = Paint.Align.LEFT
            c.drawText("MIC  %.0f dB".format(a.meterPeak.coerceAtLeast(-60f)), x0, y - a.dp(4f), p)
            fun xOf(db: Float) = x0 + w * ((db + 60f) / 60f).coerceIn(0f, 1f)
            p.color = a.ink3; c.drawRect(x0, y, x0 + w, y + mh, p)
            val lvl = xOf(a.meterDb)
            p.color = a.green; c.drawRect(x0, y, minOf(lvl, xOf(-18f)), y + mh, p)
            if (a.meterDb > -18f) { p.color = a.amber; c.drawRect(xOf(-18f), y, minOf(lvl, xOf(-6f)), y + mh, p) }
            if (a.meterDb > -6f) { p.color = a.red; c.drawRect(xOf(-6f), y, lvl, y + mh, p) }
            p.color = Color.WHITE; val px = xOf(a.meterPeak); c.drawRect(px - a.dp(1f), y, px + a.dp(1f), y + mh, p)
            bottom = y - a.dp(24f)
        }
        val hg = hist
        if (hg != null) {
            val hh = a.dp(60f); val y0 = bottom - hh
            p.style = Paint.Style.FILL; p.color = Color.argb(150, 11, 11, 12)
            c.drawRoundRect(x0 - a.dp(6f), y0 - a.dp(6f), x0 + w + a.dp(6f), y0 + hh + a.dp(6f), a.dp(8f), a.dp(8f), p)
            val max = (hg.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
            val bw = w / hg.size
            for (i in hg.indices) {
                p.color = when { i >= 60 -> a.red; i <= 2 -> a.blueL; else -> Color.argb(230, 255, 255, 255) }
                val bh = hh * Math.sqrt((hg[i] / max).toDouble()).toFloat()
                c.drawRect(x0 + i * bw, y0 + hh - bh, x0 + (i + 1) * bw, y0 + hh, p)
            }
        }
        // rosto acompanhado pelo foco
        val fp = e.facePoint
        if (fp != null && e.afPoint == null) {
            val fx = img.left + fp[0] * img.width(); val fy = img.top + fp[1] * img.height(); val hs = fp[2] * maxOf(img.width(), img.height())
            frame(c, RectF(fx - hs, fy - hs, fx + hs, fy + hs), Color.argb(220, 60, 220, 120), a.dp(1.5f))
        }
        // branco pelo cartao: onde por o cartao
        if (a.svc()?.wbCardActive() == true) {
            val hs = minOf(img.width(), img.height()) * 0.1f
            frame(c, RectF(img.centerX() - hs, img.centerY() - hs, img.centerX() + hs, img.centerY() + hs), a.amber, a.dp(2f))
            p.style = Paint.Style.FILL; p.color = a.amber; p.textSize = a.dp(12f); p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
            c.drawText(L.t("cartão cinza ou branco aqui"), img.centerX(), img.centerY() + hs + a.dp(18f), p)
            postInvalidateDelayed(200)
        }
        // waveform e vectorscope, no canto inferior direito (a esquerda da roleta, se ela estiver aberta)
        var sx1 = (if (a.wheel.visibility == View.VISIBLE) a.wheel.left.toFloat() else width.toFloat()) - a.dp(18f)
        val sBottom = a.bottomBar.top - a.dp(12f)
        val vv = vec
        if (vv != null) {
            val sz = a.dp(104f); val r = RectF(sx1 - sz, sBottom - sz, sx1, sBottom)
            var mx = 1; for (q in vv) if (q > mx) mx = q
            for (i in 0 until 64 * 64) { val q = vv[i]; val row = 63 - i / 64
                vecPx[row * 64 + i % 64] = if (q == 0) 0 else Color.argb((60 + 195 * Math.sqrt(q.toDouble() / mx)).toInt().coerceAtMost(255), 190, 255, 205) }
            vecBmp.setPixels(vecPx, 0, 64, 0, 0, 64, 64)
            p.style = Paint.Style.FILL; p.color = Color.argb(170, 11, 11, 12); c.drawRoundRect(r.left - a.dp(5f), r.top - a.dp(5f), r.right + a.dp(5f), r.bottom + a.dp(5f), a.dp(5f), a.dp(5f), p)
            c.drawBitmap(vecBmp, null, r, soft)
            p.style = Paint.Style.STROKE; p.strokeWidth = a.dp(1f); p.color = Color.argb(110, 255, 255, 255)
            c.drawCircle(r.centerX(), r.centerY(), sz * 0.46f, p)
            c.drawLine(r.centerX() - a.dp(4f), r.centerY(), r.centerX() + a.dp(4f), r.centerY(), p); c.drawLine(r.centerX(), r.centerY() - a.dp(4f), r.centerX(), r.centerY() + a.dp(4f), p)
            // linha do tom de pele
            p.color = Color.argb(200, 240, 190, 60)
            c.drawLine(r.centerX(), r.centerY(), r.centerX() - 0.545f * sz * 0.46f, r.centerY() - 0.839f * sz * 0.46f, p)
            sx1 = r.left - a.dp(16f)
        }
        val ww = wave
        if (ww != null) {
            val wd = a.dp(200f); val ht = a.dp(104f); val r = RectF(sx1 - wd, sBottom - ht, sx1, sBottom)
            var mx = 1; for (q in ww) if (q > mx) mx = q
            for (col in 0 until 96) for (lv in 0 until 64) { val q = ww[col * 64 + lv]
                wavePx[(63 - lv) * 96 + col] = if (q == 0) 0 else Color.argb((50 + 205 * Math.sqrt(q.toDouble() / mx)).toInt().coerceAtMost(255), 190, 255, 205) }
            waveBmp.setPixels(wavePx, 0, 96, 0, 0, 96, 64)
            p.style = Paint.Style.FILL; p.color = Color.argb(170, 11, 11, 12); c.drawRoundRect(r.left - a.dp(5f), r.top - a.dp(5f), r.right + a.dp(5f), r.bottom + a.dp(5f), a.dp(5f), a.dp(5f), p)
            c.drawBitmap(waveBmp, null, r, soft)
            // linhas de referencia: 100%, 50% e 0%
            p.style = Paint.Style.STROKE; p.strokeWidth = a.dp(1f); p.color = Color.argb(70, 255, 255, 255)
            for (k in 0..2) { val yy = r.top + ht * k / 2f; c.drawLine(r.left, yy, r.right, yy, p) }
        }
        // tally: esta camera esta no ar no OBS
        if (a.tallyShow && a.svc()?.tally() == true) {
            p.style = Paint.Style.STROKE; p.strokeWidth = a.dp(6f); p.color = a.red; c.drawRect(a.dp(3f), a.dp(3f), width - a.dp(3f), height - a.dp(3f), p)
            p.style = Paint.Style.FILL; p.textSize = a.dp(12f); p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
            val tw = a.dp(64f); val ty = (if (a.strip.visibility == View.VISIBLE) a.strip.bottom.toFloat() else img.top) + a.dp(64f)
            c.drawRoundRect(width / 2f - tw / 2, ty - a.dp(16f), width / 2f + tw / 2, ty + a.dp(6f), a.dp(4f), a.dp(4f), p)
            p.color = Color.WHITE; c.drawText(L.t("NO AR"), width / 2f, ty, p)
        }
        // gravando: moldura vermelha em volta da tela inteira
        if (a.recording) { p.style = Paint.Style.STROKE; p.strokeWidth = a.dp(4f); p.color = a.red; c.drawRect(a.dp(2f), a.dp(2f), width - a.dp(2f), height - a.dp(2f), p) }
    }
}
