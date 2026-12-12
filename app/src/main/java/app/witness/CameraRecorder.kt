package app.witness

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.Surface
import app.witness.core.FpsRange
import app.witness.core.VideoConfig
import app.witness.core.VideoSize
import app.witness.core.AUDIO_BITRATE
import app.witness.core.AUDIO_SAMPLE_RATE
import app.witness.core.avcLevelFor
import app.witness.core.chooseVideoConfig
import app.witness.core.orientationHint
import app.witness.core.segmentBytes
import java.io.File

/**
 * Back camera into a MediaRecorder that never stops: when a piece nears its size limit the recorder is handed the next
 * file and switches without a gap. Everything here runs on [handler]'s thread, including the listener calls.
 */
class CameraRecorder(
    private val ctx: Context,
    private val segmentsDir: File,
    private val handler: Handler,
    private val withAudio: Boolean,
    private val listener: Listener,
) {
    interface Listener {
        fun onStarted(config: VideoConfig, file: File, startMs: Long)
        /** The current piece closed at [endMs]; recording continues on [nextFile], or has stopped if it is null. */
        fun onSegmentFinished(endMs: Long, nextFile: File?)
        /** The current piece could not be closed (the recorder failed): it is unusable and recording has stopped. */
        fun onSegmentLost()
        fun onFailed(message: String)
    }

    private val cameras = ctx.getSystemService(CameraManager::class.java)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var config: VideoConfig? = null
    private var preview: Surface? = null
    private var nextFile: File? = null
    private var counter = 0
    var recording = false
        private set

    @SuppressLint("MissingPermission") // the service only starts after the activity got CAMERA
    fun start(deviceDegrees: Int) {
        if (recording || device != null) return
        try {
            val id = backCameraId()
            val chars = cameras.getCameraCharacteristics(id)
            val cfg = pickConfig(chars)
            config = cfg
            val first = newFile()
            val mr = buildRecorder(cfg, first, orientationHint(chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90, deviceDegrees))
            recorder = mr
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    configureSession(startRecorderAfter = first)
                }
                override fun onDisconnected(camera: CameraDevice) = fail("Another app took the camera")
                override fun onError(camera: CameraDevice, error: Int) = fail("Camera error $error")
            }, handler)
        } catch (e: Exception) {
            fail("Could not start the camera: ${e.message}")
        }
    }

    /** Show the preview on [surface], or drop it (null) when the app leaves the screen. Recording continues. */
    fun setPreview(surface: Surface?) {
        if (surface == preview) return
        preview = surface
        if (device == null) return
        // Stop sending frames to the old preview before its surface goes away, then rebuild.
        try { session?.stopRepeating() } catch (_: Exception) {}
        configureSession(startRecorderAfter = null)
    }

    /** Close the current piece, release the camera. Calls onSegmentFinished(now, null) if a piece was recording. */
    fun stop() {
        val wasRecording = recording
        recording = false
        try { session?.stopRepeating() } catch (_: Exception) {}
        try { session?.close() } catch (_: Exception) {}
        session = null
        val mr = recorder
        recorder = null
        var closed = true
        if (mr != null) {
            try { if (wasRecording) mr.stop() } catch (e: RuntimeException) {
                Log.w(TAG, "recorder stop failed: the current piece is lost", e)
                closed = false
            }
            mr.release()
        }
        try { device?.close() } catch (_: Exception) {}
        device = null
        if (wasRecording) {
            if (closed) listener.onSegmentFinished(SystemClock.elapsedRealtime(), null) else listener.onSegmentLost()
        }
    }

    val videoConfig: VideoConfig? get() = config

    private fun configureSession(startRecorderAfter: File?) {
        val cam = device ?: return
        val mr = recorder ?: return
        val outputs = listOfNotNull(mr.surface, preview)
        @Suppress("DEPRECATION") // the List<Surface> form is the one that exists on API 26
        cam.createCaptureSession(outputs, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (device == null) { s.close(); return }
                session = s
                try {
                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                        outputs.forEach { addTarget(it) }
                        set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        val fps = config!!.fps
                        set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fps, fps))
                        if (stabilizationAvailable(cam.id)) {
                            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                        }
                    }.build()
                    s.setRepeatingRequest(req, null, handler)
                    if (startRecorderAfter != null) {
                        mr.start()
                        recording = true
                        listener.onStarted(config!!, startRecorderAfter, SystemClock.elapsedRealtime())
                    }
                } catch (e: Exception) {
                    fail("Could not start recording: ${e.message}")
                }
            }
            override fun onConfigureFailed(s: CameraCaptureSession) = fail("Camera refused the recording setup")
        }, handler)
    }

    private fun buildRecorder(cfg: VideoConfig, first: File, hint: Int): MediaRecorder {
        val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(ctx) else @Suppress("DEPRECATION") MediaRecorder()
        if (withAudio) mr.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
        mr.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setOutputFile(first)
        mr.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        val level = avcLevelFor(cfg)
        if (level != null && baselineSupported(level)) {
            mr.setVideoEncodingProfileLevel(MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline, level)
        } else {
            Log.w(TAG, "no Baseline H.264 at level $level: piece switches may fail if the encoder uses B-frames")
        }
        mr.setVideoSize(cfg.size.width, cfg.size.height)
        mr.setVideoFrameRate(cfg.fps)
        mr.setVideoEncodingBitRate(cfg.videoBitrate)
        if (withAudio) {
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(AUDIO_BITRATE)
            mr.setAudioSamplingRate(AUDIO_SAMPLE_RATE)
            mr.setAudioChannels(1)
        }
        mr.setOrientationHint(hint)
        mr.setMaxFileSize(segmentBytes(cfg))
        mr.setOnInfoListener { _, what, _ ->
            when (what) {
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_APPROACHING -> {
                    val next = newFile()
                    try {
                        mr.setNextOutputFile(next)
                        nextFile = next
                    } catch (e: Exception) {
                        Log.e(TAG, "setNextOutputFile failed", e)
                    }
                }
                MediaRecorder.MEDIA_RECORDER_INFO_NEXT_OUTPUT_FILE_STARTED ->
                    listener.onSegmentFinished(SystemClock.elapsedRealtime(), nextFile)
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> {
                    // The next file was not taken in time: the recorder has stopped by itself.
                    fail("Recording stopped at a piece switch")
                }
            }
        }
        mr.setOnErrorListener { _, what, extra -> fail("Recorder error $what/$extra") }
        mr.prepare()
        return mr
    }

    private fun pickConfig(chars: CameraCharacteristics): VideoConfig {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: error("camera has no stream configuration")
        val sizes = map.getOutputSizes(MediaRecorder::class.java).map { VideoSize(it.width, it.height) }
        val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
            .map { FpsRange(it.lower, it.upper) }
        val avc = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
        return chooseVideoConfig(
            sizes, ranges,
            minFrameDurationNs = { s -> map.getOutputMinFrameDuration(MediaRecorder::class.java, android.util.Size(s.width, s.height)) },
            encoderSupports = { s, fps ->
                avc.any {
                    runCatching {
                        it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                            .areSizeAndRateSupported(s.width, s.height, fps.toDouble())
                    }.getOrDefault(false)
                }
            },
        ).also { Log.i(TAG, "config $it") }
    }

    private fun baselineSupported(level: Int): Boolean =
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { it.isEncoder && it.supportedTypes.any { t -> t.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) } }
            .any { info ->
                runCatching {
                    info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).profileLevels.any {
                        it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline && it.level >= level
                    }
                }.getOrDefault(false)
            }

    private fun stabilizationAvailable(id: String): Boolean =
        cameras.getCameraCharacteristics(id)
            .get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true

    private fun backCameraId(): String =
        cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: cameras.cameraIdList.firstOrNull() ?: error("no camera")

    private fun newFile(): File = File(segmentsDir, "seg_%06d.mp4".format(counter++))

    private fun fail(message: String) {
        Log.e(TAG, message)
        stop() // closes the current piece first, so a failure still leaves it saveable
        listener.onFailed(message)
    }

    companion object { const val TAG = "Witness" }
}
