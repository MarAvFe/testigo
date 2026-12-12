package app.testigo.core

/** One finished piece of the rolling recording. Times are milliseconds on a monotonic clock. */
data class Segment(val file: String, val startMs: Long, val endMs: Long, val tag: String = "") {
    val durationMs: Long get() = endMs - startMs
}

/** A save the user asked for, waiting for the piece that was recording at the tap to finish. */
data class SaveRequest(val id: Int, val pressMs: Long, val segments: List<Segment>)

/**
 * Bookkeeping for the rolling buffer, with no Android or file access so it can be unit-tested.
 *
 * Rules:
 * - A finished piece is kept while it overlaps the window [now - buffer, now]; older ones are handed back for
 *   deletion, unless a pending or running save has pinned them.
 * - A save taken at time T covers every finished piece that overlaps [T - buffer, T], plus the piece being
 *   recorded at T, which becomes available when it finishes (GoPro-HiLight style: recording never stops).
 */
class SegmentLedger(bufferMs: Long) {
    var bufferMs: Long = bufferMs
        set(value) { require(value > 0); field = value }

    private val finished = ArrayDeque<Segment>()
    private val pins = HashMap<String, Int>()
    private var current: Pair<String, Long>? = null
    private var currentTag = "" // the recording format: pieces of different formats can't be joined into one clip
    private class Waiting(val id: Int, val pressMs: Long, val pinned: List<Segment>)
    private val waiting = ArrayList<Waiting>()
    private var nextId = 1

    val finishedSegments: List<Segment> get() = finished.toList()
    val currentFile: String? get() = current?.first
    val pendingCount: Int get() = waiting.size

    /** Recording started (or restarted) on [file] at [startMs]. */
    fun start(file: String, startMs: Long, tag: String = "") {
        check(current == null) { "a piece is already recording" }
        current = file to startMs
        currentTag = tag
    }

    /**
     * The current piece closed at [endMs]. If [nextFile] is given, recording continues on it from [endMs].
     * Returns the saves that became ready, with their pieces pinned until [release] is called.
     */
    fun finish(endMs: Long, nextFile: String?): List<SaveRequest> {
        val (file, startMs) = checkNotNull(current) { "no piece is recording" }
        val seg = Segment(file, startMs, maxOf(endMs, startMs), currentTag)
        finished.addLast(seg)
        current = nextFile?.let { it to endMs }
        // Every waiting save was taken while this piece was recording, so this piece completes all of them.
        val ready = waiting.map { w ->
            pin(seg.file)
            SaveRequest(w.id, w.pressMs, w.pinned + seg)
        }
        waiting.clear()
        return ready
    }

    /**
     * The user tapped save at [pressMs]. Returns the request id; the request comes back from [finish] when the current
     * piece closes. Pieces it needs are pinned right away so pruning can't take them in between.
     */
    fun requestSave(pressMs: Long): Int {
        check(current != null) { "nothing is recording" }
        val pinned = finished.filter { it.endMs > pressMs - bufferMs && it.startMs <= pressMs }
        pinned.forEach { pin(it.file) }
        val id = nextId++
        waiting.add(Waiting(id, pressMs, pinned))
        return id
    }

    /**
     * The piece being recorded is lost (the recorder failed and could not close it). It is forgotten, and saves
     * waiting for it become ready with the pieces they already pinned; saves with nothing to join are dropped.
     */
    fun abandon(): List<SaveRequest> {
        current = null
        val ready = waiting.filter { it.pinned.isNotEmpty() }.map { SaveRequest(it.id, it.pressMs, it.pinned) }
        waiting.clear()
        return ready
    }

    /**
     * Save while nothing is recording (after a stop or a failure): the finished pieces that overlap
     * [pressMs - buffer, pressMs], pinned and ready now, or null if there are none.
     */
    fun saveHeld(pressMs: Long): SaveRequest? {
        check(current == null) { "a piece is recording: use requestSave" }
        val segs = finished.filter { it.endMs > pressMs - bufferMs && it.startMs <= pressMs }
        if (segs.isEmpty()) return null
        segs.forEach { pin(it.file) }
        return SaveRequest(nextId++, pressMs, segs)
    }

    /** A save finished (or failed): its pieces may be pruned again. */
    fun release(request: SaveRequest) = request.segments.forEach { unpin(it.file) }

    /** Pieces to delete now: finished, older than the buffer, and not pinned. They are forgotten by the ledger. */
    fun prune(nowMs: Long): List<Segment> {
        val drop = finished.filter { it.endMs <= nowMs - bufferMs && (pins[it.file] ?: 0) == 0 }
        finished.removeAll(drop.toSet())
        return drop
    }

    /** Seconds of footage held right now, counting the piece being recorded. */
    fun heldMs(nowMs: Long): Long =
        finished.sumOf { it.durationMs } + (current?.let { nowMs - it.second } ?: 0L)

    private fun pin(file: String) { pins[file] = (pins[file] ?: 0) + 1 }

    private fun unpin(file: String) {
        val n = (pins[file] ?: return) - 1
        if (n <= 0) pins.remove(file) else pins[file] = n
    }
}

/** Split a save's pieces where the recording format changed; each run becomes its own clip. */
fun splitByTag(segments: List<Segment>): List<List<Segment>> {
    val runs = ArrayList<MutableList<Segment>>()
    for (seg in segments) {
        if (runs.isEmpty() || runs.last().last().tag != seg.tag) runs.add(mutableListOf(seg)) else runs.last().add(seg)
    }
    return runs
}
