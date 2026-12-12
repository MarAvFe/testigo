package app.testigo

import android.content.Context
import app.testigo.core.Quality

/** Settings: buffer length, recording quality, zoom, and how far this phone's encoder overshoots its bitrate. */
object Prefs {
    val BUFFER_CHOICES = listOf(2, 5, 10, 20)
    private const val DEFAULT_MINUTES = 5

    private fun sp(ctx: Context) = ctx.getSharedPreferences("testigo", Context.MODE_PRIVATE)

    fun bufferMinutes(ctx: Context): Int =
        sp(ctx).getInt("buffer_minutes", DEFAULT_MINUTES).takeIf { it in BUFFER_CHOICES } ?: DEFAULT_MINUTES

    fun setBufferMinutes(ctx: Context, minutes: Int) {
        require(minutes in BUFFER_CHOICES)
        sp(ctx).edit().putInt("buffer_minutes", minutes).apply()
    }

    /** Null until the user picks one: then the best the phone can do (1080p60, else 1080p30). */
    fun quality(ctx: Context): Quality = Quality.fromLabel(sp(ctx).getString("quality", null)) ?: Quality.P1080_60

    fun setQuality(ctx: Context, q: Quality) = sp(ctx).edit().putString("quality", q.label).apply()

    fun frontCamera(ctx: Context): Boolean = sp(ctx).getBoolean("front", false)

    fun setFrontCamera(ctx: Context, front: Boolean) = sp(ctx).edit().putBoolean("front", front).apply()

    fun zoom(ctx: Context): Float = sp(ctx).getFloat("zoom", 1f)

    fun setZoom(ctx: Context, ratio: Float) = sp(ctx).edit().putFloat("zoom", ratio).apply()

    /** Measured bytes / requested bytes, kept so size estimates are right before the first piece of a session. */
    fun overshoot(ctx: Context): Double = sp(ctx).getFloat("overshoot", 1f).toDouble()

    fun setOvershoot(ctx: Context, v: Double) = sp(ctx).edit().putFloat("overshoot", v.toFloat()).apply()
}
