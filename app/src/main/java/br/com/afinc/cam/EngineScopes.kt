package br.com.afinc.cam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.RggbChannelVector
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.SegmentationMask
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executor

// Leitura da imagem reduzida para o histograma, o waveform, o vectorscope e o branco pelo cartao.
/** Le a copia reduzida do quadro e monta um histograma de luminancia de 64 faixas. */
internal fun CamEngine.readHistogram() {
    val n = bw * bh * 4
    val buf: ByteBuffer = histBuf?.takeIf { it.capacity() == n }
        ?: ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder()).also { histBuf = it }
    buf.position(0)
    GLES20.glReadPixels(0, 0, bw, bh, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
    val bins = IntArray(64)
    var i = 0
    while (i < n) {
        val r = buf.get(i).toInt() and 0xff; val g = buf.get(i + 1).toInt() and 0xff; val b = buf.get(i + 2).toInt() and 0xff
        bins[(r * 77 + g * 150 + b * 29) shr 10]++
        i += 16
    }
    if (histogramOn) onHistogram?.invoke(bins)
    if (scopesOn) {
        val wave = IntArray(96 * 64); val vec = IntArray(64 * 64)
        var y = 0
        while (y < bh) {
            var x = 0
            while (x < bw) {
                val k = (y * bw + x) * 4
                val r = buf.get(k).toInt() and 0xff; val g = buf.get(k + 1).toInt() and 0xff; val b = buf.get(k + 2).toInt() and 0xff
                wave[(x * 96 / bw) * 64 + ((r * 77 + g * 150 + b * 29) shr 10)]++
                val cb = ((-43 * r - 85 * g + 128 * b) shr 8) + 128; val cr = ((128 * r - 107 * g - 21 * b) shr 8) + 128
                vec[(cr.coerceIn(0, 255) shr 2) * 64 + (cb.coerceIn(0, 255) shr 2)]++
                x += 2
            }
            y += 2
        }
        onScopes?.invoke(wave, vec)
    }
    if (probe) {
        var sr = 0L; var sg = 0L; var sb = 0L; var cnt = 0
        for (yy in bh * 2 / 5 until bh * 3 / 5) for (xx in bw * 2 / 5 until bw * 3 / 5) {
            val k = (yy * bw + xx) * 4
            sr += buf.get(k).toInt() and 0xff; sg += buf.get(k + 1).toInt() and 0xff; sb += buf.get(k + 2).toInt() and 0xff; cnt++
        }
        if (cnt > 0) centerRgb = floatArrayOf(sr.toFloat() / cnt, sg.toFloat() / cnt, sb.toFloat() / cnt)
    }
}
