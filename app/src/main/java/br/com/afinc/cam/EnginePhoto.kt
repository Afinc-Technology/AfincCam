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

// Foto do quadro atual.
internal fun CamEngine.savePhoto() {
    photoWanted = false
    var name: String? = null
    val fb = IntArray(1); val tx = IntArray(1)
    try {
        val k = maxOf(1, camW / curW)
        val w = outW * k; val h = outH * k
        GLES20.glGenFramebuffers(1, fb, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        tx[0] = tex2d(w, h)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fb[0])
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tx[0], 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex[0])           // a unidade 1 volta a ser a do desfoque
        GLES20.glViewport(0, 0, w, h)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(pFinal, "uTexel"), 1f / w, 1f / h)
        quadDraw()
        val px = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, px)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(pFinal, "uTexel"), 1f / outW, 1f / outH)
        Thread({
            try {
                val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                px.position(0); bmp.copyPixelsFromBuffer(px)
                val m = android.graphics.Matrix().apply { postScale(1f, -1f) }      // o GL le de baixo para cima
                val up = android.graphics.Bitmap.createBitmap(bmp, 0, 0, w, h, m, false)
                val file = "AfincCam_" + java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date()) + ".jpg"
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, file)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AfincCam")
                }
                val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) { ctx.contentResolver.openOutputStream(uri)?.use { up.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }; name = file }
                bmp.recycle(); up.recycle()
            } catch (e: Exception) { Log.w(tag, "foto: " + e.message) }
            onPhoto?.invoke(name)
        }, "afc-foto").start()
    } catch (e: Exception) {
        Log.w(tag, "foto: " + e.message)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        onPhoto?.invoke(null)
    } finally {
        GLES20.glDeleteFramebuffers(1, fb, 0)
        if (tx[0] != 0) GLES20.glDeleteTextures(1, tx, 0)
    }
}
