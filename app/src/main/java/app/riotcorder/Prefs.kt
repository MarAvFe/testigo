package app.riotcorder

import android.content.Context

/** The one setting: how many minutes the buffer holds. */
object Prefs {
    val BUFFER_CHOICES = listOf(2, 5, 10, 20)
    private const val DEFAULT_MINUTES = 5

    fun bufferMinutes(ctx: Context): Int =
        ctx.getSharedPreferences("riotcorder", Context.MODE_PRIVATE)
            .getInt("buffer_minutes", DEFAULT_MINUTES)
            .takeIf { it in BUFFER_CHOICES } ?: DEFAULT_MINUTES

    fun setBufferMinutes(ctx: Context, minutes: Int) {
        require(minutes in BUFFER_CHOICES)
        ctx.getSharedPreferences("riotcorder", Context.MODE_PRIVATE).edit().putInt("buffer_minutes", minutes).apply()
    }
}
