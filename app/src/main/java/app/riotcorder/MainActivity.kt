package app.riotcorder

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.OrientationEventListener
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.riotcorder.core.bufferBytes
import app.riotcorder.core.snapDeviceDegrees

/**
 * One screen: live preview, a big SAVE button, the buffer length, and Stop. Recording itself lives in
 * [RecorderService]; this screen only shows it and passes taps along. Volume keys also save while it is open.
 */
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private var service: RecorderService? = null
    private var previewSurface: Surface? = null
    private lateinit var preview: TextureView
    private lateinit var status: TextView
    private lateinit var saved: TextView
    private lateinit var saveButton: Button
    private val bufferButtons = HashMap<Int, Button>()
    private var saveWhenBound = false

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as RecorderService.LocalBinder).service
            previewSurface?.let { s -> service?.setPreview(s) }
            if (saveWhenBound) { saveWhenBound = false; service?.save() }
        }
        override fun onServiceDisconnected(name: ComponentName) { service = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
        if (intent?.action == RecorderService.ACTION_SAVE) saveWhenBound = true
        if (missingPermissions().isEmpty()) startRecording() else requestPermissions(missingPermissions().toTypedArray(), 1)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == RecorderService.ACTION_SAVE) save()
    }

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, RecorderService::class.java), connection, 0)
        ui.post(tick)
    }

    override fun onStop() {
        ui.removeCallbacks(tick)
        unbindService(connection)
        service = null
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startRecording()
        else status.text = getString(R.string.need_camera)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.repeatCount == 0) save()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun missingPermissions(): List<String> {
        val wanted = mutableListOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT <= 28) wanted += Manifest.permission.WRITE_EXTERNAL_STORAGE
        return wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    /** Read which way the phone is held once, so the video is upright; then start. */
    private fun startRecording() {
        var started = false
        lateinit var listener: OrientationEventListener
        val go = { angle: Int ->
            if (!started) {
                started = true
                listener.disable()
                RecorderService.start(this, snapDeviceDegrees(angle))
                bindService(Intent(this, RecorderService::class.java), connection, 0)
            }
        }
        listener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) = go(if (orientation == ORIENTATION_UNKNOWN) -1 else orientation)
        }
        if (listener.canDetectOrientation()) listener.enable()
        ui.postDelayed({ go(-1) }, 400) // no sensor reading yet: assume upright
    }

    private fun save() {
        val s = service
        if (s != null) s.save() else saveWhenBound = true
        saveButton.animate().scaleX(0.9f).scaleY(0.9f).setDuration(80).withEndAction {
            saveButton.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()
    }

    private val tick = object : Runnable {
        override fun run() {
            service?.let { svc -> svc.refreshState(); show(svc.state) }
            ui.postDelayed(this, 500)
        }
    }

    private fun show(s: RecorderService.State) {
        val minutes = (s.bufferMs / 60_000L).toInt()
        bufferButtons.forEach { (m, b) -> b.alpha = if (m == minutes) 1f else 0.45f }
        status.text = when {
            s.error != null -> s.error
            !s.recording -> getString(R.string.starting)
            else -> {
                val cfg = s.config
                val quality = cfg?.let { "${it.size.height}p${it.fps}" } ?: ""
                val disk = cfg?.let { " · ~${bufferBytes(it, minutes) / 1_000_000} MB" } ?: ""
                "● REC  ${clock(s.heldMs)} / ${clock(s.bufferMs)}  ·  $quality$disk"
            }
        }
        saved.text = when {
            s.pendingSaves + s.savingNow > 0 -> getString(R.string.saving)
            s.lastSaved != null -> getString(R.string.saved_as, s.savedCount, "DCIM/${ClipStore.FOLDER}")
            else -> getString(R.string.hint)
        }
    }

    private fun clock(ms: Long): String {
        val total = ms / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }

    private fun buildUi(): View {
        val dp = resources.displayMetrics.density
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        preview = TextureView(this).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    st.setDefaultBufferSize(1920, 1080)
                    val s = Surface(st)
                    previewSurface = s
                    service?.setPreview(s)
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    // Take the preview out of the camera session before the surface dies; recording carries on.
                    service?.setPreview(null)
                    previewSurface?.release()
                    previewSurface = null
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
        val width = resources.displayMetrics.widthPixels
        root.addView(preview, FrameLayout.LayoutParams(width, width * 16 / 9, Gravity.TOP))

        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 15f; typeface = Typeface.MONOSPACE
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
            setPadding((16 * dp).toInt(), (40 * dp).toInt(), (16 * dp).toInt(), 0)
        }
        root.addView(status, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, (24 * dp).toInt())
        }
        saved = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
        }
        bottom.addView(saved, LinearLayout.LayoutParams(-1, -2))

        val size = (128 * dp).toInt()
        saveButton = Button(this).apply {
            text = getString(R.string.save)
            textSize = 22f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.rgb(220, 30, 40)); setStroke((4 * dp).toInt(), Color.WHITE) }
            setOnClickListener { save() }
        }
        bottom.addView(saveButton, LinearLayout.LayoutParams(size, size).apply { topMargin = (12 * dp).toInt(); bottomMargin = (16 * dp).toInt() })

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        Prefs.BUFFER_CHOICES.forEach { m ->
            val b = Button(this).apply {
                text = getString(R.string.minutes_short, m)
                setTextColor(Color.WHITE); background = null; textSize = 15f
                setOnClickListener { service?.setBufferMinutes(m) }
            }
            bufferButtons[m] = b
            row.addView(b, LinearLayout.LayoutParams(-2, -2))
        }
        row.addView(Button(this).apply {
            text = getString(R.string.stop)
            setTextColor(Color.rgb(255, 120, 120)); background = null; textSize = 15f
            setOnClickListener {
                startService(Intent(this@MainActivity, RecorderService::class.java).setAction(RecorderService.ACTION_STOP))
                finish()
            }
        }, LinearLayout.LayoutParams(-2, -2))
        bottom.addView(row, LinearLayout.LayoutParams(-1, -2))

        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return root
    }
}
