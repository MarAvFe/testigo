package app.riotcorder.core

import org.junit.Assert.assertEquals
import org.junit.Test

class JoinPlanTest {
    private val frame = 16_667L

    @Test fun piecesThatRestartAtZeroFollowEachOther() {
        val piece = listOf(TrackSpan(0, 15_000_000 - frame, frame), TrackSpan(0, 14_978_667, 21_333))
        val off = joinOffsets(listOf(piece, piece, piece))
        assertEquals(listOf(0L, 15_000_000L, 30_000_000L), off)
    }

    @Test fun piecesThatContinueTheClockAreShiftedBack() {
        val p1 = listOf(TrackSpan(1_000_000, 16_000_000 - frame, frame))
        val p2 = listOf(TrackSpan(16_000_000, 31_000_000 - frame, frame))
        val off = joinOffsets(listOf(p1, p2))
        assertEquals(-1_000_000L, off[0])
        assertEquals(15_000_000L - 16_000_000L, off[1])
        // p2's first sample lands right after p1's last frame.
        assertEquals(15_000_000L, 16_000_000L + off[1])
    }

    @Test fun audioStartingLaterThanVideoKeepsItsGap() {
        val p = listOf(TrackSpan(0, 1_000_000, frame), TrackSpan(20_000, 1_000_000, 21_333))
        val off = joinOffsets(listOf(p))
        assertEquals(0L, off[0]) // base is the earliest track, so audio stays 20 ms behind video
    }

    @Test fun monotonicGuard() {
        assertEquals(5L, nextMonotonic(null, 5))
        assertEquals(11L, nextMonotonic(10, 10))
        assertEquals(11L, nextMonotonic(10, 3))
        assertEquals(20L, nextMonotonic(10, 20))
    }
}
