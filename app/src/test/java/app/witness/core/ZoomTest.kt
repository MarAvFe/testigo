package app.witness.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ZoomTest {
    private val pixel = ZoomRange(0.5f, 8f)

    @Test fun sliderEndsAreTheRangeEnds() {
        assertEquals(0.5f, pixel.fromSlider(0, 1000), 1e-4f)
        assertEquals(8f, pixel.fromSlider(1000, 1000), 1e-3f)
    }

    @Test fun sliderRoundTripsAndOneXSitsWhereTheLogScaleSaysSo() {
        val pos = pixel.toSlider(1f, 1000)
        assertEquals(250, pos) // 0.5 -> 8 is four doublings; 1x is the first
        assertEquals(1f, pixel.fromSlider(pos, 1000), 0.01f)
    }

    @Test fun ratiosOutsideTheRangeAreClamped() {
        assertEquals(0.5f, pixel.clamp(0.1f))
        assertEquals(1000, pixel.toSlider(50f, 1000))
    }

    @Test fun aCameraWithoutZoomStaysPut() {
        val none = ZoomRange(1f, 1f)
        assertEquals(1f, none.fromSlider(700, 1000))
        assertEquals(0, none.toSlider(3f, 1000))
    }

    @Test fun cropIsCentredAndNeverWiderThanTheSensor() {
        assertArrayEquals(intArrayOf(1000, 750, 3000, 2250), cropFor(4000, 3000, 2f))
        assertArrayEquals(intArrayOf(0, 0, 4000, 3000), cropFor(4000, 3000, 0.6f))
    }
}
