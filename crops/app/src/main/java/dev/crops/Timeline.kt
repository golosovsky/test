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

        /** µs of video per 56 dp at zoom [z], anywhere between the levels: equal turns of the ring zoom by equal ratios. */
        fun tileUs(z: Float, frameUs: Long): Double {
            fun us(l: Int) = if (LEVELS[l] == 0L) frameUs.toDouble() else LEVELS[l] * 1000.0
            val lo = z.toInt().coerceIn(0, LEVELS.lastIndex - 1)
            return us(lo) * Math.pow(us(lo + 1) / us(lo), (z - lo).toDouble())
        }

        /** The zoom that shows [us] of video per 56 dp: the inverse of [tileUs], within the ring's ends. */
        fun zoomFor(us: Double, frameUs: Long): Float {
            var lo = 0f; var hi = LEVELS.lastIndex.toFloat()
            repeat(24) { val mid = (lo + hi) / 2; if (tileUs(mid, frameUs) > us) lo = mid else hi = mid }
            return hi
        }
    }

    /** The last frame's number. */
    val last get() = pts.lastIndex
    var level = DEFAULT_LEVEL
        private set
    val stepMs get() = LEVELS[level]
    val perFrame get() = stepMs == 0L
    val canZoomIn get() = level < LEVELS.lastIndex
    val canZoomOut get() = level > 0

    fun zoom(delta: Int): Boolean {
        val next = (level + delta).coerceIn(0, LEVELS.lastIndex)
        if (next == level) return false
        level = next; zoom = next.toFloat()
        return true
    }

    /** Continuous zoom: [level] is the nearest one, and its tiles stretch or shrink by [tileScale] in between. */
    var zoom = DEFAULT_LEVEL.toFloat()
        private set
    val tileScale get() = if (pts.isEmpty()) 1.0 else Export.frameUs(pts).let { tileUs(level.toFloat(), it) / tileUs(zoom, it) }

    /** Returns whether the tiles now stand for another stretch of time. */
    fun zoomTo(z: Float): Boolean {
        zoom = z.coerceIn(0f, LEVELS.lastIndex.toFloat())
        val was = level
        level = Math.round(zoom)
        return level != was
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

    /** Label for a zoom level, e.g. "1 s per tile" (log lines and the status line). */
    fun levelLabel() = if (perFrame) "1 frame" else if (stepMs >= 1000) "${stepMs / 1000} s" else "${stepMs} ms"
}

/**
 * The time ruler along the strip, like an editor's: labelled major ticks and small minor ticks, spaced for the zoom
 * level so labels never crowd. Zoomed out it counts minutes, then seconds, then tenths and milliseconds; at one tile
 * per frame every frame gets a tick. Android-free (RulerTest); the activity only draws it.
 */
object Ruler {
    /** Label spacings (ms) with how many minor ticks divide each. */
    private val STEPS = longArrayOf(10, 20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000, 15_000, 30_000,
        60_000, 120_000, 300_000, 600_000, 900_000, 1_800_000, 3_600_000)
    private val MINOR = intArrayOf(5, 4, 5, 5, 4, 5, 5, 4, 5, 5, 3, 6, 6, 4, 5, 5, 3, 6, 6)

    /** Frame spacings for labels at one tile per frame. */
    private val FRAME_STEPS = intArrayOf(1, 2, 5, 10, 15, 30, 60, 120, 300)

    /** The smallest spacing (ms) whose labels are at least [minPx] apart at [msPerPx]. */
    fun majorMs(msPerPx: Double, minPx: Float): Long = STEPS.firstOrNull { it / msPerPx >= minPx } ?: STEPS.last()

    fun minorMs(majorMs: Long): Long = STEPS.indexOf(majorMs).let { if (it < 0) majorMs else majorMs / MINOR[it] }

    /** At one tile per frame: label every this many frames so labels are at least [minPx] apart. */
    fun framesPerLabel(tilePx: Float, minPx: Float): Int = FRAME_STEPS.firstOrNull { it * tilePx >= minPx } ?: FRAME_STEPS.last()

    /**
     * "1:30", "0:05", "0:01.5", "0:01.25", "0:01.033": minutes and seconds, plus only the decimals the spacing needs
     * ([decimals] 0..3). Hours appear past 59:59.
     */
    fun label(ms: Long, decimals: Int): String {
        val t = ms.coerceAtLeast(0)
        val s = t / 1000; val h = s / 3600; val m = (s / 60) % 60; val sec = s % 60
        val head = if (h > 0) "%d:%02d:%02d".format(java.util.Locale.US, h, m, sec) else "%d:%02d".format(java.util.Locale.US, m, sec)
        if (decimals <= 0) return head
        val frac = "%03d".format(java.util.Locale.US, t % 1000).take(decimals.coerceAtMost(3))
        return "$head.$frac"
    }

    /** Decimals a label needs at spacing [majorMs]: none for whole seconds, 1 for tenths, 2 for hundredths, else 3. */
    fun decimals(majorMs: Long) = when { majorMs % 1000 == 0L -> 0; majorMs % 100 == 0L -> 1; majorMs % 10 == 0L -> 2; else -> 3 }
}
