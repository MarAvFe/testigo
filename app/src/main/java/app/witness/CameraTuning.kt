package app.witness

import android.content.Context
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Size
import app.witness.core.FpsRange
import app.witness.core.Quality
import app.witness.core.VideoConfig
import app.witness.core.VideoSize
import app.witness.core.ZoomRange
import app.witness.core.chooseVideoConfig
import app.witness.core.cropFor
import app.witness.core.qualityOptions

/** Camera facts and request settings shared by the recorder and the NOT RECORDING view, so both frame alike. */
object CameraTuning {
    /** The first camera facing the wanted way; if the phone has none that way, any camera. */
    fun cameraId(cameras: CameraManager, front: Boolean): String {
        val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        return cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing }
            ?: cameras.cameraIdList.firstOrNull() ?: error("no camera")
    }

    fun hasFrontCamera(ctx: Context): Boolean {
        val cameras = ctx.getSystemService(CameraManager::class.java)
        return cameras.cameraIdList.any {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        }
    }

    fun zoomRange(chars: CameraCharacteristics): ZoomRange {
        if (Build.VERSION.SDK_INT >= 30) {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { return ZoomRange(it.lower, it.upper) }
        }
        val max = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        return ZoomRange(1f, max.coerceAtLeast(1f))
    }

    fun zoomRange(ctx: Context, front: Boolean): ZoomRange {
        val cameras = ctx.getSystemService(CameraManager::class.java)
        return zoomRange(cameras.getCameraCharacteristics(cameraId(cameras, front)))
    }

    /**
     * Zoom and stabilization for every request. Digital stabilization (EIS) is left off: it crops the picture
     * (the "zooms in when recording" the owner saw on a Pixel 8a) and the view must stay as wide as the lens.
     * Optical stabilization, where the lens has it, costs no field of view.
     */
    fun apply(builder: CaptureRequest.Builder, chars: CameraCharacteristics, zoom: Float) {
        builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        val ois = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
        if (ois?.contains(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON) == true) {
            builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }
        val ratio = zoomRange(chars).clamp(zoom)
        if (Build.VERSION.SDK_INT >= 30 && chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, ratio)
        } else {
            val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
            val c = cropFor(active.width(), active.height(), ratio)
            builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(c[0], c[1], c[2], c[3]))
        }
    }

    /** The recording config for [wanted], from what this camera and encoder can do. */
    fun videoConfig(chars: CameraCharacteristics, wanted: Quality): VideoConfig {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: error("camera has no stream configuration")
        val sizes = map.getOutputSizes(MediaRecorder::class.java).map { VideoSize(it.width, it.height) }
        val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
            .map { FpsRange(it.lower, it.upper) }
        val avc = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
        return chooseVideoConfig(
            sizes, ranges,
            minFrameDurationNs = { s -> map.getOutputMinFrameDuration(MediaRecorder::class.java, Size(s.width, s.height)) },
            encoderSupports = { s, fps ->
                avc.any {
                    runCatching {
                        it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                            .areSizeAndRateSupported(s.width, s.height, fps.toDouble())
                    }.getOrDefault(false)
                }
            },
            wanted = wanted,
        )
    }

    /** The quality menu for this phone. */
    fun options(ctx: Context, front: Boolean): List<Pair<Quality, VideoConfig>> {
        val cameras = ctx.getSystemService(CameraManager::class.java)
        val chars = cameras.getCameraCharacteristics(cameraId(cameras, front))
        return qualityOptions { videoConfig(chars, it) }
    }
}
