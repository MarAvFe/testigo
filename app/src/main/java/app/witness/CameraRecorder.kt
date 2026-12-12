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
import app.witness.core.Quality
import app.witness.core.VideoConfig
import app.witness.core.AUDIO_BITRATE
import app.witness.core.AUDIO_SAMPLE_RATE
import app.witness.core.avcLevelFor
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
    private val quality: Quality,
    private val front: Boolean,
    @Volatile private var zoom: Float,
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
    private var chars: CameraCharacteristics? = null
    var recording = false
        private set

    @SuppressLint("MissingPermission") // the service only starts after the activity got CAMERA
    fun start(deviceDegrees: Int) {
        if (recording || device != null) return
        try {
            val id = CameraTuning.cameraId(cameras, front)
            val chars = cameras.getCameraCharacteristics(id)
            this.chars = chars
            val cfg = CameraTuning.videoConfig(chars, quality).also { Log.i(TAG, "config $it") }
            config = cfg
            val first = newFile()
            val mr = buildRecorder(cfg, first, orientationHint(chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90, deviceDegrees, front))
            recorder = mr
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    device = camera
                    configureSession(startRecorderAfter = first)
                }
                override fun onDisconnected(camera: CameraDevice) = fail(R.string.err_camera_taken, "camera disconnected")
                override fun onError(camera: CameraDevice, error: Int) = fail(R.string.err_camera, "camera error $error")
            }, handler)
        } catch (e: Exception) {
            fail(R.string.err_camera, "could not start the camera: ${e.message}")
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

    /** Change the zoom while recording: only the repeating request changes, the recorder never notices. */
    fun setZoom(ratio: Float) {
        zoom = ratio
        val s = session ?: return
        val cam = device ?: return
        try { s.setRepeatingRequest(buildRequest(cam, currentOutputs), null, handler) } catch (e: Exception) {
            Log.w(TAG, "zoom change refused", e)
        }
    }

    private var currentOutputs: List<Surface> = emptyList()

    private fun buildRequest(cam: CameraDevice, outputs: List<Surface>) =
        cam.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            outputs.forEach { addTarget(it) }
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            val fps = config!!.fps
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fps, fps))
            CameraTuning.apply(this, chars!!, zoom)
        }.build()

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
                currentOutputs = outputs
                try {
                    s.setRepeatingRequest(buildRequest(cam, outputs), null, handler)
                    if (startRecorderAfter != null) {
                        mr.start()
                        recording = true
                        listener.onStarted(config!!, startRecorderAfter, SystemClock.elapsedRealtime())
                    }
                } catch (e: Exception) {
                    fail(R.string.err_recorder, "could not start recording: ${e.message}")
                }
            }
            override fun onConfigureFailed(s: CameraCaptureSession) = fail(R.string.err_camera, "session configure failed")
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
                    fail(R.string.err_recorder, "max file size reached before the next file was taken")
                }
            }
        }
        mr.setOnErrorListener { _, what, extra -> fail(R.string.err_recorder, "recorder error $what/$extra") }
        mr.prepare()
        return mr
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



    // Process-wide: a quality change starts a new recorder while the old one's pieces are still in the buffer.
    private fun newFile(): File = File(segmentsDir, "seg_%06d.mp4".format(counter.getAndIncrement()))

    /** [userText] is what the screen shows; [detail] goes to the log for debugging. */
    private fun fail(userText: Int, detail: String) {
        Log.e(TAG, detail)
        val message = ctx.getString(userText)
        stop() // closes the current piece first, so a failure still leaves it saveable
        listener.onFailed(message)
    }

    companion object {
        const val TAG = "Witness"
        private val counter = java.util.concurrent.atomic.AtomicInteger()
    }
}
