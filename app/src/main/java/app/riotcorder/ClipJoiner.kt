package app.riotcorder

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import app.riotcorder.core.TrackSpan
import app.riotcorder.core.joinOffsets
import app.riotcorder.core.nextMonotonic
import java.io.File
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * Copy the samples of several pieces into one MP4, back to back, without re-encoding. All pieces come from one
 * MediaRecorder session, so their codec settings match and the first piece's track formats describe them all.
 */
object ClipJoiner {
    private const val MIN_BUFFER = 4 * 1024 * 1024 // a 1080p key frame at 16 Mbps is well under this

    fun join(pieces: List<File>, out: FileDescriptor) {
        require(pieces.isNotEmpty())
        val offsets = joinOffsets(pieces.map { spans(it) })
        val muxer = MediaMuxer(out, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            val outTrack = HashMap<String, Int>() // "video" / "audio" to muxer track
            var bufferSize = MIN_BUFFER
            open(pieces[0]).useExtractor { ex ->
                for (i in 0 until ex.trackCount) {
                    val f = ex.getTrackFormat(i)
                    val kind = kind(f) ?: continue
                    if (kind !in outTrack) outTrack[kind] = muxer.addTrack(f)
                    if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) bufferSize = maxOf(bufferSize, f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                }
            }
            check(outTrack.isNotEmpty()) { "first piece has no audio or video" }
            muxer.setOrientationHint(rotation(pieces[0]))
            muxer.start()

            val buf = ByteBuffer.allocateDirect(bufferSize)
            val info = MediaCodec.BufferInfo()
            val last = HashMap<Int, Long>()
            pieces.forEachIndexed { idx, piece ->
                open(piece).useExtractor { ex ->
                    val map = HashMap<Int, Int>() // extractor track to muxer track
                    for (i in 0 until ex.trackCount) {
                        val target = kind(ex.getTrackFormat(i))?.let { outTrack[it] } ?: continue
                        map[i] = target
                        ex.selectTrack(i)
                    }
                    while (true) {
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) break
                        val target = map[ex.sampleTrackIndex]
                        if (target != null) {
                            val pts = nextMonotonic(last[target], ex.sampleTime + offsets[idx])
                            last[target] = pts
                            val flags = if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            info.set(0, size, pts, flags)
                            muxer.writeSampleData(target, buf, info)
                        }
                        ex.advance()
                    }
                }
            }
            muxer.stop()
        } finally {
            muxer.release()
        }
    }

    /** First and last sample time of each audio/video track; the recorder may still be closing the file, so retry. */
    private fun spans(piece: File): List<TrackSpan> = open(piece).useExtractor { ex ->
        (0 until ex.trackCount).mapNotNull { i ->
            val f = ex.getTrackFormat(i)
            val kind = kind(f) ?: return@mapNotNull null
            ex.selectTrack(i)
            val first = ex.sampleTime
            var lastUs = first
            while (ex.advance()) lastUs = ex.sampleTime
            ex.unselectTrack(i)
            ex.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            if (first < 0) null else TrackSpan(first, lastUs, frameUs(kind, f))
        }
    }

    private fun frameUs(kind: String, f: MediaFormat): Long = when (kind) {
        "video" -> 1_000_000L / (if (f.containsKey(MediaFormat.KEY_FRAME_RATE)) f.getInteger(MediaFormat.KEY_FRAME_RATE).coerceAtLeast(1) else 30)
        else -> 1024L * 1_000_000L / (if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) f.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 48_000)
    }

    private fun kind(f: MediaFormat): String? {
        val mime = f.getString(MediaFormat.KEY_MIME) ?: return null
        return when {
            mime.startsWith("video/") -> "video"
            mime.startsWith("audio/") -> "audio"
            else -> null
        }
    }

    private fun rotation(piece: File): Int = MediaMetadataRetriever().run {
        try {
            setDataSource(piece.path)
            extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        } finally { release() }
    }

    /** The recorder finishes writing a piece's index just after switching; give it a moment if it isn't readable yet. */
    private fun open(piece: File): MediaExtractor {
        var lastError: Exception? = null
        repeat(10) {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(piece.path)
                if (ex.trackCount > 0) return ex
            } catch (e: Exception) { lastError = e }
            ex.release()
            Thread.sleep(500)
        }
        throw IllegalStateException("piece ${piece.name} is not readable", lastError)
    }

    private inline fun <T> MediaExtractor.useExtractor(block: (MediaExtractor) -> T): T =
        try { block(this) } finally { release() }
}
