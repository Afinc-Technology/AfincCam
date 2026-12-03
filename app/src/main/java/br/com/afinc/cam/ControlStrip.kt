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

// A faixa de ajuste do item aberto: a roleta de valores e os botoes de cada leitura do topo.
/** Monta a roleta do item aberto e, abaixo dela, os atalhos (travas, presets com nome). */
internal fun MainActivity.buildStrip() {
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
