package app.witness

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
 * the recorder opens the camera, or the recorder would be thrown off it.
 */
class PreviewCamera(ctx: Context, private val surface: Surface) {
    private val cameras = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("witness-preview").apply { start() }
    private val handler = Handler(thread.looper)
    @Volatile private var device: CameraDevice? = null
    @Volatile private var closed = false
    /** Set when the camera or the session refused; the owner drops this object and tries again a moment later. */
    @Volatile var failed = false
        private set

    @SuppressLint("MissingPermission") // only opened after CAMERA was granted
    fun open() {
        try {
            val id = cameras.cameraIdList.firstOrNull {
                cameras.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameras.cameraIdList.firstOrNull() ?: return
            cameras.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (closed) { camera.close(); return }
                    device = camera
                    @Suppress("DEPRECATION")
                    camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (closed) return
                            runCatching {
                                val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }.build()
                                s.setRepeatingRequest(req, null, handler)
                            }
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

    /** Release the camera; returns once it is closed so the recorder can open it straight after. */
    fun close() {
        closed = true
        val done = CountDownLatch(1)
        handler.post { runCatching { device?.close() }; device = null; done.countDown() }
        done.await(1500, TimeUnit.MILLISECONDS)
        thread.quitSafely()
    }
}
