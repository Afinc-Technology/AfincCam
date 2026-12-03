package br.com.afinc.cam

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Perfil plano e LUTs 3D.
 *
 * O perfil plano e uma curva logaritmica: preto em 9%, cinza medio (18%) em ~43% e branco em 92%.
 * Guarda mais informacao nas sombras e nas altas luzes para corrigir a cor depois.
 *
 * Uma LUT fica guardada como [N][N*N*N*3 bytes RGB], com o vermelho variando mais rapido (ordem do .cube).
 */
object Luts {
    const val REC709 = "rec709"         // embutida: desfaz o perfil plano para ver a imagem "normal"
    const val BLACK = 0.09f
    const val RANGE = 0.83f
    const val K = 8f
    private val LNK = ln(1f + K)

    /** linear (0..1) -> plano */
    fun flat(x: Float): Float = BLACK + RANGE * ln(1f + K * x.coerceIn(0f, 1f)) / LNK
    /** plano -> linear */
    fun unflat(y: Float): Float = ((exp((y - BLACK) / RANGE * LNK) - 1f) / K).coerceIn(0f, 1f)
    private fun srgb(l: Float): Float = if (l <= 0.0031308f) 12.92f * l else 1.055f * l.pow(1f / 2.4f) - 0.055f

    private fun dir(ctx: Context) = File(ctx.filesDir, "luts").apply { mkdirs() }
    private fun clean(name: String) = name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().take(28).ifEmpty { "LUT" }

    fun names(ctx: Context): List<String> =
        dir(ctx).listFiles()?.filter { it.name.endsWith(".lut") }?.map { it.name.removeSuffix(".lut") }?.sorted() ?: emptyList()

    /** Grava a LUT ja no formato interno. Devolve o nome com que ficou, ou null se os dados nao servem. */
    fun save(ctx: Context, name: String, data: ByteArray): String? {
        val n = data.firstOrNull()?.toInt() ?: return null
        if (n < 2 || n > 65 || data.size != 1 + n * n * n * 3) return null
        val nm = clean(name)
        File(dir(ctx), "$nm.lut").writeBytes(data)
        return nm
    }

    fun delete(ctx: Context, name: String) { File(dir(ctx), "${clean(name)}.lut").delete() }

    fun load(ctx: Context, name: String): ByteArray? = when (name) {
        "", "none" -> null
        REC709 -> builtinRec709()
        else -> try { File(dir(ctx), "${clean(name)}.lut").takeIf { it.isFile }?.readBytes() } catch (err: Exception) { Diag.e(err); null }
    }

    /** Le um arquivo .cube (LUT 3D de ate 65 pontos). */
    fun parseCube(text: String): ByteArray? {
        var n = 0
        val vals = ArrayList<Float>(40000)
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (l.isEmpty() || l[0] == '#') continue
            if (l.startsWith("LUT_3D_SIZE")) { n = l.split(Regex("\\s+")).getOrNull(1)?.toIntOrNull() ?: 0; continue }
            val c = l[0]
            if (!(c.isDigit() || c == '-' || c == '.' || c == '+')) continue
            val p = l.split(Regex("\\s+"))
            if (p.size < 3) continue
            val r = p[0].toFloatOrNull() ?: continue; val g = p[1].toFloatOrNull() ?: continue; val b = p[2].toFloatOrNull() ?: continue
            vals.add(r); vals.add(g); vals.add(b)
        }
        if (n < 2 || n > 65 || vals.size != n * n * n * 3) return null
        val out = ByteArray(1 + vals.size)
        out[0] = n.toByte()
        for (i in vals.indices) out[1 + i] = (vals[i].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
        return out
    }

    private fun builtinRec709(): ByteArray {
        val n = 33
        val curve = ByteArray(n) { (srgb(unflat(it / (n - 1f))).coerceIn(0f, 1f) * 255f).roundToInt().toByte() }
        val out = ByteArray(1 + n * n * n * 3)
        out[0] = n.toByte()
        var i = 1
        for (b in 0 until n) for (g in 0 until n) for (r in 0 until n) { out[i++] = curve[r]; out[i++] = curve[g]; out[i++] = curve[b] }
        return out
    }

    /** Textura 2D com as N fatias de azul lado a lado (largura N*N, altura N), RGBA. */
    fun atlas(data: ByteArray): Pair<Int, ByteBuffer> {
        val n = data[0].toInt()
        val buf = ByteBuffer.allocateDirect(n * n * n * 4)
        for (g in 0 until n) for (x in 0 until n * n) {
            val b = x / n; val r = x % n
            val i = 1 + (r + g * n + b * n * n) * 3
            buf.put(data[i]); buf.put(data[i + 1]); buf.put(data[i + 2]); buf.put(255.toByte())
        }
        buf.position(0)
        return Pair(n, buf)
    }
}
