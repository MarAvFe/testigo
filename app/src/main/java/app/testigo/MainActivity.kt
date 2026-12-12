package app.testigo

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
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import app.testigo.core.Quality
import app.testigo.core.VideoConfig
import app.testigo.core.ZoomRange
import app.testigo.core.bufferBytes
import app.testigo.core.label
import app.testigo.core.snapDeviceDegrees

/**
 * One screen: live view, a big SAVE button, the buffer length, quality, zoom, front/back, and Stop. Recording
 * itself lives in [RecorderService]; this screen only shows it and passes taps along. Volume keys also save while
 * it is open and recording.
 */
class MainActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private var service: RecorderService? = null
    private var previewSurface: Surface? = null
    private lateinit var preview: TextureView
    private lateinit var saved: TextView
    private lateinit var saveButton: Button
    private val bufferButtons = HashMap<Int, Button>()
    private var saveWhenBound = false

    // Top band: "● Testigo REC" on a light yellow while recording; the info row (time, quality, size, camera)
    // stays in both states.
    private lateinit var topBand: LinearLayout
    private lateinit var recTitle: TextView
    private lateinit var clock: TextView
    private lateinit var qualityChip: TextView
    private lateinit var diskText: TextView
    private lateinit var flipButton: TextView

    // NOT RECORDING screen: shown after Stop (here or in the notification) or a failure; the camera view stays on,
    // tinted yellow, so it is obvious at a glance that nothing is being kept.
    private lateinit var idleTint: View
    private lateinit var idleLabel: TextView
    private lateinit var idleButtons: LinearLayout
    private lateinit var stopButton: Button
    private var previewCam: PreviewCamera? = null
    private var startingSinceMs = 0L
    private var lastState: RecorderService.State? = null

    // Zoom: pinch on the picture or the slider on the right edge.
    private lateinit var zoomSlider: SeekBar
    private lateinit var zoomLabel: TextView
    private var zoomRange = ZoomRange(1f, 1f)
    private var zoom = 1f

    /** Quality menu per camera; reading it asks the camera and the encoder, so it is done once each. */
    private val optionsCache = HashMap<Boolean, List<Pair<Quality, VideoConfig>>>()
    private fun options(front: Boolean) = optionsCache.getOrPut(front) { runCatching { CameraTuning.options(this, front) }.getOrDefault(emptyList()) }

    /** Recording, or about to: the service holds the camera, or was asked to start under 6 s ago. */
    private val recordingOrStarting: Boolean
        get() = RecorderService.active?.cameraBusy == true ||
            (startingSinceMs != 0L && SystemClock.elapsedRealtime() - startingSinceMs < 6_000)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            service = (binder as RecorderService.LocalBinder).service
            previewSurface?.let { s -> service?.setPreview(s) }
            if (saveWhenBound) { saveWhenBound = false; service?.save() }
        }
        override fun onServiceDisconnected(name: ComponentName) {
            // Also called when the service stops itself after the last save: keep its final word ("Saved").
            service?.let { lastState = it.state }
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
        loadZoomRange()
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
        closePreviewCam() // nobody sees it: give the camera back
        ui.removeCallbacks(tick)
        unbindService(connection)
        service = null
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startRecording()
        else clock.text = getString(R.string.need_camera)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) && recordingOrStarting) {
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
        closePreviewCam() // the recorder needs the camera; a second opener would throw it off
        startingSinceMs = SystemClock.elapsedRealtime()
        lastState = null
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
            if (RecorderService.active?.cameraBusy == true) startingSinceMs = 0L
            service?.let { svc -> svc.refreshState(); lastState = svc.state }
            if (recordingOrStarting) {
                closePreviewCam()
                showIdle(false)
                show(lastState)
            } else {
                showIdle(true)
                if (previewCam?.failed == true) closePreviewCam() // opened too early after Stop: retry now
                if (previewCam == null && previewSurface != null) {
                    previewCam = PreviewCamera(this@MainActivity, previewSurface!!, Prefs.frontCamera(this@MainActivity), zoom)
                        .also { it.open() }
                }
            }
            ui.postDelayed(this, 500)
        }
    }

    private fun closePreviewCam() {
        previewCam?.close()
        previewCam = null
    }

    // --- what the screen shows ---

    private fun minutesNow(): Int =
        lastState?.let { (it.bufferMs / 60_000L).toInt() }?.takeIf { it > 0 } ?: Prefs.bufferMinutes(this)

    private fun overshootNow(): Double = lastState?.overshoot ?: Prefs.overshoot(this)

    /** The config that is recording, or that will record when Start is tapped. */
    private fun configNow(): VideoConfig? =
        lastState?.config?.takeIf { recordingOrStarting }
            ?: options(Prefs.frontCamera(this)).let { opts -> opts.firstOrNull { it.first == Prefs.quality(this) } ?: opts.firstOrNull() }?.second

    private fun megabytes(bytes: Long): String =
        if (bytes >= 1_000_000_000L) getString(R.string.size_gb, bytes / 1e9) else getString(R.string.size_mb, bytes / 1_000_000)

    private fun showInfo() {
        val minutes = minutesNow()
        bufferButtons.forEach { (m, b) -> b.alpha = if (m == minutes) 1f else 0.45f }
        val cfg = configNow()
        qualityChip.text = getString(R.string.quality_chip, cfg?.label() ?: "—")
        diskText.text = cfg?.let { "~" + megabytes(bufferBytes(it, minutes, overshootNow())) } ?: ""
        flipButton.text = getString(if (Prefs.frontCamera(this)) R.string.camera_back else R.string.camera_front)
    }

    private fun show(s: RecorderService.State?) {
        showInfo()
        clock.text = when {
            s?.error != null -> s.error
            s == null || !s.recording -> getString(R.string.starting)
            else -> "${clockText(s.heldMs)} / ${clockText(s.bufferMs)}"
        }
        saved.text = when {
            s == null -> ""
            s.pendingSaves + s.savingNow > 0 -> getString(R.string.saving)
            s.lastSaved != null -> getString(R.string.saved_as, s.savedCount, "DCIM/${ClipStore.FOLDER}")
            else -> getString(R.string.hint)
        }
    }

    private fun showIdle(idle: Boolean) {
        val idleVis = if (idle) View.VISIBLE else View.GONE
        val recVis = if (idle) View.GONE else View.VISIBLE
        idleTint.visibility = idleVis
        idleLabel.visibility = idleVis
        idleButtons.visibility = idleVis
        saveButton.visibility = recVis
        stopButton.visibility = recVis
        recTitle.visibility = recVis
        topBand.setBackgroundColor(if (idle) Color.TRANSPARENT else YELLOW_REC)
        if (!idle) return
        showInfo()
        val s = lastState
        clock.text = s?.error ?: ""
        saved.text = when {
            s != null && s.pendingSaves + s.savingNow > 0 -> getString(R.string.idle_saving)
            s?.lastSaved != null -> getString(R.string.idle_saved, "DCIM/${ClipStore.FOLDER}")
            else -> getString(R.string.idle_hint)
        }
    }

    private fun clockText(ms: Long): String {
        val total = ms / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }

    // --- controls ---

    /** Quality menu: each choice with the space the current buffer length takes at it. No confirmation. */
    private fun showQualityMenu() {
        val front = Prefs.frontCamera(this)
        val opts = options(front)
        if (opts.isEmpty()) return
        val minutes = minutesNow()
        val current = configNow()
        val menu = PopupMenu(this, qualityChip)
        opts.forEachIndexed { i, (_, cfg) ->
            val title = "${cfg.label()} (${megabytes(bufferBytes(cfg, minutes, overshootNow()))})"
            menu.menu.add(0, i, i, title).apply { isCheckable = true; isChecked = cfg == current }
        }
        menu.setOnMenuItemClickListener { item ->
            val (q, cfg) = opts[item.itemId]
            if (cfg != current) {
                Prefs.setQuality(this, q)
                RecorderService.active?.applyRecordingSettings() // recording: a short cut, then the new quality
                showInfo()
            }
            true
        }
        menu.show()
    }

    private fun flipCamera() {
        val front = !Prefs.frontCamera(this)
        Prefs.setFrontCamera(this, front)
        loadZoomRange()
        setZoom(1f.coerceIn(zoomRange.min, zoomRange.max))
        val svc = RecorderService.active
        if (svc != null && svc.cameraBusy) svc.applyRecordingSettings() else closePreviewCam() // reopens on the next tick
        showInfo()
    }

    private fun loadZoomRange() {
        zoomRange = runCatching { CameraTuning.zoomRange(this, Prefs.frontCamera(this)) }.getOrDefault(ZoomRange(1f, 1f))
        zoom = zoomRange.clamp(Prefs.zoom(this))
        zoomSlider.progress = zoomRange.toSlider(zoom, SLIDER_STEPS)
        val canZoom = zoomRange.max > zoomRange.min
        zoomSlider.visibility = if (canZoom) View.VISIBLE else View.GONE
        zoomLabel.visibility = zoomSlider.visibility
        zoomLabel.text = getString(R.string.zoom_label, zoom)
    }

    private fun setZoom(ratio: Float, fromSlider: Boolean = false) {
        zoom = zoomRange.clamp(ratio)
        Prefs.setZoom(this, zoom)
        zoomLabel.text = getString(R.string.zoom_label, zoom)
        if (!fromSlider) zoomSlider.progress = zoomRange.toSlider(zoom, SLIDER_STEPS)
        val svc = RecorderService.active
        if (svc != null && svc.cameraBusy) svc.setZoom(zoom) else previewCam?.setZoom(zoom)
    }

    /** The folder of saved clips in the Files app; if this phone can't open a folder, its video gallery. */
    private fun openClips() {
        val folder = Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADCIM%2F${ClipStore.FOLDER}")
        val tries = listOf(
            Intent(Intent.ACTION_VIEW).setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR),
            Intent(Intent.ACTION_VIEW, MediaStore.Video.Media.EXTERNAL_CONTENT_URI),
        )
        for (i in tries) {
            // No grant flags: Testigo doesn't own these URIs, and asking to grant one is a SecurityException (crash
            // seen on Pixel 8a). Any refusal falls through to the next way.
            try { startActivity(i); return } catch (_: Exception) {}
        }
        Toast.makeText(this, getString(R.string.clips_where, "DCIM/${ClipStore.FOLDER}"), Toast.LENGTH_LONG).show()
    }

    // --- layout ---

    private fun buildUi(): View {
        val dp = resources.displayMetrics.density
        val screenH = resources.displayMetrics.heightPixels
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { setZoom(zoom * d.scaleFactor); return true }
        })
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
                    closePreviewCam()
                    // Take the preview out of the camera session before the surface dies; recording carries on.
                    service?.setPreview(null)
                    previewSurface?.release()
                    previewSurface = null
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
            setOnTouchListener { v, e -> pinch.onTouchEvent(e); if (e.action == MotionEvent.ACTION_UP) v.performClick(); true }
        }
        val width = resources.displayMetrics.widthPixels
        root.addView(preview, FrameLayout.LayoutParams(width, width * 16 / 9, Gravity.TOP))
        demoBackground(width, width * 16 / 9)?.let { root.addView(it, FrameLayout.LayoutParams(width, width * 16 / 9, Gravity.TOP)) }

        idleTint = View(this).apply { setBackgroundColor(YELLOW_IDLE); visibility = View.GONE }
        root.addView(idleTint, FrameLayout.LayoutParams(-1, -1))
        idleLabel = TextView(this).apply {
            text = getString(R.string.not_recording)
            setTextColor(Color.BLACK); textSize = 44f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            visibility = View.GONE
        }
        root.addView(idleLabel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { bottomMargin = (120 * dp).toInt() })

        // Top band, a fifth of the screen.
        topBand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            setPadding((12 * dp).toInt(), (28 * dp).toInt(), (12 * dp).toInt(), (10 * dp).toInt())
            setBackgroundColor(YELLOW_REC)
        }
        recTitle = TextView(this).apply {
            val t = SpannableString(getString(R.string.rec_banner))
            t.setSpan(ForegroundColorSpan(Color.rgb(230, 20, 30)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) // the dot
            text = t
            setTextColor(Color.BLACK); textSize = 30f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        }
        topBand.addView(recTitle, LinearLayout.LayoutParams(-1, 0, 1f))
        val info = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val infoText = { size: Float ->
            TextView(this).apply {
                setTextColor(Color.WHITE); textSize = size; typeface = Typeface.DEFAULT_BOLD
                setShadowLayer(5f, 0f, 0f, Color.BLACK)
            }
        }
        clock = infoText(16f)
        info.addView(clock, LinearLayout.LayoutParams(0, -2, 1f))
        val chipBg = { GradientDrawable().apply { cornerRadius = 16 * dp; setColor(Color.argb(150, 0, 0, 0)) } }
        qualityChip = infoText(15f).apply {
            background = chipBg(); setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener { showQualityMenu() }
        }
        info.addView(qualityChip, LinearLayout.LayoutParams(-2, -2))
        diskText = infoText(14f).apply { setPadding((8 * dp).toInt(), 0, (8 * dp).toInt(), 0) }
        info.addView(diskText, LinearLayout.LayoutParams(-2, -2))
        flipButton = infoText(15f).apply {
            background = chipBg(); setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            setOnClickListener { flipCamera() }
            visibility = if (runCatching { CameraTuning.hasFrontCamera(this@MainActivity) }.getOrDefault(false)) View.VISIBLE else View.GONE
        }
        info.addView(flipButton, LinearLayout.LayoutParams(-2, -2))
        topBand.addView(info, LinearLayout.LayoutParams(-1, -2))
        root.addView(topBand, FrameLayout.LayoutParams(-1, screenH / 5, Gravity.TOP))

        // Zoom slider: a SeekBar turned upright on the right edge (the platform has no vertical one).
        val sliderLen = (screenH * 0.36f).toInt()
        val sliderThick = (44 * dp).toInt()
        zoomSlider = SeekBar(this).apply {
            max = SLIDER_STEPS
            rotation = 270f
            translationX = (sliderLen - sliderThick) / 2f - 4 * dp
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, p: Int, fromUser: Boolean) {
                    if (fromUser) setZoom(zoomRange.fromSlider(p, SLIDER_STEPS), fromSlider = true)
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }
        root.addView(zoomSlider, FrameLayout.LayoutParams(sliderLen, sliderThick, Gravity.END or Gravity.CENTER_VERTICAL))
        zoomLabel = infoText(14f).apply { gravity = Gravity.CENTER }
        root.addView(zoomLabel, FrameLayout.LayoutParams(sliderThick + (16 * dp).toInt(), -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
            topMargin = sliderLen / 2 + (22 * dp).toInt()
        })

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

        idleButtons = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE
        }
        val pill = { fill: Int -> GradientDrawable().apply { cornerRadius = 40 * dp; setColor(fill) } }
        idleButtons.addView(Button(this).apply {
            text = getString(R.string.start_recording)
            textSize = 20f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            background = pill(Color.rgb(220, 30, 40))
            setOnClickListener { startRecording() }
        }, LinearLayout.LayoutParams((260 * dp).toInt(), (64 * dp).toInt()).apply { topMargin = (12 * dp).toInt() })
        idleButtons.addView(Button(this).apply {
            text = getString(R.string.my_clips)
            textSize = 18f; setTextColor(Color.BLACK); typeface = Typeface.DEFAULT_BOLD
            background = pill(Color.WHITE)
            setOnClickListener { openClips() }
        }, LinearLayout.LayoutParams((260 * dp).toInt(), (56 * dp).toInt()).apply { topMargin = (12 * dp).toInt(); bottomMargin = (16 * dp).toInt() })
        bottom.addView(idleButtons, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        Prefs.BUFFER_CHOICES.forEach { m ->
            val b = Button(this).apply {
                text = getString(R.string.minutes_short, m)
                setTextColor(Color.WHITE); background = null; textSize = 15f
                setOnClickListener {
                    val svc = RecorderService.active
                    if (svc != null) svc.setBufferMinutes(m) else Prefs.setBufferMinutes(this@MainActivity, m)
                    bufferButtons.forEach { (k, v) -> v.alpha = if (k == m) 1f else 0.45f }
                }
            }
            bufferButtons[m] = b
            row.addView(b, LinearLayout.LayoutParams(-2, -2))
        }
        stopButton = Button(this).apply {
            text = getString(R.string.stop)
            setTextColor(Color.rgb(255, 120, 120)); background = null; textSize = 15f
            setOnClickListener {
                startingSinceMs = 0L
                startService(Intent(this@MainActivity, RecorderService::class.java).setAction(RecorderService.ACTION_STOP))
            }
        }
        row.addView(stopButton, LinearLayout.LayoutParams(-2, -2))
        bottom.addView(row, LinearLayout.LayoutParams(-1, -2))

        root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        return root
    }

    /**
     * Store screenshots only: in a debug build started with `--ez demo_background true`, cover the camera view with
     * files/demo-background.jpg (put there by tools/store-screenshots.sh), cropped at `demo_focus` (0 = left edge,
     * 1 = right edge). Recording still runs underneath; release builds never take this path.
     */
    private fun demoBackground(w: Int, h: Int): View? {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        if (intent?.getBooleanExtra("demo_background", false) != true) return null
        val bmp = android.graphics.BitmapFactory.decodeFile(java.io.File(filesDir, "demo-background.jpg").path) ?: return null
        val focus = intent.getFloatExtra("demo_focus", 0.5f).coerceIn(0f, 1f)
        val scale = maxOf(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
        val m = android.graphics.Matrix().apply {
            setScale(scale, scale)
            postTranslate((w - bmp.width * scale) * focus, (h - bmp.height * scale) / 2f)
        }
        return android.widget.ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = android.widget.ImageView.ScaleType.MATRIX
            imageMatrix = m
        }
    }

    companion object {
        private const val SLIDER_STEPS = 1000
        // One yellow for both states: strong when stopped, faint behind the REC band.
        private val YELLOW_IDLE = Color.argb(170, 255, 205, 0)
        private val YELLOW_REC = Color.argb(70, 255, 205, 0)
    }
}
