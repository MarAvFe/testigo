package app.witness

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import app.witness.core.SaveRequest
import app.witness.core.SegmentLedger
import app.witness.core.VideoConfig
import app.witness.core.label
import app.witness.core.splitByTag
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Owns the camera while recording, so the screen can lock and other apps can come forward. Keeps the rolling buffer
 * (through [SegmentLedger]) and turns save taps into clips. Ledger and camera are touched only on [camThread].
 */
class RecorderService : Service(), CameraRecorder.Listener {

    /** What the screen shows. Written on the camera thread, read on the main thread. */
    data class State(
        val recording: Boolean = false,
        val startedAtMs: Long = 0,
        val heldMs: Long = 0,
        val bufferMs: Long = 0,
        val config: VideoConfig? = null,
        val pendingSaves: Int = 0,
        val savingNow: Int = 0,
        val savedCount: Int = 0,
        val lastSaved: String? = null,
        val error: String? = null,
        val front: Boolean = false,
        /** Measured bytes / requested bytes for this phone's encoder (see bufferBytes). */
        val overshoot: Double = 1.0,
    )

    inner class LocalBinder : Binder() { val service: RecorderService get() = this@RecorderService }

    private val camThread = HandlerThread("witness-camera").apply { start() }
    private val cam = Handler(camThread.looper)
    private val joinPool = Executors.newSingleThreadExecutor() // one save at a time keeps memory and disk calm
    private lateinit var segmentsDir: File
    private lateinit var ledger: SegmentLedger
    @Volatile private var recorder: CameraRecorder? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile var state = State()
        private set

