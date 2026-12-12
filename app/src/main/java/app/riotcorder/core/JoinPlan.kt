package app.riotcorder.core

/** What the joiner learned about one track of one piece: first and last sample times, in microseconds. */
data class TrackSpan(val firstUs: Long, val lastUs: Long, val frameUs: Long)

/**
 * Timestamp offsets that make pieces play back to back.
 *
 * Each piece may start its clock anywhere (some phones continue the previous file's clock, some restart at 0).
 * Piece i gets offset = end of everything before it - its own earliest sample, so audio and video keep their
 * relative timing inside each piece. A piece ends at its latest sample plus one frame.
 */
fun joinOffsets(pieces: List<List<TrackSpan>>): List<Long> {
    var endUs = 0L
    return pieces.map { tracks ->
        if (tracks.isEmpty()) return@map endUs
        val base = tracks.minOf { it.firstUs }
        val offset = endUs - base
        endUs = offset + tracks.maxOf { it.lastUs + it.frameUs }
        offset
    }
}

/** Keep a track's timestamps strictly increasing after offsetting; muxers reject going back in time. */
fun nextMonotonic(previousUs: Long?, candidateUs: Long): Long =
    if (previousUs != null && candidateUs <= previousUs) previousUs + 1 else candidateUs
