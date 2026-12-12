package app.testigo.core

import kotlin.math.ln
import kotlin.math.pow

/**
 * Zoom as a ratio of the main lens's view: 1.0 = unzoomed, below 1 = wider (a phone that has an ultra-wide behind
 * the same logical camera switches to it), above 1 = closer.
 */
data class ZoomRange(val min: Float, val max: Float) {
    fun clamp(ratio: Float): Float = ratio.coerceIn(min, max)

    /** Slider position 0..[steps] to ratio, on a log scale so each step feels the same at 1x and at 8x. */
    fun fromSlider(pos: Int, steps: Int): Float =
        if (max <= min) min else (min * (max / min).toDouble().pow(pos.toDouble() / steps)).toFloat()

    fun toSlider(ratio: Float, steps: Int): Int =
        if (max <= min) 0 else (ln(clamp(ratio) / min.toDouble()) / ln(max / min.toDouble()) * steps).toInt()
}

/**
 * For phones before Android 11 (no zoom ratio): the crop of the sensor's active area for [ratio], centred, as
 * left, top, right, bottom. Ratios under 1 can't widen a crop, so they give the full area.
 */
fun cropFor(activeWidth: Int, activeHeight: Int, ratio: Float): IntArray {
    val r = ratio.coerceAtLeast(1f)
    val w = (activeWidth / r).toInt()
    val h = (activeHeight / r).toInt()
    val left = (activeWidth - w) / 2
    val top = (activeHeight - h) / 2
    return intArrayOf(left, top, left + w, top + h)
}
