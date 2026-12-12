package app.witness.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraChoiceTest {
    private val fhd = VideoSize(1920, 1080)
    private val sizes = listOf(VideoSize(3840, 2160), fhd, VideoSize(1440, 1080), VideoSize(1280, 720), VideoSize(640, 480))
    private val fps60 = listOf(FpsRange(15, 30), FpsRange(30, 30), FpsRange(60, 60))
    private val fast = { _: VideoSize -> 16_666_666L }
    private val yes = { _: VideoSize, _: Int -> true }

    @Test fun picks1080p60WhenEverythingAgrees() {
        val c = chooseVideoConfig(sizes, fps60, fast, yes)
        assertEquals(fhd, c.size); assertEquals(60, c.fps); assertEquals(16_000_000, c.videoBitrate)
    }

    @Test fun fallsBackTo30WithoutAFixed60Range() {
        val c = chooseVideoConfig(sizes, listOf(FpsRange(30, 60), FpsRange(30, 30)), fast, yes)
        assertEquals(30, c.fps); assertEquals(10_000_000, c.videoBitrate)
    }

    @Test fun fallsBackTo30WhenTheSizeCantBeCapturedThatFast() {
        val c = chooseVideoConfig(sizes, fps60, { 33_333_333L }, yes)
        assertEquals(30, c.fps)
    }

    @Test fun fallsBackTo30WhenTheEncoderRefuses() {
        val c = chooseVideoConfig(sizes, fps60, fast, { _, f -> f <= 30 })
        assertEquals(30, c.fps)
    }

    @Test fun neverPicks4k() {
        val c = chooseVideoConfig(listOf(VideoSize(3840, 2160), VideoSize(1280, 720)), fps60, fast, yes)
        assertEquals(VideoSize(1280, 720), c.size); assertEquals(6_000_000, c.videoBitrate)
    }

    @Test fun prefersWidescreenBelow1080() {
        val c = chooseVideoConfig(listOf(VideoSize(1440, 1080), VideoSize(1280, 720)), fps60, fast, yes)
        assertEquals(VideoSize(1280, 720), c.size)
    }

    @Test fun fiveMinuteBufferAt1080p60IsAboutSixHundredMegabytes() {
        val c = chooseVideoConfig(sizes, fps60, fast, yes)
        val mb = bufferBytes(c, 5) / 1_000_000
        assertTrue("got $mb MB", mb in 600..700)
        assertEquals(c.bytesPerSecond * 15, segmentBytes(c))
    }

    @Test fun orientationForBackCamera() {
        assertEquals(90, orientationHint(90, 0))     // portrait
        assertEquals(180, orientationHint(90, 90))   // turned right
        assertEquals(0, orientationHint(90, 270))    // turned left
        assertEquals(270, orientationHint(270, 0, front = true))  // selfie, portrait
        assertEquals(180, orientationHint(270, 90, front = true)) // selfie, turned right
        assertEquals(0, snapDeviceDegrees(-1))
        assertEquals(90, snapDeviceDegrees(100))
        assertEquals(0, snapDeviceDegrees(350))
        assertEquals(270, snapDeviceDegrees(260))
    }

    @Test fun baselineLevelsFitEachDefaultConfig() {
        assertEquals(0x2000, avcLevelFor(VideoConfig(fhd, 60, 16_000_000)))           // 4.2
        assertEquals(0x800, avcLevelFor(VideoConfig(fhd, 30, 10_000_000)))            // 4.0
        assertEquals(0x200, avcLevelFor(VideoConfig(VideoSize(1280, 720), 30, 6_000_000))) // 3.1
        assertEquals(null, avcLevelFor(VideoConfig(VideoSize(7680, 4320), 60, 16_000_000)))
    }

    @Test fun eachQualityGetsItsSizeAndRate() {
        val pick = { q: Quality -> chooseVideoConfig(sizes + VideoSize(640, 360), fps60, fast, yes, q) }
        assertEquals(VideoConfig(fhd, 60, 16_000_000), pick(Quality.P1080_60))
        assertEquals(VideoConfig(fhd, 30, 10_000_000), pick(Quality.P1080_30))
        assertEquals(VideoConfig(VideoSize(1280, 720), 30, 6_000_000), pick(Quality.P720_30))
        assertEquals(VideoConfig(VideoSize(640, 360), 30, 1_500_000), pick(Quality.P360_30))
    }

    @Test fun theMenuDropsQualitiesThePhoneCantTellApart() {
        val no60 = listOf(FpsRange(15, 30), FpsRange(30, 30))
        val opts = qualityOptions { q -> chooseVideoConfig(sizes, no60, fast, yes, q) }
        // No 60 fps: 1080p60 comes out as 1080p30 and is listed once. Nothing fits in 640x360 here, so 360p falls
        // back to the smallest size offered (640x480).
        assertEquals(listOf("1080p30", "720p30"), opts.map { it.second.label() }.take(2))
        assertEquals(opts.size, opts.map { it.second }.toSet().size)
    }

    @Test fun theSizeEstimateFollowsWhatTheEncoderReallyWrites() {
        val c = VideoConfig(fhd, 60, 16_000_000)
        assertEquals(bufferBytes(c, 5) * 3 / 2, bufferBytes(c, 5, 1.5))
    }
}
