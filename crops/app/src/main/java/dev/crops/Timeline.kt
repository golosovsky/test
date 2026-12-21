package dev.crops

/**
 * Android-free scrub strip model. The strip is a row of equal-width tiles under a fixed centre playhead
 * (like Samsung Gallery). Each zoom level sets how much video one tile covers: from a minute down to a
 * single frame, so the same thumb swipe moves minutes, seconds or individual frames.
 */
class Timeline(private val pts: LongArray) {

    companion object {
        /** ms per tile, widest to finest. 0 = one tile per frame. */
        val LEVELS = longArrayOf(60_000, 30_000, 10_000, 5_000, 2_000, 1_000, 500, 250, 100, 0)
        const val DEFAULT_LEVEL = 5

        /** Short name of a zoom level, e.g. "1 min", "500 ms", "frame". */
        fun label(level: Int) = LEVELS[level].let { when { it == 0L -> "frame"; it >= 60_000 -> "${it / 60_000} min"; it >= 1_000 -> "${it / 1_000} s"; else -> "$it ms" } }
    }

    var level = DEFAULT_LEVEL
        private set
    val stepMs get() = LEVELS[level]
    val perFrame get() = stepMs == 0L
    val canZoomIn get() = level < LEVELS.lastIndex
    val canZoomOut get() = level > 0

    fun zoom(delta: Int): Boolean {
        val next = (level + delta).coerceIn(0, LEVELS.lastIndex)
        if (next == level) return false
        level = next
        return true
    }

    fun zoomTo(target: Int) = zoom(target - level)

    val tileCount get() = when {
        pts.isEmpty() -> 0
        perFrame -> pts.size
        else -> (Export.ms(pts, pts.lastIndex) / stepMs + 1).toInt()
    }

    fun firstFrame(tile: Int) = if (perFrame) tile else Export.firstFrameFrom(pts, tile * stepMs)

    fun lastFrame(tile: Int) = when {
        perFrame -> tile
        tile + 1 >= tileCount -> pts.lastIndex
        else -> (firstFrame(tile + 1) - 1).coerceAtLeast(firstFrame(tile))
    }

    /** Frame under the playhead when it sits [fraction] (0..1) of the way across [tile]. */
    fun frameAt(tile: Int, fraction: Float): Int =
        if (perFrame) tile.coerceIn(0, pts.lastIndex)
        else Export.frameAt(pts, tile * stepMs + Math.round(fraction.coerceIn(0f, 1f).toDouble() * stepMs))

    /** Video time (ms) at [fraction] (0..1) of the way across [tile]: the strip's x axis as time, for the waveform. */
    fun msAt(tile: Int, fraction: Float): Double =
        if (perFrame) pts[tile.coerceIn(0, pts.lastIndex)] / 1000.0 + fraction * Export.frameUs(pts) / 1000.0
        else (tile + fraction.toDouble()) * stepMs

    /** Inverse of [msAt]: the strip position (tile + fraction) of video time [ms], so drawings can be pinned to time. */
    fun posAtMs(ms: Double): Double =
        if (!perFrame) ms / stepMs
        else {
            val f = (Export.countBelow(pts, (ms * 1000).toLong() + 1) - 1).coerceIn(0, pts.lastIndex)
            f + ((ms - pts[f] / 1000.0) / (Export.frameUs(pts) / 1000.0)).coerceIn(0.0, 0.999)
        }

    /** Where the playhead must sit to show [frame]: tile index and fraction across it. Inverse of [frameAt]. */
    fun positionOf(frame: Int): Pair<Int, Float> = if (perFrame) frame to 0.5f else at(Export.ms(pts, frame))

    /**
     * Left edge of [frame] on the strip; frame f spans edge(f)..edge(f + 1), and f = pts.size is the end
     * of the video. Zoomed out, edge(f) is exactly where the playhead sits on f, so a mark starts at the
     * white line; at one frame per tile it is the tile's left side.
     */
    fun edge(frame: Int): Pair<Int, Float> = when {
        perFrame -> frame to 0f
        frame < pts.size -> at(Export.ms(pts, frame))
        else -> at((pts.last() + Export.frameUs(pts)) / 1000)
    }

    private fun at(ms: Long): Pair<Int, Float> {
        val tile = (ms / stepMs).toInt()
        return tile to (ms - tile * stepMs).toFloat() / stepMs
    }

    /** Label for a zoom level, e.g. "1 s per tile". */
    fun levelLabel() = if (perFrame) "1 frame" else if (stepMs >= 1000) "${stepMs / 1000} s" else "${stepMs} ms"
}
