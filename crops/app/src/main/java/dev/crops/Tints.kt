package dev.crops

/**
 * The colours of a project of several videos: each video has a hue of its own, and its clips are that hue in other lightnesses. In OKLCH,
 * where lightness can change without the hue shifting; a colour the screen hasn't got loses chroma, for cutting its channels off would bend
 * the hue. TintsTest holds that no tint, nor a lighter or darker one, comes near another video's. Android-free.
 */
object Tints {
    /** 45° apart, neighbours in the row far from each other: blue, red, green, purple, orange, cyan, pink, olive. A ninth video starts over. */
    val HUES = doubleArrayOf(250.0, 25.0, 160.0, 295.0, 70.0, 205.0, 340.0, 115.0)
    private const val GOLDEN = 0.6180339887

    /** Video [file]'s own colour, opaque ARGB: its tab, and the whole of it. */
    fun base(file: Int) = cache.getOrPut(file * 1_000_000L) { oklch(0.72, 0.15, hue(file)) }
    /** The colour of its clip number [id]: by the golden ratio, so they never run out and one after another they always differ. */
    fun of(file: Int, id: Int) = cache.getOrPut(file * 1_000_000L + id) { oklch(0.55 + 0.25 * ((0.5 + id * GOLDEN) % 1), 0.15, hue(file)) }
    private fun hue(file: Int) = HUES[file % HUES.size]
    private val cache = java.util.concurrent.ConcurrentHashMap<Long, Int>()

    /** "A" to "Z", then "AA". */
    fun letter(file: Int): String = (if (file >= 26) letter(file / 26 - 1) else "") + ('A' + file % 26)

    /** Björn Ottosson's OKLab to sRGB, with as much of [chroma] as there is on a screen. */
    private fun oklch(light: Double, chroma: Double, hue: Double): Int {
        fun rgb(c: Double): DoubleArray {
            val a = c * Math.cos(Math.toRadians(hue)); val b = c * Math.sin(Math.toRadians(hue))
            fun cube(x: Double) = x * x * x
            val l = cube(light + 0.3963377774 * a + 0.2158037573 * b); val m = cube(light - 0.1055613458 * a - 0.0638541728 * b); val s = cube(light - 0.0894841775 * a - 1.291485548 * b)
            return doubleArrayOf(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s, -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s, -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s)
        }
        fun there(c: Double) = rgb(c).all { it in -1e-6..1.000001 }
        var lo = 0.0; var hi = chroma
        if (there(hi)) lo = hi else repeat(20) { val mid = (lo + hi) / 2; if (there(mid)) lo = mid else hi = mid }
        fun byte(v: Double) = v.coerceIn(0.0, 1.0).let { Math.round(255 * if (it <= 0.0031308) 12.92 * it else 1.055 * Math.pow(it, 1 / 2.4) - 0.055).toInt() }
        return rgb(lo).fold(0xFF) { all, v -> (all shl 8) or byte(v) }
    }
}
