package app.testigo

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Camera view with nothing recorded, for the NOT RECORDING screen. Owned by the activity; it must be closed before
 * the recorder opens the camera, or the recorder would be thrown off it. Frames like the recorder (same zoom and
 * stabilization settings), so starting to record doesn't change the picture.
 */
class PreviewCamera(ctx: Context, private val surface: Surface, private val front: Boolean, @Volatile private var zoom: Float) {
    private val cameras = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("testigo-preview").apply { start() }
    private val handler = Handler(thread.looper)
    @Volatile private var device: CameraDevice? = null
    @Volatile private var session: CameraCaptureSession? = null
    private var chars: CameraCharacteristics? = null
    @Volatile private var closed = false
    /** Set when the camera or the session refused; the owner drops this object and tries again a moment later. */
    @Volatile var failed = false
        private set

    @SuppressLint("MissingPermission") // only opened after CAMERA was granted
    fun open() {
        try {
            val id = CameraTuning.cameraId(cameras, front)
            chars = cameras.getCameraCharacteristics(id)
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) { camera.close(); return }
                    device = camera
                    @Suppress("DEPRECATION")
                    camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (closed) return
                            session = s
                            repeat()
                        }
                        // Right after Stop the recorder may still be letting go of the preview surface.
                        override fun onConfigureFailed(s: CameraCaptureSession) { failed = true }
                    }, handler)
                }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); failed = true }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); failed = true }
            }, handler)
        } catch (e: Exception) {
            Log.w(CameraRecorder.TAG, "preview camera failed", e)
            failed = true
        }
    }

    fun setZoom(ratio: Float) {
        zoom = ratio
        handler.post { repeat() }
    }

    private fun repeat() {
        val cam = device ?: return
        val s = session ?: return
        val c = chars ?: return
        runCatching {
            val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                CameraTuning.apply(this, c, zoom)
            }.build()
            s.setRepeatingRequest(req, null, handler)
        }
    }

    /** Release the camera; returns once it is closed so the recorder can open it straight after. */
    fun close() {
        closed = true
        val done = CountDownLatch(1)
        handler.post { runCatching { device?.close() }; device = null; session = null; done.countDown() }
        done.await(1500, TimeUnit.MILLISECONDS)
        thread.quitSafely()
    }
}
