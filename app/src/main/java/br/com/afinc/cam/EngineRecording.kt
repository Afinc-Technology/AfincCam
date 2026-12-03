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

// O segundo codificador, usado quando a gravacao tem qualidade propria (diferente da transmissao).
/** Encoder so da gravacao: qualidade propria, sem os ajustes de baixa latencia da transmissao. */
internal fun CamEngine.createRecCodec() {
    try {
        val hevc = recHevc()
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        fun fmt(high: Boolean) = MediaFormat.createVideoFormat(mime, recW, recH).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, recKbps() * 1000)
            setInteger(MediaFormat.KEY_FRAME_RATE, s.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            if (high && hevc) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
            else if (high) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel51)
            }
        }
        val c = MediaCodec.createEncoderByType(mime)
        c.setCallback(recCb, encH)
        try { c.configure(fmt(true), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
        catch (e: Exception) { c.reset(); c.setCallback(recCb, encH); c.configure(fmt(false), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE) }
        val sf = c.createInputSurface()
        c.start()
        recCodec = c; recSurface = sf
        eglRec = EGL14.eglCreateWindowSurface(dpy, eglCfg, sf, intArrayOf(EGL14.EGL_NONE), 0)
        if (eglRec == EGL14.EGL_NO_SURFACE) throw RuntimeException("superficie do encoder")
        EGL14.eglMakeCurrent(dpy, eglRec, eglRec, eglCtx)
        EGL14.eglSwapInterval(dpy, 0)
        EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx)
        recSep = true
        Log.i(tag, "gravacao: encoder " + (if (hevc) "H.265 " else "H.264 ") + recW + "x" + recH + " " + recKbps() + " kbps")
    } catch (e: Exception) {
        Log.e(tag, "encoder da gravacao", e)
        recorder.lastError = "gravacao nao iniciou: ${e.message}"
        recWanted = false
        releaseRec()
        onChange()
    }
}

internal fun CamEngine.releaseRec() {
    recSep = false
    if (eglRec != EGL14.EGL_NO_SURFACE) {
        try { EGL14.eglMakeCurrent(dpy, eglSurf, eglSurf, eglCtx); EGL14.eglDestroySurface(dpy, eglRec) } catch (_: Exception) {}
        eglRec = EGL14.EGL_NO_SURFACE
    }
    val c = recCodec
    recCodec = null
    try { c?.stop() } catch (_: Exception) {}
    try { c?.release() } catch (_: Exception) {}
    try { recSurface?.release() } catch (_: Exception) {}
    recSurface = null
}
