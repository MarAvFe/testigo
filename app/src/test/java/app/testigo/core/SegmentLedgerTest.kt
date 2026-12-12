package app.testigo.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmentLedgerTest {
    private val s = 1000L

    /** Record pieces of [len] seconds back to back from t=0 until [untilSec], names p0, p1, ... */
    private fun recorded(ledger: SegmentLedger, len: Int, untilSec: Int): Int {
        var i = 0
        ledger.start("p0", 0)
        var t = len
        while (t <= untilSec) {
            ledger.finish(t * s, "p${i + 1}")
            i++; t += len
        }
        return i // number of finished pieces
    }

    @Test fun prunesPiecesOlderThanTheBufferButKeepsCoverage() {
        val l = SegmentLedger(60 * s)
        recorded(l, 15, 300) // 20 pieces finished, p20 recording since 300 s
        val dropped = l.prune(300 * s)
        // Window [240, 300]: pieces ending after 240 stay (240-255 .. 285-300 = 4 pieces).
        assertEquals(16, dropped.size)
        assertEquals(listOf("p16", "p17", "p18", "p19"), l.finishedSegments.map { it.file })
        assertTrue(l.finishedSegments.first().startMs <= 240 * s)
    }

    @Test fun saveCoversBufferBeforeTapAndThePieceRecordingAtTheTap() {
        val l = SegmentLedger(60 * s)
        recorded(l, 15, 300)
        l.prune(300 * s)
        val id = l.requestSave(310 * s) // 10 s into p20
        assertEquals(1, l.pendingCount)
        val ready = l.finish(315 * s, "p21")
        assertEquals(1, ready.size)
        val r = ready.single()
        assertEquals(id, r.id)
        // Window [250, 310]: p16 (240-255) .. p19 (285-300), plus p20 (300-315).
        assertEquals(listOf("p16", "p17", "p18", "p19", "p20"), r.segments.map { it.file })
        assertTrue(r.segments.first().startMs <= 250 * s)
        assertEquals(0, l.pendingCount)
    }

    @Test fun pinnedPiecesSurvivePruningUntilReleased() {
        val l = SegmentLedger(60 * s)
        recorded(l, 15, 300)
        l.prune(300 * s)
        l.requestSave(310 * s)
        val r = l.finish(315 * s, "p21").single()
        // Much later, without release, the saved pieces must still be there.
        l.finish(330 * s, "p22"); l.finish(345 * s, "p23"); l.finish(360 * s, "p24"); l.finish(375 * s, "p25")
        val dropped = l.prune(400 * s).map { it.file }
        assertTrue("pinned pieces kept: $dropped", r.segments.none { it.file in dropped })
        l.release(r)
        val after = l.prune(400 * s).map { it.file }
        assertEquals(listOf("p16", "p17", "p18", "p19", "p20"), after)
    }

    @Test fun pressBeforePruneStillPinsThenFinishDoesNotUnpinOthers() {
        val l = SegmentLedger(30 * s)
        recorded(l, 15, 60) // p0..p3 finished, p4 recording
        l.requestSave(65 * s)
        val r1 = l.finish(75 * s, "p5").single()
        l.requestSave(80 * s)
        val r2 = l.finish(90 * s, "p6").single()
        assertEquals(listOf("p2", "p3", "p4"), r1.segments.map { it.file })
        assertEquals(listOf("p3", "p4", "p5"), r2.segments.map { it.file })
        l.release(r1)
        // p3 and p4 are still pinned by r2.
        val dropped = l.prune(200 * s).map { it.file }
        assertTrue("r2 pieces kept: $dropped", listOf("p3", "p4", "p5").none { it in dropped })
        l.release(r2)
        assertTrue(l.prune(200 * s).map { it.file }.containsAll(listOf("p3", "p4", "p5")))
    }

    @Test fun twoTapsInOnePieceGiveTwoClips() {
        val l = SegmentLedger(30 * s)
        recorded(l, 15, 45)
        l.requestSave(50 * s)
        l.requestSave(55 * s)
        val ready = l.finish(60 * s, "p4")
        assertEquals(2, ready.size)
        assertEquals(ready[0].segments.last().file, "p3")
        assertEquals(ready[1].segments.last().file, "p3")
    }

    @Test fun saveRightAfterStartIsJustTheFirstPiece() {
        val l = SegmentLedger(300 * s)
        l.start("p0", 0)
        l.requestSave(3 * s)
        val r = l.finish(15 * s, "p1").single()
        assertEquals(listOf("p0"), r.segments.map { it.file })
    }

    @Test fun stoppingCompletesPendingSaves() {
        val l = SegmentLedger(60 * s)
        l.start("p0", 0)
        l.requestSave(5 * s)
        val r = l.finish(8 * s, null).single()
        assertEquals(8 * s, r.segments.single().endMs)
        assertEquals(null, l.currentFile)
    }

    @Test fun shrinkingTheBufferPrunesMore() {
        val l = SegmentLedger(300 * s)
        recorded(l, 15, 300)
        assertEquals(0, l.prune(300 * s).size)
        l.bufferMs = 60 * s
        assertEquals(16, l.prune(300 * s).size)
    }

    @Test fun heldTimeCountsTheRecordingPiece() {
        val l = SegmentLedger(60 * s)
        recorded(l, 15, 30)
        assertEquals(37 * s, l.heldMs(37 * s))
    }

    @Test fun aLostPieceReleasesWaitingSavesWithWhatTheyPinned() {
        val l = SegmentLedger(60 * s)
        recorded(l, 15, 30) // p0, p1 finished; p2 recording
        l.requestSave(35 * s)
        val ready = l.abandon()
        assertEquals(1, ready.size)
        assertEquals(listOf("p0", "p1"), ready[0].segments.map { it.file })
        assertEquals(null, l.currentFile)
        assertEquals(0, l.pendingCount)
    }

    @Test fun aLostFirstPieceDropsTheSaveThatHasNothing() {
        val l = SegmentLedger(60 * s)
        l.start("p0", 0)
        l.requestSave(5 * s)
        assertTrue(l.abandon().isEmpty())
    }

    @Test fun savingAfterAFailureTakesTheHeldPiecesAtOnceAndPinsThem() {
        val l = SegmentLedger(60 * s)
        recorded(l, 15, 30)
        l.abandon()
        val req = l.saveHeld(40 * s)!!
        assertEquals(listOf("p0", "p1"), req.segments.map { it.file })
        assertTrue(l.prune(500 * s).isEmpty()) // pinned until released
        l.release(req)
        assertEquals(2, l.prune(500 * s).size)
    }

    @Test fun savingWithNothingHeldGivesNothing() {
        assertEquals(null, SegmentLedger(60 * s).saveHeld(10 * s))
    }

    @Test fun piecesCarryTheirFormatAndSavesSplitWhereItChanges() {
        val l = SegmentLedger(60 * s)
        l.start("a0", 0, "1080p60")
        l.finish(15 * s, "a1")
        l.finish(30 * s, null)
        l.start("b0", 31 * s, "720p30")
        l.finish(46 * s, "b1")
        val segs = l.finishedSegments
        assertEquals(listOf("1080p60", "1080p60", "720p30"), segs.map { it.tag })
        assertEquals(listOf(listOf("a0", "a1"), listOf("b0")), splitByTag(segs).map { run -> run.map { it.file } })
    }
}
