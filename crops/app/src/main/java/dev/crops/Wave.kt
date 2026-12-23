package dev.crops

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The audio track's envelope, like an editor's audio lane: the loudest sample of every millisecond on a
 * decibel scale (0 = -54 dBFS or quieter, 255 = full scale), so quiet phone recordings still show their
 * shape; plus coarser copies (each the max of 4 entries of the one before), so any range at any zoom level
 * is answered exactly from at most ~6 entries per level. Android-free; FFmpeg supplies the samples
 * ([Export.waveArgs]).
 */
class Wave(private val levels: List<ByteArray>) {
    /** Milliseconds of audio. */
    val lengthMs get() = levels[0].size

    /** The loudest moment of the whole track: the lane is drawn relative to it, so quiet recordings fill it too. */
    val loudest = levels.last().maxOfOrNull { it.toInt() and 0xFF }?.coerceAtLeast(1) ?: 1

    /** Loudest point in the milliseconds touched by [fromMs]..[toMs], 0..255: ragged ends from finer levels, the middle from coarser ones. */
    fun peak(fromMs: Double, toMs: Double): Int {
        var lo = fromMs.toInt().coerceAtLeast(0)
        var hi = (kotlin.math.ceil(toMs).toInt() - 1).coerceAtLeast(lo).coerceAtMost(lengthMs - 1)
        var m = 0
        for ((k, l) in levels.withIndex()) {
            fun take(i: Int) { m = maxOf(m, l[i].toInt() and 0xFF) }
            if (k == levels.lastIndex) { for (i in lo..hi) take(i); break }
            while (lo <= hi && lo % 4 != 0) take(lo++)
            while (lo <= hi && hi % 4 != 3) take(hi--)
            if (lo > hi) break
            lo /= 4; hi /= 4
        }
        return m
    }

    companion object {
        /** Read FFmpeg's 16-bit little-endian mono PCM at [rate] Hz. */
        fun read(input: InputStream, rate: Int = Export.WAVE_RATE): Wave {
            val perMs = rate / 1000
            val data = DataInputStream(input.buffered(1 shl 16))
            val ms = java.io.ByteArrayOutputStream()
            val buf = ByteArray(perMs * 2)
            while (true) {
                try { data.readFully(buf) } catch (_: EOFException) { break }
                var m = 0
                for (i in 0 until perMs) m = maxOf(m, abs(((buf[2 * i + 1].toInt() shl 8) or (buf[2 * i].toInt() and 0xFF)).toShort().toInt()))
                ms.write(if (m == 0) 0 else (255 * (1 + 20 * kotlin.math.log10(m / 32768.0) / 54)).roundToInt().coerceIn(0, 255))
            }
            val levels = mutableListOf(ms.toByteArray())
            while (levels.last().size > 4) {
                val p = levels.last()
                levels += ByteArray((p.size + 3) / 4) { i -> (i * 4 until minOf(p.size, i * 4 + 4)).maxOf { p[it].toInt() and 0xFF }.toByte() }
            }
            return Wave(levels)
        }
    }
}

/**
 * Perceived loudness over time, for the "area" audio lane: FFmpeg's EBU R128 momentary loudness
 * ([Export.loudnessArgs]), one value per 100 ms, each placed at the middle of the 400 ms it measures.
 */
class Loudness(val ms: DoubleArray, val lufs: FloatArray) {
    /** The loudest moment; the lane is drawn relative to it, like [Wave.loudest]. */
    val loudest = lufs.maxOrNull()?.coerceAtLeast(FLOOR + 1) ?: (FLOOR + 1)

    /** The "events" lane's heights, 0..1 per point ([Events]); computed once, on first use. */
    val events: FloatArray by lazy { Events.of(this) }

    /** The same for a song, which is loud from end to end: no floor to rise above, so its top [SONG_RANGE_LU] fill the height. */
    val song: FloatArray by lazy { FloatArray(lufs.size) { ((lufs[it] - loudest) / SONG_RANGE_LU + 1).coerceIn(0f, 1f) } }

