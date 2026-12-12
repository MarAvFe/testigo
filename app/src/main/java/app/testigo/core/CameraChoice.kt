package app.testigo.core

data class VideoSize(val width: Int, val height: Int) {
    val pixels: Int get() = width * height
}

data class FpsRange(val lower: Int, val upper: Int)

data class VideoConfig(val size: VideoSize, val fps: Int, val videoBitrate: Int) {
    /** Bytes per second written to disk, video plus audio. */
    val bytesPerSecond: Long get() = (videoBitrate.toLong() + AUDIO_BITRATE) / 8
}

const val AUDIO_BITRATE = 128_000
const val AUDIO_SAMPLE_RATE = 48_000

/** Never above 1080p: 4K costs storage and heat for no gain in this use. */
private val TARGET = VideoSize(1920, 1080)

/** What the user can pick from the quality menu. The first one the phone can do is the default. */
enum class Quality(val height: Int, val fps: Int, val label: String) {
    P1080_60(1080, 60, "1080p60"),
    P1080_30(1080, 30, "1080p30"),
    P720_30(720, 30, "720p30"),
    P360_30(360, 30, "360p30");

    companion object {
        fun fromLabel(label: String?): Quality? = entries.firstOrNull { it.label == label }
    }
}

// Bitrates close to what phone camera apps use for H.264 at these settings: lower looks smeared when walking.
private const val BITRATE_1080P60 = 16_000_000
private const val BITRATE_1080P30 = 10_000_000
private const val BITRATE_720P = 6_000_000
private const val BITRATE_360P = 1_500_000

/**
 * Pick the recording size and frame rate from what the camera and encoder say they support.
 *
 * - Size: 1920x1080 if offered, else the largest 16:9 size not above it, else the largest size not above it.
 * - 60 fps only when the camera lists a fixed 60-60 range, the size can be captured that fast, and the encoder
 *   accepts that size at 60; otherwise 30.
 */
fun chooseVideoConfig(
    sizes: List<VideoSize>,
    fpsRanges: List<FpsRange>,
    minFrameDurationNs: (VideoSize) -> Long,
    encoderSupports: (VideoSize, Int) -> Boolean,
    wanted: Quality = Quality.P1080_60,
): VideoConfig {
    require(sizes.isNotEmpty()) { "camera offers no recording sizes" }
    val target = VideoSize(wanted.height * 16 / 9, wanted.height)
    val notAbove = sizes.filter { it.width <= target.width && it.height <= target.height }
        .ifEmpty { listOf(sizes.minBy { it.pixels }) }
    val size = notAbove.firstOrNull { it == target }
        ?: notAbove.filter { it.width * 9 == it.height * 16 }.maxByOrNull { it.pixels }
        ?: notAbove.maxBy { it.pixels }
    val sixty = wanted.fps == 60 &&
        fpsRanges.any { it.lower == 60 && it.upper == 60 } &&
        minFrameDurationNs(size) in 1..16_700_000L &&
        encoderSupports(size, 60)
    val fps = if (sixty) 60 else 30
    val bitrate = when {
        size.pixels >= TARGET.pixels && fps == 60 -> BITRATE_1080P60
        size.pixels >= TARGET.pixels -> BITRATE_1080P30
        size.height >= 720 -> BITRATE_720P
        else -> BITRATE_360P
    }
    return VideoConfig(size, fps, bitrate)
}

/** The menu: each quality with the config it really gets, dropping ones that come out the same as one above. */
fun qualityOptions(choose: (Quality) -> VideoConfig): List<Pair<Quality, VideoConfig>> {
    val seen = HashSet<VideoConfig>()
    return Quality.entries.map { it to choose(it) }.filter { (_, cfg) -> seen.add(cfg) }
}

/** A short name for a config as recorded, e.g. "1080p60". */
fun VideoConfig.label(): String = "${size.height}p$fps"


/** Piece length. Short pieces keep a saved clip's tail short; each switch costs nothing with setNextOutputFile. */
const val SEGMENT_SECONDS = 15

fun segmentBytes(config: VideoConfig): Long = config.bytesPerSecond * SEGMENT_SECONDS

/**
 * Disk the buffer occupies at most: the buffer plus one finished piece plus the one recording. [overshoot] is
 * measured bytes / requested bytes from pieces already written: encoders miss the bitrate they are asked for
 * (a Pixel 8a writes ~1.5x in Baseline).
 */
fun bufferBytes(config: VideoConfig, bufferMinutes: Int, overshoot: Double = 1.0): Long =
    (config.bytesPerSecond * (bufferMinutes * 60L + 2 * SEGMENT_SECONDS) * overshoot).toLong()

/**
 * Rotation to write into the video so players show it upright.
 * [deviceDegrees] is how far the phone is turned clockwise from its natural (portrait) position.
 */
fun orientationHint(sensorOrientation: Int, deviceDegrees: Int, front: Boolean = false): Int {
    // A front camera faces the user, so turning the phone turns its picture the other way (Android's
    // SENSOR_ORIENTATION recipe negates the device angle for it).
    val d = if (front) -deviceDegrees else deviceDegrees
    return ((sensorOrientation + d) % 360 + 360) % 360
}

/** Snap an accelerometer-derived angle (0..359, -1 when flat) to 0/90/180/270; flat means portrait. */
fun snapDeviceDegrees(angle: Int): Int = if (angle < 0) 0 else ((angle + 45) / 90 % 4) * 90

/**
 * The lowest H.264 level that holds [config], as a MediaCodecInfo.CodecProfileLevel AVCLevel* value, or null if
 * even 5.2 is too small. Testigo records Baseline profile because Baseline has no B-frames: with B-frames the
 * frame after a piece switch can carry a timestamp before the new piece's first key frame, and the MP4 writer
 * then rejects it (seen on a Pixel 8a: error 0x10000064/-1007 at the first switch).
 */
fun avcLevelFor(config: VideoConfig): Int? {
    val mbW = (config.size.width + 15) / 16
    val mbH = (config.size.height + 15) / 16
    val frameMbs = mbW.toLong() * mbH
    val mbPerSec = frameMbs * config.fps
    return AVC_LEVELS.firstOrNull { frameMbs <= it.maxFrameMbs && mbPerSec <= it.maxMbPerSec && config.videoBitrate <= it.maxBitrate }?.id
}

private class AvcLevel(val id: Int, val maxMbPerSec: Long, val maxFrameMbs: Long, val maxBitrate: Int)

// H.264 Table A-1 limits; ids are MediaCodecInfo.CodecProfileLevel.AVCLevel* (kept here so this file stays pure).
private val AVC_LEVELS = listOf(
    AvcLevel(0x100, 40_500, 1_620, 10_000_000),     // 3.0
    AvcLevel(0x200, 108_000, 3_600, 14_000_000),    // 3.1
    AvcLevel(0x400, 216_000, 5_120, 20_000_000),    // 3.2
    AvcLevel(0x800, 245_760, 8_192, 20_000_000),    // 4.0
    AvcLevel(0x1000, 245_760, 8_192, 50_000_000),   // 4.1
    AvcLevel(0x2000, 522_240, 8_704, 50_000_000),   // 4.2
    AvcLevel(0x4000, 589_824, 22_080, 135_000_000), // 5.0
    AvcLevel(0x8000, 983_040, 36_864, 240_000_000), // 5.1
    AvcLevel(0x10000, 2_073_600, 36_864, 240_000_000), // 5.2
)
