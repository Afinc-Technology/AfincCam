package br.com.afinc.cam

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.util.Rational

/**
 * Balanco de branco em Kelvin. Usa a calibracao que o proprio sensor publica (o mesmo modelo do DNG):
 * o branco na temperatura pedida e levado ao espaco do sensor pela matriz de cor, e os ganhos sao o
 * que falta para ele ficar neutro. Sem calibracao no aparelho, devolve null e o chamador usa outro caminho.
 */
object ColorScience {
    /** Cromaticidade (x, y) de um corpo negro na temperatura dada (Kim et al., 1667 K a 25000 K). */
    fun xyFromCct(kelvin: Double): DoubleArray {
        val t = kelvin.coerceIn(1667.0, 25000.0)
        val x = if (t <= 4000.0) -0.2661239e9 / (t * t * t) - 0.2343589e6 / (t * t) + 0.8776956e3 / t + 0.179910
        else -3.0258469e9 / (t * t * t) + 2.1070379e6 / (t * t) + 0.2226347e3 / t + 0.240390
        val y = when {
            t <= 2222.0 -> -1.1063814 * x * x * x - 1.34811020 * x * x + 2.18555832 * x - 0.20219683
            t <= 4000.0 -> -0.9549476 * x * x * x - 1.37418593 * x * x + 2.09137015 * x - 0.16748867
            else -> 3.0817580 * x * x * x - 5.87338670 * x * x + 3.75112997 * x - 0.37001483
        }
        return doubleArrayOf(x, y)
    }

    private fun illuminantCct(code: Int): Double = when (code) {
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_STANDARD_A, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_TUNGSTEN -> 2856.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D65, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_CLOUDY_WEATHER -> 6504.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D55, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_DAYLIGHT -> 5503.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D50 -> 5003.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_D75, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_SHADE -> 7504.0
        CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_COOL_WHITE_FLUORESCENT, CameraMetadata.SENSOR_REFERENCE_ILLUMINANT1_FLUORESCENT -> 4150.0
        else -> 5000.0
    }

    private fun mat(t: ColorSpaceTransform?): DoubleArray? {
        if (t == null) return null
        val m = DoubleArray(9)
        for (r in 0..2) for (c in 0..2) m[r * 3 + c] = t.getElement(c, r).toDouble()
        return m
    }

    private fun mix(a: DoubleArray, b: DoubleArray?, w: Double): DoubleArray =
        if (b == null) a else DoubleArray(9) { a[it] * w + b[it] * (1 - w) }

    private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i ->
        val r = i / 3; val c = i % 3
        a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }

    // XYZ (D50) -> sRGB linear, adaptacao de Bradford
    private val XYZ_D50_TO_SRGB = doubleArrayOf(
        3.1338561, -1.6168667, -0.4906146,
        -0.9787684, 1.9161415, 0.0334540,
        0.0719453, -0.2289914, 1.4052427
    )

    /**
     * Ganhos (e matriz de cor, se houver calibracao para ela) para a temperatura em Kelvin.
     * tint: -1 (verde) a +1 (magenta).
     */
    fun gainsFor(c: CameraCharacteristics, kelvin: Int, tint: Double): Pair<RggbChannelVector, ColorSpaceTransform?>? {
        val cm1 = mat(c.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1)) ?: return null
        val cm2 = mat(c.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM2))
        val t1 = illuminantCct(c.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT1) ?: return null)
        val t2 = c.get(CameraCharacteristics.SENSOR_REFERENCE_ILLUMINANT2)?.let { illuminantCct(it.toInt()) }
        val k = kelvin.coerceIn(2000, 12000).toDouble()
        // peso da calibracao 1, interpolando pelo inverso da temperatura
        val w = if (cm2 == null || t2 == null || t1 == t2) 1.0
        else ((1.0 / k - 1.0 / t2) / (1.0 / t1 - 1.0 / t2)).coerceIn(0.0, 1.0)
        val cm = mix(cm1, cm2, w)

        val xy = xyFromCct(k)
        val wx = xy[0] / xy[1]; val wz = (1.0 - xy[0] - xy[1]) / xy[1]
        val r = cm[0] * wx + cm[1] + cm[2] * wz
        val g = cm[3] * wx + cm[4] + cm[5] * wz
        val b = cm[6] * wx + cm[7] + cm[8] * wz
        if (r <= 0.0 || g <= 0.0 || b <= 0.0) return null
        var gr = g / r; var gg = 1.0 - 0.25 * tint.coerceIn(-1.0, 1.0); var gb = g / b
        val min = minOf(gr, gg, gb)                // o sensor espera ganhos >= 1
        gr /= min; gg /= min; gb /= min
        val gains = RggbChannelVector(gr.toFloat(), gg.toFloat(), gg.toFloat(), gb.toFloat())

        val fm1 = mat(c.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX1))
        val fm2 = mat(c.get(CameraCharacteristics.SENSOR_FORWARD_MATRIX2))
        val xf = if (fm1 == null) null else {
            val m = mul(XYZ_D50_TO_SRGB, mix(fm1, fm2, w))
            ColorSpaceTransform(Array(9) { Rational(Math.round(m[it] * 10000).toInt(), 10000) })
        }
        return Pair(gains, xf)
    }
}