    companion object {
        const val SONG_RANGE_LU = 20f
        /** Quieter than this draws as silence in the plain loudness area. */
        const val FLOOR = -60f
        /** Quieter than this is silence (ebur128 reports -120.7 LUFS before its window fills). A quiet room on this phone lies at -70. */
        const val SILENCE = -80f

        /** ametadata's print format: "frame:N pts:P pts_time:T" then "lavfi.r128.M=V". */
        fun parse(text: String): Loudness {
            val ms = ArrayList<Double>(); val lufs = ArrayList<Float>()
            var t = Double.NaN
            for (line in text.lineSequence()) {
                if (line.startsWith("frame:")) t = line.substringAfter("pts_time:").trim().toDoubleOrNull() ?: Double.NaN
                else if (line.startsWith("lavfi.r128.M=") && !t.isNaN()) {
                    ms += maxOf(0.0, t * 1000 + 100 - 200) // the 400 ms window ends with this 100 ms frame: its middle (not before 0)
                    lufs += (line.substringAfter('=').toFloatOrNull() ?: SILENCE).coerceAtLeast(SILENCE)
                }
            }
            // The last window's middle lies 200 ms before its end: what it measured holds until there, so the line ends with the sound.
            if (ms.isNotEmpty()) { val end = t * 1000 + 100; for (back in doubleArrayOf(100.0, 0.0)) if (end - back > ms.last()) { ms += end - back; lufs += lufs.last() } }
            return Loudness(ms.toDoubleArray(), lufs.toFloatArray())
        }
    }
}

/**
 * The "events" audio lane: where something happens (a word, a laugh, a clap), not how loud the place is.
 * Built from the same EBU R128 points as [Loudness], the way speech detectors and PCEN (per-channel energy normalization) do:
 *  1. Baseline: the local noise floor, a rolling low percentile ([FLOOR_PERCENTILE]) of the loudness over
 *     ±[WINDOW_MS]. A constant hum, wind or traffic sits on it, so it becomes the ground (drawn as nothing).
 *     Being local, it follows the video from a quiet room to a busy street.
 *  2. Gate: only what rises more than [GATE_LU] above that floor counts.
 *  3. Compress: the rise r becomes r² / (r² + [HALF_LU]²): a hum's own restlessness stays on the ground, speech, 5 to 15 LU above it,
 *     takes most of the height, and a bang still stands above a word. Nothing is measured against the loudest moment: one shout can't flatten the talk around it.
 * Scored on speech at known moments in real street, bus and café noise: tools/speechscore.py, results in the README.
 * Cost: one pass when the meter's points arrive (O(n·window), about 2 000 points for 3 minutes), nothing per frame.
 */
object Events {
    const val WINDOW_MS = 5_000.0
    const val FLOOR_PERCENTILE = 0.2
    const val GATE_LU = 2.5f
    const val HALF_LU = 5f
    /** A rise this far above the gate fills the lane. */
    const val FULL_LU = 32f
    private const val TOP = 1 + HALF_LU * HALF_LU / (FULL_LU * FULL_LU)

    /** 0..1 per loudness point: 0 = at the local floor, 1 = [FULL_LU] or more above it. */
    fun of(l: Loudness): FloatArray {
        val n = l.lufs.size
        if (n == 0) return FloatArray(0)
        val height = FloatArray(n)
        val window = FloatArray(n)
        var lo = 0; var hi = 0 // the points within ±WINDOW_MS of point i (ms is sorted)
        for (i in 0 until n) {
            while (l.ms[lo] < l.ms[i] - WINDOW_MS) lo++
            while (hi + 1 < n && l.ms[hi + 1] <= l.ms[i] + WINDOW_MS) hi++
            val k = hi - lo + 1
            System.arraycopy(l.lufs, lo, window, 0, k)
            val floor = select(window, k, ((k - 1) * FLOOR_PERCENTILE).toInt())
            val rise = (l.lufs[i] - floor - GATE_LU).coerceIn(0f, FULL_LU)
            height[i] = rise * rise / (rise * rise + HALF_LU * HALF_LU) * TOP
        }
        return height
    }

    /** The [k]-th smallest of a[0 until size] (quickselect; reorders a). */
    private fun select(a: FloatArray, size: Int, k: Int): Float {
        var l = 0; var r = size - 1
        while (l < r) {
            val p = a[(l + r) ushr 1]
            var i = l; var j = r
            while (i <= j) {
                while (a[i] < p) i++
                while (a[j] > p) j--
                if (i <= j) { val t = a[i]; a[i] = a[j]; a[j] = t; i++; j-- }
            }
            if (k <= j) r = j else if (k >= i) l = i else return a[k]
        }
        return a[k]
    }
}