    override fun onCreate() {
        super.onCreate()
        active = this
        segmentsDir = File(noBackupFilesDir, "segments").apply { mkdirs() }
        // Pieces left by a crash or a killed process are old buffer: they would have expired anyway.
        segmentsDir.listFiles()?.forEach { it.delete() }
        ledger = SegmentLedger(Prefs.bufferMinutes(this) * 60_000L)
        state = state.copy(overshoot = Prefs.overshoot(this))
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_recording), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onBind(intent: Intent): IBinder = LocalBinder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SAVE -> save()
            ACTION_STOP -> { cam.post { stopRecording() }; return START_NOT_STICKY }
            else -> startRecording(intent?.getIntExtra(EXTRA_DEVICE_DEGREES, 0) ?: 0)
        }
        return START_NOT_STICKY
    }

    fun startRecording(deviceDegrees: Int) {
        val audio = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        goForeground(audio)
        cam.post {
            // Not just "recording": a recorder still opening the camera counts, or a second start (the activity
            // created twice, seen behind the lock screen) opens the camera again and throws the first one off.
            if (recorder != null) return@post
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "witness:recording").apply { acquire() }
            this.deviceDegrees = deviceDegrees
            this.audio = audio
            recorder = newRecorder().also { it.start(deviceDegrees) }
        }
    }

    private var deviceDegrees = 0
    private var audio = false
    private var preview: Surface? = null

    private fun newRecorder(): CameraRecorder {
        val front = Prefs.frontCamera(this)
        state = state.copy(front = front)
        return CameraRecorder(this, segmentsDir, cam, audio, Prefs.quality(this), front, Prefs.zoom(this), this)
            .also { it.setPreview(preview) }
    }

    /**
     * Quality or camera changed: if recording, close the current piece and start again with the new settings (a
     * cut of about a second, which the owner accepted). Pieces from before stay in the buffer; a save that spans
     * the change becomes one clip per format.
     */
    fun applyRecordingSettings() = cam.post {
        val old = recorder ?: return@post
        if (!old.recording) return@post
        old.stop()
        recorder = newRecorder().also { it.start(deviceDegrees) }
    }

    /** Zoom while recording; saved so the next start and the NOT RECORDING view use it too. */
    fun setZoom(ratio: Float) = cam.post { recorder?.setZoom(ratio) }

    /**
     * Save the buffer; recording continues. The clip appears when the piece recording now finishes. If recording
     * has stopped (by Stop or a failure), whatever the buffer still holds is saved at once.
     */
    fun save() = cam.post {
        val now = SystemClock.elapsedRealtime()
        if (recorder?.recording != true) {
            ledger.saveHeld(now)?.let(::writeClip)
            publish()
            updateNotification()
            return@post
        }
        ledger.requestSave(now)
        publish()
        updateNotification()
    }

    /** Stop recording, saving the buffer up to now first (owner: "stop saves to that point"). */
    fun stopRecording() {
        if (recorder?.recording == true) ledger.requestSave(SystemClock.elapsedRealtime())
        recorder?.stop()
        recorder = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        publish()
        if (state.savingNow == 0 && ledger.pendingCount == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    fun setBufferMinutes(minutes: Int) = cam.post {
        Prefs.setBufferMinutes(this, minutes)
        ledger.bufferMs = minutes * 60_000L
        prune()
        publish()
        updateNotification()
    }

    /** Called from the main thread; waits until the camera no longer draws into the old surface. */
    fun setPreview(surface: Surface?) {
        val done = CountDownLatch(1)
        cam.post { preview = surface; recorder?.setPreview(surface); done.countDown() }
        done.await(1500, TimeUnit.MILLISECONDS)
    }

    fun refreshState() = cam.post { publish() }

    // --- CameraRecorder.Listener (camera thread) ---

    override fun onStarted(config: VideoConfig, file: File, startMs: Long) {
        ledger.start(file.name, startMs, config.label() + if (state.front) "-front" else "-back")
        state = state.copy(recording = true, startedAtMs = startMs, config = config, error = null)
        publish()
        updateNotification()
    }

    override fun onSegmentFinished(endMs: Long, nextFile: File?) {
        val ready = ledger.finish(endMs, nextFile?.name)
        measureOvershoot()
        ready.forEach(::writeClip)
        prune()
        publish()
    }

    override fun onSegmentLost() {
        ledger.currentFile?.let { File(segmentsDir, it).delete() }
        ledger.abandon().forEach(::writeClip)
        prune()
        publish()
    }

    override fun onFailed(message: String) {
        state = state.copy(error = message)
        recorder = null
        wakeLock?.let { if (it.isHeld) it.release() }
        publish()
        updateNotification()
    }

    // --- internals ---

    private fun writeClip(req: SaveRequest) {
        state = state.copy(savingNow = state.savingNow + 1)
        val pressWallMs = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - req.pressMs)
        joinPool.execute {
            // Pieces of different formats (a quality or camera change inside the buffer) can't share one MP4.
            val runs = splitByTag(req.segments)
            var ok = true
            var name = ""
            runs.forEachIndexed { i, run ->
                name = ClipStore.clipName(pressWallMs, part = if (runs.size > 1) i + 1 else 0)
                var done = false
                try {
                    val target = ClipStore.open(this, name)
                    try {
                        ClipJoiner.join(run.map { File(segmentsDir, it.file) }, target.fd.fileDescriptor)
                        done = true
                    } finally {
                        target.finish(done)
                    }
                } catch (e: Exception) {
                    Log.e(CameraRecorder.TAG, "save failed", e)
                }
                ok = ok && done
            }
            cam.post {
                ledger.release(req)
                state = if (ok) state.copy(savingNow = state.savingNow - 1, savedCount = state.savedCount + 1, lastSaved = name)
                else state.copy(savingNow = state.savingNow - 1, error = getString(R.string.err_save))
                prune()
                publish()
                updateNotification()
                if (recorder == null && state.savingNow == 0) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
            }
        }
    }

    /** Learn how far the encoder writes past the bitrate it was given, from the piece that just closed. */
    private fun measureOvershoot() {
        val seg = ledger.finishedSegments.lastOrNull() ?: return
        val cfg = state.config ?: return
        if (seg.durationMs < 3_000) return // a short piece (a stop) is mostly container overhead
        val bytes = File(segmentsDir, seg.file).length()
        val measured = bytes * 1000.0 / seg.durationMs / cfg.bytesPerSecond
        val smoothed = (0.5 * state.overshoot + 0.5 * measured).coerceIn(0.5, 3.0)
        state = state.copy(overshoot = smoothed)
        Prefs.setOvershoot(this, smoothed)
    }

    private fun prune() {
        ledger.prune(SystemClock.elapsedRealtime()).forEach { File(segmentsDir, it.file).delete() }
    }

    private fun publish() {
        val now = SystemClock.elapsedRealtime()
        state = state.copy(
            recording = recorder?.recording == true,
            heldMs = ledger.heldMs(now).coerceAtMost(ledger.bufferMs),
            bufferMs = ledger.bufferMs,
            pendingSaves = ledger.pendingCount,
        )
    }

    private fun goForeground(audio: Boolean) {
        val n = notification()
        if (Build.VERSION.SDK_INT >= 30) {
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (audio) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIFICATION_ID, n, types)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun updateNotification() =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())

    private fun notification(): Notification {
        val s = state
        val minutes = (ledger.bufferMs / 60_000L).toInt()
        val text = when {
            s.error != null -> s.error
            s.pendingSaves + s.savingNow > 0 -> getString(R.string.notif_saving)
            s.savedCount > 0 -> getString(R.string.notif_saved, s.savedCount)
            else -> getString(R.string.notif_buffer, minutes)
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_rec)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC) // SAVE works from the lock screen
            .addAction(Notification.Action.Builder(null, getString(R.string.save), servicePending(ACTION_SAVE, 1)).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.stop), servicePending(ACTION_STOP, 2)).build())
            .build()
    }

    private fun servicePending(action: String, code: Int): PendingIntent =
        PendingIntent.getService(this, code, Intent(this, RecorderService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)

    override fun onDestroy() {
        if (active === this) active = null
        cam.post { recorder?.stop(); recorder = null }
        wakeLock?.let { if (it.isHeld) it.release() }
        joinPool.shutdown()
        camThread.quitSafely()
        super.onDestroy()
    }

    /** True while the recorder holds (or is opening) the camera; the activity's preview waits for false. */
    val cameraBusy: Boolean get() = recorder != null

    companion object {
        const val ACTION_SAVE = "app.witness.SAVE"
        const val ACTION_STOP = "app.witness.STOP"
        const val EXTRA_DEVICE_DEGREES = "device_degrees"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION_ID = 1

        /** The running service in this process, if any: lets the screen know at once whether the camera is taken. */
        @Volatile var active: RecorderService? = null
            private set

        fun start(ctx: Context, deviceDegrees: Int) =
            ctx.startForegroundService(Intent(ctx, RecorderService::class.java).putExtra(EXTRA_DEVICE_DEGREES, deviceDegrees))
    }
}
