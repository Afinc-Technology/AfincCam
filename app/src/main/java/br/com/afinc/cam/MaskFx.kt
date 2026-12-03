package br.com.afinc.cam

import java.nio.ByteBuffer
import java.nio.FloatBuffer

/**
 * Prepara a mascara da pessoa para o desfoque de fundo. A mascara crua do segmentador tem borda dura e treme de um
 * quadro para o outro; usada direto, o resultado parece um recorte colado. Daqui saem dois canais:
 *  - borda suave: a mascara levemente borrada, para a passagem da pessoa para o fundo nao ter degrau;
 *  - distancia: a mascara muito borrada, que vale ~0,5 na borda da pessoa e cai a zero longe dela. O desfoque usa
 *    isso como profundidade aproximada: pouco borrao junto da pessoa, mais borrao longe.
 * Logica pura, sem Android, para poder ser testada no computador.
 */
internal object MaskFx {
    class Out(val w: Int, val h: Int, val cur: FloatArray, val bytes: ByteBuffer)

    fun build(src: FloatBuffer, w: Int, h: Int, prev: FloatArray?): Out {
        val sw = w / 2; val sh = h / 2; val n = sw * sh
        val cur = FloatArray(n)
        val rows = FloatArray(w * 2)
        for (y in 0 until sh) {                              // metade do tamanho: media de 2x2
            src.position(y * 2 * w); src.get(rows, 0, w * 2)
            val o = y * sw
            for (x in 0 until sw) { val i = x * 2; cur[o + x] = (rows[i] + rows[i + 1] + rows[w + i] + rows[w + i + 1]) * 0.25f }
        }
        // no tempo: mistura com a anterior, o bastante para parar de tremer sem deixar rastro quando a pessoa se mexe
        if (prev != null && prev.size == n) for (i in 0 until n) cur[i] = prev[i] + (cur[i] - prev[i]) * 0.6f
        val big = maxOf(sw, sh)
        val soft = blur(cur, sw, sh, maxOf(1, big / 160))
        val wide = blur(cur, sw, sh, maxOf(2, big / 20))
        val out = ByteBuffer.allocateDirect(n * 2)
        for (i in 0 until n) {
            out.put(i * 2, (soft[i] * 255f).toInt().coerceIn(0, 255).toByte())
            out.put(i * 2 + 1, (wide[i] * 255f).toInt().coerceIn(0, 255).toByte())
        }
        return Out(sw, sh, cur, out)
    }

    /** Borrao por media movel, duas vezes em cada direcao (fica proximo de um borrao gaussiano); as bordas repetem. */
    fun blur(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        var x = a
        repeat(2) { x = pass(pass(x, w, h, r, true), w, h, r, false) }
        return x
    }

    private fun pass(a: FloatArray, w: Int, h: Int, r: Int, horizontal: Boolean): FloatArray {
        val out = FloatArray(a.size)
        val len = if (horizontal) w else h; val lines = if (horizontal) h else w
        val step = if (horizontal) 1 else w
        val inv = 1f / (2 * r + 1)
        for (l in 0 until lines) {
            val base = if (horizontal) l * w else l
            var sum = 0f
            for (k in -r..r) sum += a[base + k.coerceIn(0, len - 1) * step]
            for (i in 0 until len) {
                out[base + i * step] = sum * inv
                sum += a[base + (i + r + 1).coerceIn(0, len - 1) * step] - a[base + (i - r).coerceIn(0, len - 1) * step]
            }
        }
        return out
    }
}
