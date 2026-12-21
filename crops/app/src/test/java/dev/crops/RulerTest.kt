package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The strip's time ruler: spacing per zoom level, and labels with just the digits they need. */
class RulerTest {
    private val tilePx = 147f // 56 dp on the S25 FE (2.625 px/dp)
    private val minPx = 64 * 2.625f

    @Test fun labelsNeverCrowdAndNeverSpreadTooFar() {
        for (level in Timeline.LEVELS.indices) {
            val step = Timeline.LEVELS[level]
            if (step == 0L) continue
            val msPerPx = step / tilePx.toDouble()
            val major = Ruler.majorMs(msPerPx, minPx)
            val px = major / msPerPx
            assertTrue("level $level: labels $px px apart", px >= minPx && px < minPx * 3.1)
            assertEquals("minor ticks divide the major", 0L, major % Ruler.minorMs(major))
        }
    }

    @Test fun scaleFollowsTheZoom() {
        fun major(level: Int) = Ruler.majorMs(Timeline.LEVELS[level] / tilePx.toDouble(), minPx)
        assertEquals(120_000L, major(0))  // 1 min per tile: every 2 minutes
        assertEquals(2_000L, major(Timeline.DEFAULT_LEVEL)) // 1 s per tile: every 2 s
        assertEquals(200L, major(8))      // 100 ms per tile: every 0.2 s
        assertEquals(2, Ruler.framesPerLabel(tilePx, minPx)) // one tile per frame: every 2nd frame
    }

    @Test fun labels() {
        assertEquals("0:00", Ruler.label(0, 0))
        assertEquals("2:00", Ruler.label(120_000, 0))
        assertEquals("0:05", Ruler.label(5_000, 0))
        assertEquals("0:01.5", Ruler.label(1_500, 1))
        assertEquals("0:01.25", Ruler.label(1_250, 2))
        assertEquals("0:01.033", Ruler.label(1_033, 3))
        assertEquals("1:02:03", Ruler.label(3_723_000, 0))
        assertEquals(0, Ruler.decimals(2_000)); assertEquals(1, Ruler.decimals(500)); assertEquals(2, Ruler.decimals(50)); assertEquals(3, Ruler.decimals(5))
    }
}
