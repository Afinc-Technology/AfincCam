package br.com.afinc.cam

import org.json.JSONObject

/** Estado controlavel pelo dock. set() devolve o que precisa acontecer para a mudanca valer. */
class Settings {
    companion object {
        const val NONE = 0     // so guardar
        const val REQ = 1      // reenviar o request da camera
        const val REOPEN = 2   // reabrir camera/encoder
        const val BITRATE = 3  // ajustar bitrate em voo
        const val FX = 5       // parametros do shader (cor, espelho)
        const val MIC = 6      // quem usa o microfone mudou
        const val LUT = 7      // carregar outra LUT
    }

    var lens = "main"           // id da camera, ou o tipo (main|ultra|tele|macro|front) para valer em qualquer aparelho
    var width = 1280
    var height = 720
    var fps = 30
    var bitrate = 6000          // kbps
    var zoom = 1.0
    var rotation = 0            // ajuste manual somado a rotacao automatica
    var autoRotate = true       // acompanha a orientacao fisica do telefone
    var mirror = false

    var aeManual = false
    var ev = 0
    var iso = 200
    var shutterUs = 10000
    var aeLock = false

    var awb = "auto"            // auto | incandescent | fluorescent | daylight | cloudy | manual
    var wbKelvin = 5600         // temperatura de cor no manual
    var wbTemp = 0.0            // ajuste relativo, usado so em aparelhos sem calibracao de cor
    var wbTint = 0.0
    var awbLock = false

    var afManual = false
    var afLock = false          // segura o foco onde esta (o toque na imagem refoca e segura de novo)
    var focus = 0.0             // 0 = infinito .. 1 = mais proximo

    var torch = false
    var fastIsp = true          // desliga pos-processamento da camera

    var blur = false
    var blurAmount = 0.6
    var brightness = 0.0
    var contrast = 0.0
    var saturation = 0.0
    var sharpen = 0.0

    var recAudio = true         // grava o microfone do telefone junto
    var recSize = "same"        // resolucao da gravacao: "same" (a da transmissao) ou LARGURAxALTURA
    var recBitrate = 0          // kbps da gravacao; 0 = automatico
    var recCodec = "h264"       // h264 | h265 (so na gravacao; a transmissao e sempre H.264)
    var profile = "normal"      // normal | flat (curva logaritmica, para corrigir a cor depois)
    var lut = "none"            // none | rec709 | nome de uma LUT importada
    var lutOut = false          // false = LUT so no monitor; true = tambem na transmissao e na gravacao
    var stab = false            // estabilizacao eletronica (corta um pouco a imagem e soma atraso)
    var nr = "off"              // reducao de ruido da camera: off | fast | hq (hq pode somar atraso)
    var edge = "off"            // nitidez da camera: off | fast | hq
    var faceAf = false          // foco e exposicao acompanham o rosto
    var preRoll = 0             // segundos guardados antes de apertar gravar (so quando a gravacao e o video do OBS)
    var lapse = 0.0             // timelapse: um quadro a cada tantos segundos (0 = desligado)
    var micGain = 0             // ganho do microfone em dB (-12 a +24)
    var micSource = "auto"      // "auto" ou o id de uma entrada de audio (microfone USB, fone com fio...)
    var scene = 0               // claquete: cena (0 = desligada) e tomada entram no nome do arquivo gravado
    var take = 1
    var micLive = false         // manda o microfone do telefone para o OBS

    fun toJson(): JSONObject = JSONObject().apply {
        put("lens", lens); put("size", "${width}x$height"); put("fps", fps); put("bitrate", bitrate)
        put("zoom", zoom); put("rotation", rotation); put("autoRotate", autoRotate); put("mirror", mirror)
        put("aeManual", aeManual); put("ev", ev); put("iso", iso); put("shutterUs", shutterUs); put("aeLock", aeLock)
        put("awb", awb); put("wbKelvin", wbKelvin); put("wbTemp", wbTemp); put("wbTint", wbTint); put("awbLock", awbLock)
        put("afManual", afManual); put("afLock", afLock); put("focus", focus); put("torch", torch); put("fastIsp", fastIsp)
        put("blur", blur); put("blurAmount", blurAmount)
        put("brightness", brightness); put("contrast", contrast); put("saturation", saturation); put("sharpen", sharpen)
        put("recAudio", recAudio); put("recSize", recSize); put("recBitrate", recBitrate)
        put("stab", stab); put("micLive", micLive)
        put("micGain", micGain); put("micSource", micSource); put("scene", scene); put("take", take)
        put("nr", nr); put("edge", edge); put("faceAf", faceAf); put("preRoll", preRoll); put("lapse", lapse)
        put("recCodec", recCodec); put("profile", profile); put("lut", lut); put("lutOut", lutOut)
    }

