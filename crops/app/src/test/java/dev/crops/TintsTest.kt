package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The owner's rule for a project of several videos: whatever happens to a clip's colour, it is never taken for another video's. */
class TintsTest {
    private fun channels(c: Int) = intArrayOf(c shr 16 and 255, c shr 8 and 255, c and 255)

    /** The hue of [c] in OKLCH, worked out here from sRGB: the way back from what [Tints] does. */
    private fun hue(c: Int): Double {
        val (r, g, b) = channels(c).map { (it / 255.0).let { v -> if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4) } }
        val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b); val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b); val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val x = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s; val y = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
    }
    private fun apart(a: Double, b: Double) = abs(a - b).let { minOf(it, 360 - it) }
    /** [c] with [share] of [to] over it, as the screen draws a picked, greyed or shaded clip. */
    private fun over(c: Int, to: Int, share: Double) = channels(c).fold(0xFF) { all, v -> (all shl 8) or Math.round(v + (to - v) * share).toInt() }

    @Test fun noTintIsTakenForAnotherVideo() {
        var worst = 0.0; var n = 0
        for (file in Tints.HUES.indices) for (id in 0..200) {
            val c = if (id == 0) Tints.base(file) else Tints.of(file, id)
            for (seen in listOf(c, over(c, 255, 0.25), over(c, 255, 0.45), over(c, 0, 0.25), over(c, 0, 0.5))) {
                val h = hue(seen); val off = apart(h, Tints.HUES[file]); worst = maxOf(worst, off); n++
                assertEquals("video $file, clip $id, #%06x".format(seen and 0xFFFFFF), file, Tints.HUES.indices.minBy { apart(h, Tints.HUES[it]) })
            }
        }
        println("tints: $n looked at, none nearer to another video; the hue moves %.1f° at most, 22.5° would be too far".format(worst)); assertTrue(worst < 12)
    }

    @Test fun clipsOfOneVideoDiffer() {
        for (file in Tints.HUES.indices) {
            assertTrue("8 bits run out some time", (1..200).map { Tints.of(file, it) }.toSet().size >= 60)
            for (id in 1..50) assertTrue("next to each other: $file, $id", (0..2).sumOf { abs(channels(Tints.of(file, id))[it] - channels(Tints.of(file, id + 1))[it]) } > 40)
        }
        assertEquals(listOf("A", "Z", "AA", "AB"), listOf(0, 25, 26, 27).map(Tints::letter)); assertEquals("a ninth starts over", Tints.base(0), Tints.base(8))
    }

    @Test fun oneVideoKeepsItsColours() {
        val s = Studio(LongArray(50) { it * 33_333L }); val id = s.add(3, 9)
        assertEquals(Studio.color(id), s.colour(s.block(id))); assertEquals("#1", s.label(s.block(id)))
        s.addReel(Studio.Reel(1, LongArray(20) { it * 40_000L })); val b = s.add(2, 5, 1)
        assertEquals(Tints.of(0, id), s.colour(s.block(id))); assertEquals(Tints.of(1, b), s.colour(s.block(b))); assertEquals("B2", s.label(s.block(b)))
    }
}
