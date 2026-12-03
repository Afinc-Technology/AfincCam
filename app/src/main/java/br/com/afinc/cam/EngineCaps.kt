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

// O que a camera e o aparelho oferecem, para a tela e o painel montarem os controles.
internal fun CamEngine.caps(): JSONObject {
    val j = JSONObject()
    j.put("lenses", Lenses.toJson(lenses))
    val c = chars ?: return j
    try {
        if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { j.put("zoomMax", it.upper.toDouble()) }
        c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.let { j.put("evMin", it.lower); j.put("evMax", it.upper) }
        c.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.let { j.put("evStep", it.toDouble()) }
        c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { j.put("isoMin", it.lower); j.put("isoMax", it.upper) }
        c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let {
            j.put("shutterMinUs", it.lower / 1000); j.put("shutterMaxUs", minOf(it.upper / 1000, 1_000_000L / s.fps))
        }
        j.put("kelvin", c.get(CameraCharacteristics.SENSOR_COLOR_TRANSFORM1) != null)
        j.put("hasFlash", c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true)
        j.put("minFocus", (c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f).toDouble())
        val fpsOpts = JSONArray()
        c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.lower == it.upper }?.map { it.upper }?.distinct()?.sorted()?.forEach { fpsOpts.put(it) }
        j.put("fpsOptions", fpsOpts)
        val sizes = JSONArray()
        val have = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(SurfaceTexture::class.java)
        for (cand in listOf(Size(1920, 1080), Size(1280, 720), Size(960, 540), Size(864, 480)))
            if (have?.contains(cand) == true) sizes.put("${cand.width}x${cand.height}")
        j.put("sizes", sizes)
        val recSizes = JSONArray()
        for (cand in listOf(Size(1280, 720), Size(1920, 1080), Size(3840, 2160)))
            if (have?.contains(cand) == true) recSizes.put("${cand.width}x${cand.height}")
        j.put("recSizes", recSizes)
        j.put("hevc", hasHevc)
        j.put("isoAnalogMax", c.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY) ?: 0)
        j.put("faceAf", c.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.contains(CameraMetadata.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true)
        j.put("focusCal", (c.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION) ?: 0) != CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED)
        val mics = JSONArray()
        for (m in micInputs()) mics.put(JSONObject().put("id", m.id.toString()).put("name", micName(m)))
        j.put("mics", mics)
        j.put("stab", c.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true)
    } catch (err: Exception) { Diag.e(err) }
    return j
}