    fun load(j: JSONObject) { for (k in j.keys()) set(k, j.opt(k)) }

    fun set(k: String, v: Any?): Int {
        fun d() = (v as? Number)?.toDouble() ?: v.toString().toDoubleOrNull() ?: 0.0
        fun b() = v == true || v.toString() == "true"
        return when (k) {
            "lens" -> { val n = v.toString(); if (n.isNotBlank() && n != lens) { lens = n; REOPEN } else NONE }
            "size" -> {
                val p = v.toString().split("x")
                val w = p.getOrNull(0)?.toIntOrNull(); val h = p.getOrNull(1)?.toIntOrNull()
                if (w != null && h != null) { width = w; height = h; REOPEN } else NONE
            }
            "fps" -> { fps = d().toInt().coerceIn(15, 60); REOPEN }
            "bitrate" -> { bitrate = d().toInt().coerceIn(500, 50000); BITRATE }
            "zoom" -> { zoom = d().coerceIn(1.0, 10.0); REQ }
            "rotation" -> { rotation = ((d().toInt() % 360) + 360) % 360; REOPEN }
            "autoRotate" -> { autoRotate = b(); REOPEN }
            "mirror" -> { mirror = b(); FX }
            "aeManual" -> { aeManual = b(); REQ }
            "ev" -> { ev = d().toInt(); REQ }
            "iso" -> { iso = d().toInt(); REQ }
            "shutterUs" -> { shutterUs = d().toInt(); REQ }
            "aeLock" -> { aeLock = b(); REQ }
            "awb" -> { awb = v.toString(); REQ }
            "wbKelvin" -> { wbKelvin = d().toInt().coerceIn(2000, 12000); REQ }
            "wbTemp" -> { wbTemp = d().coerceIn(-1.0, 1.0); REQ }
            "wbTint" -> { wbTint = d().coerceIn(-1.0, 1.0); REQ }
            "awbLock" -> { awbLock = b(); REQ }
            "afManual" -> { afManual = b(); REQ }
            "afLock" -> { afLock = b(); REQ }
            "focus" -> { focus = d().coerceIn(0.0, 1.0); REQ }
            "torch" -> { torch = b(); REQ }
            "fastIsp" -> { fastIsp = b(); REQ }
            "blur" -> { blur = b(); REOPEN }
            "blurAmount" -> { blurAmount = d().coerceIn(0.0, 1.0); FX }
            "brightness" -> { brightness = d().coerceIn(-1.0, 1.0); FX }
            "contrast" -> { contrast = d().coerceIn(-1.0, 1.0); FX }
            "saturation" -> { saturation = d().coerceIn(-1.0, 1.0); FX }
            "sharpen" -> { sharpen = d().coerceIn(0.0, 1.0); FX }
            "recAudio" -> { recAudio = b(); NONE }
            "recSize" -> {
                val n = v.toString()
                val p = n.split("x")
                val ok = n == "same" || (p.size == 2 && p[0].toIntOrNull() != null && p[1].toIntOrNull() != null)
                if (ok && n != recSize) { recSize = n; REOPEN } else NONE
            }
            "recBitrate" -> { val n = d().toInt().coerceIn(0, 150000); if (n != recBitrate) { recBitrate = n; REOPEN } else NONE }
            "stab" -> { stab = b(); REQ }
            "recCodec" -> { val n = if (v.toString() == "h265") "h265" else "h264"; if (n != recCodec) { recCodec = n; REOPEN } else NONE }
            "profile" -> { profile = if (v.toString() == "flat") "flat" else "normal"; REQ }
            "lut" -> { lut = v.toString().ifBlank { "none" }; LUT }
            "lutOut" -> { lutOut = b(); FX }
            "micLive" -> { micLive = b(); MIC }
            "nr" -> { nr = v.toString().takeIf { it in setOf("off", "fast", "hq") } ?: "off"; fastIsp = nr == "off" && edge == "off"; REQ }
            "edge" -> { edge = v.toString().takeIf { it in setOf("off", "fast", "hq") } ?: "off"; fastIsp = nr == "off" && edge == "off"; REQ }
            "faceAf" -> { faceAf = b(); REQ }
            "preRoll" -> { preRoll = d().toInt().coerceIn(0, 15); NONE }
            "lapse" -> { val n = d().coerceIn(0.0, 60.0); if (n != lapse) { lapse = n; REOPEN } else NONE }
            "micGain" -> { micGain = d().toInt().coerceIn(-12, 24); MIC }
            "micSource" -> { micSource = v.toString().ifBlank { "auto" }; MIC }
            "scene" -> { val n = d().toInt().coerceIn(0, 999); if (n != scene) { scene = n; take = 1 }; NONE }
            "take" -> { take = d().toInt().coerceIn(1, 999); NONE }
            else -> NONE
        }
    }
}
