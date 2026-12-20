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

    /** Where the playhead must sit to show [frame]: tile index and fraction across it. Inverse of [frameAt]. */
    fun positionOf(frame: Int): Pair<Int, Float> {
        if (perFrame) return frame to 0.5f
        val t = Export.ms(pts, frame)
        val tile = (t / stepMs).toInt()
        return tile to (t - tile * stepMs).toFloat() / stepMs
    }

    /** Label for a zoom level, e.g. "1 s per tile". */
    fun levelLabel() = if (perFrame) "1 frame" else if (stepMs >= 1000) "${stepMs / 1000} s" else "${stepMs} ms"
}
