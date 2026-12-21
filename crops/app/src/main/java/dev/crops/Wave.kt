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

    companion object {
        /** Quieter than this draws as silence (ebur128 reports -120.7 LUFS before its window fills). */
        const val FLOOR = -60f

        /** ametadata's print format: "frame:N pts:P pts_time:T" then "lavfi.r128.M=V". */
        fun parse(text: String): Loudness {
            val ms = ArrayList<Double>(); val lufs = ArrayList<Float>()
            var t = Double.NaN
            for (line in text.lineSequence()) {
                if (line.startsWith("frame:")) t = line.substringAfter("pts_time:").trim().toDoubleOrNull() ?: Double.NaN
                else if (line.startsWith("lavfi.r128.M=") && !t.isNaN()) {
                    ms += maxOf(0.0, t * 1000 + 100 - 200) // the 400 ms window ends with this 100 ms frame: its middle (not before 0)
                    lufs += (line.substringAfter('=').toFloatOrNull() ?: FLOOR).coerceAtLeast(FLOOR)
                }
            }
            return Loudness(ms.toDoubleArray(), lufs.toFloatArray())
        }
    }
}
