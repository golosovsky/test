package dev.crops

import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The part of the picture that is kept, as shares of the upright picture: so it holds for the original, for a smaller copy, and for the
 * preview alike. Android-free; FFmpeg's `crop` filter does the work ([filter]), [CropView] is the frame a finger drags.
 */
data class Crop(val x: Double, val y: Double, val w: Double, val h: Double) {

    /** This crop of a picture that was itself cropped to [outer]: the same place in the picture before that. */
    fun within(outer: Crop?) = if (outer == null) this else Crop(outer.x + x * outer.w, outer.y + y * outer.h, w * outer.w, h * outer.h)

    /** In whole pixels of an upright picture of [width] x [height]: x, y, width, height. All even by default, as video's 4:2:0 colour needs. */
    fun pixels(width: Int, height: Int, step: Int = 2): IntArray {
        fun snap(v: Double) = (v / step).roundToInt() * step
        val left = snap(x * width).coerceIn(0, maxOf(0, width - step)); val top = snap(y * height).coerceIn(0, maxOf(0, height - step))
        return intArrayOf(left, top, snap(w * width).coerceIn(step, maxOf(step, (width - left) / step * step)), snap(h * height).coerceIn(step, maxOf(step, (height - top) / step * step)))
    }

    /**
     * FFmpeg's filter for a picture stored as [width] x [height] with this [rotation] flag. Frames are cut as they are stored, and the flag
     * stays, so nothing has to be turned: the rectangle is.
     */
    fun filter(width: Int, height: Int, rotation: Int): String {
        val turned = when (rotation) {
            -90, 270 -> Crop(y, 1 - x - w, h, w)
            90, -270 -> Crop(1 - y - h, x, h, w)
            180, -180 -> Crop(1 - x - w, 1 - y - h, w, h)
            else -> this
        }
        return turned.pixels(width, height).let { (l, t, wide, high) -> "crop=$wide:$high:$l:$t" }
    }

    fun json(): JSONObject = JSONObject().put("x", x).put("y", y).put("w", w).put("h", h)

    companion object {
        val ALL = Crop(0.0, 0.0, 1.0, 1.0)
        /** The shapes the frame catches on. */
        val SHAPES = listOf("9:16" to 9 / 16.0, "4:5" to 4 / 5.0, "1:1" to 1.0, "4:3" to 4 / 3.0, "16:9" to 16 / 9.0)
        private const val CATCH = 0.05
        /** The least that can be kept, as a share of the picture's short side. */
        private const val LEAST = 0.2

        fun of(o: JSONObject?): Crop? = o?.run { Crop(getDouble("x"), getDouble("y"), getDouble("w"), getDouble("h")) }
            ?.takeIf { it.x >= 0 && it.y >= 0 && it.w > 0 && it.h > 0 && it.x + it.w < 1.000001 && it.y + it.h < 1.000001 }

        /** The name of [width] x [height]'s shape, if it is one of [SHAPES] (but for the rounding to even pixels). */
        fun shape(width: Int, height: Int) = SHAPES.firstOrNull { abs(it.second * height / width - 1) < 0.01 }?.first

        /**
         * [from] with its [left], [right], [top] and [bottom] sides moved by [dx], [dy] (shares of the picture, [width] x [height]); with none
         * of them, all of it moves. Near one of [SHAPES] it takes that shape. Null when the whole picture is kept.
         */
        fun dragged(from: Crop, left: Boolean, right: Boolean, top: Boolean, bottom: Boolean, dx: Double, dy: Double, width: Int, height: Int,
                    /** One more shape to take: the result's, width by height. */
                    also: Double? = null): Crop? {
            var l = from.x * width; var r = l + from.w * width; var t = from.y * height; var b = t + from.h * height
            val px = dx * width; val py = dy * height; val least = LEAST * minOf(width, height)
            if (!left && !right && !top && !bottom) {
                val mx = px.coerceIn(-l, maxOf(-l, width - r)); val my = py.coerceIn(-t, maxOf(-t, height - b))
                l += mx; r += mx; t += my; b += my
            } else {
                if (left) l = (l + px).coerceIn(0.0, maxOf(0.0, r - least))
                if (right) r = (r + px).coerceIn(minOf(l + least, width.toDouble()), width.toDouble())
                if (top) t = (t + py).coerceIn(0.0, maxOf(0.0, b - least))
                if (bottom) b = (b + py).coerceIn(minOf(t + least, height.toDouble()), height.toDouble())
                val shape = (SHAPES.map { it.second } + listOfNotNull(also)).filter { abs(it * (b - t) / (r - l) - 1) < CATCH }.minByOrNull { abs(it * (b - t) / (r - l) - 1) }
                if (shape != null) {
                    if (top || bottom) {
                        val high = (r - l) / shape
                        if (top) { if (b - high >= 0) t = b - high } else if (t + high <= height) b = t + high
                    } else {
                        val wide = (b - t) * shape
                        if (left) { if (r - wide >= 0) l = r - wide } else if (l + wide <= width) r = l + wide
                    }
                }
            }
            val (x, y, w, h) = Crop(l / width, t / height, (r - l) / width, (b - t) / height).pixels(width, height)
            if (x < 2 && y < 2 && w > width - 4 && h > height - 4) return null
            return Crop(x.toDouble() / width, y.toDouble() / height, w.toDouble() / width, h.toDouble() / height)
        }
    }
}
