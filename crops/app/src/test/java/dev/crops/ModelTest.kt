package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic: frame mapping, scrub strip geometry at every zoom level, and clip/selection behaviour. */
class ModelTest {

    /** 142 frames at ~30 fps with ±1 tick jitter on a 1/90000 timebase, like the reference camera file. */
    private val pts = LongArray(142) { i -> (i * 1_000_000L * 3001 / 90_000) - (if (i % 7 == 3) 11 else 0) }.also { it[0] = 0 }

    @Test fun waveformPeaksAgreeAtEveryZoom() {
        // 3 s of silence at 8 kHz with one full-scale click at 1234.5 ms.
        val pcm = ByteArray(3 * 8000 * 2)
        val i = 9876 // 1234.5 ms
        pcm[2 * i] = 0xFF.toByte(); pcm[2 * i + 1] = 0x7F
        val w = Wave.read(pcm.inputStream())
        assertEquals(3000, w.lengthMs)
        assertEquals(255, w.peak(1234.0, 1235.0))
        assertEquals(0, w.peak(1233.0, 1234.0))
        assertEquals(0, w.peak(1235.0, 1240.0))
        assertEquals(0, w.peak(0.0, 1200.0))
        assertEquals(0, w.peak(1300.0, 3000.0))
        for (span in listOf(1.0, 7.0, 40.0, 300.0, 3000.0)) assertEquals("span $span", 255, w.peak(1234.5 - span / 2, 1234.5 + span / 2))
    }

    @Test fun stripTimeMatchesFrames() {
        val t = Timeline(pts)
        for (l in Timeline.LEVELS.indices) {
            t.zoomTo(l)
            for (f in listOf(0, 17, pts.lastIndex)) t.positionOf(f).let { (tile, fr) -> assertEquals(pts[f] / 1000.0, t.msAt(tile, fr), if (t.perFrame) Export.frameUs(pts) / 1000.0 else 1.0) }
        }
    }

    @Test fun lanePositionsRoundTripTime() {
        val t = Timeline(pts)
        for (l in Timeline.LEVELS.indices) {
            t.zoomTo(l)
            for (ms in listOf(0.0, 12.5, 1001.0, 2345.6, pts.last() / 1000.0)) {
                val pos = t.posAtMs(ms)
                assertEquals("level $l at $ms ms", ms, t.msAt(pos.toInt(), (pos - pos.toInt()).toFloat()), 0.05)
            }
        }
    }

    @Test fun loudnessParsesFFmpegsMeter() {
        val l = Loudness.parse("frame:0    pts:0       pts_time:0\nlavfi.r128.M=-120.691\nframe:1    pts:4800    pts_time:0.1\nlavfi.r128.M=-41.5\n")
        assertEquals(listOf(0.0, 0.0), l.ms.toList())
        assertEquals(listOf(Loudness.FLOOR, -41.5f), l.lufs.toList())
        assertEquals(-41.5f, l.loudest)
    }

    /** A quiet room (-50 LUFS) then a street (-30), each with short events 15 LU above it, plus ±1 LU of jitter. */
    private fun scene(): Loudness {
        val rnd = java.util.Random(1)
        val ms = DoubleArray(400) { it * 100.0 } // 40 s, one point per 100 ms like ebur128
        val lufs = FloatArray(400) { i ->
            val floor = if (i < 200) -50f else -30f
            val event = i % 50 in 20..22 // 300 ms every 5 s: a laugh, a word
            floor + (if (event) 15f else 0f) + (rnd.nextFloat() * 2 - 1)
        }
        return Loudness(ms, lufs)
    }

    @Test fun eventsStandOnTheLocalBackground() {
        val l = scene(); val e = l.events
        val isEvent = { i: Int -> i % 50 in 20..22 }
        val nearStep = { i: Int -> i in 150..250 } // the window straddles the room → street change
        for (i in e.indices) {
            if (isEvent(i)) assertTrue("event at ${i * 100} ms shows (${e[i]})", e[i] > 0.5f)
            else if (!nearStep(i)) assertEquals("background at ${i * 100} ms is ground", 0f, e[i], 0.02f)
        }
        // The quiet room's events are as tall as the street's: each is measured from its own floor.
        assertEquals(e[70], e[370], 0.15f)
        // The plain loudness area, for contrast: the street's background alone is taller than the room's events.
        assertTrue(l.lufs[300] > l.lufs[70])
    }

    @Test fun eventlessAudioStaysFlat() {
        val rnd = java.util.Random(2)
        val e = Loudness(DoubleArray(600) { it * 100.0 }, FloatArray(600) { -35f + rnd.nextFloat() * 4 - 2 }).events
        assertTrue("steady hum ±2 LU never rises above 5% (max ${e.max()})", e.all { it < 0.05f })
    }

    @Test fun eventsAreCheapForAnHourOfAudio() {
        val rnd = java.util.Random(3)
        val n = 36_000 // 1 h at 10 points per second
        val l = Loudness(DoubleArray(n) { it * 100.0 }, FloatArray(n) { -40f + rnd.nextFloat() * 6 + (if (it % 97 == 0) 20f else 0f) })
        repeat(3) { Events.of(l) } // warm up the JIT
        val t0 = System.nanoTime(); Events.of(l); val ms = (System.nanoTime() - t0) / 1e6
        println("events for 1 h of audio: %.1f ms".format(ms))
        assertTrue("1 h in $ms ms", ms < 500)
    }

    @Test fun playerPositionsMapToFrames() {
        for (i in pts.indices) {
            assertEquals(i, Export.frameAt(pts, Export.ms(pts, i)))
            assertEquals(i, Export.firstFrameFrom(pts, Export.ms(pts, i)))
            if (i + 1 < pts.size) assertEquals("between frames snaps to the one on screen", i, Export.frameAt(pts, Export.ms(pts, i + 1) - 1))
        }
    }

    @Test fun stripPositionRoundTripsAtEveryZoomLevel() {
        val t = Timeline(pts)
        while (t.zoom(-1)) Unit
        do {
            for (f in pts.indices) {
                val (tile, frac) = t.positionOf(f)
                assertEquals("level ${t.levelLabel()} frame $f", f, t.frameAt(tile, frac))
                assertTrue(f in t.firstFrame(tile)..t.lastFrame(tile))
            }
            // Tiles cover every frame exactly once, in order.
            val covered = (0 until t.tileCount).flatMap { (t.firstFrame(it)..t.lastFrame(it)).toList() }.distinct()
            assertEquals(pts.indices.toList(), covered)
        } while (t.zoom(+1))
        assertTrue(t.perFrame)
        assertEquals(pts.size, t.tileCount)
    }

    /** Marks are drawn over exactly their frames: zoomed out a mark starts right at the playhead. */
    @Test fun marksStartAtThePlayheadAtEveryZoomLevel() {
        val t = Timeline(pts)
        while (t.zoom(-1)) Unit
        fun x(p: Pair<Int, Float>) = p.first + p.second.toDouble()
        do {
            for (f in pts.indices) {
                val head = x(t.positionOf(f))
                assertTrue("level ${t.levelLabel()} frame $f: playhead inside its frame", x(t.edge(f)) <= head && head < x(t.edge(f + 1)))
                if (!t.perFrame) assertEquals("level ${t.levelLabel()} frame $f", head, x(t.edge(f)), 1e-9)
            }
        } while (t.zoom(+1))
        assertEquals(t.edge(3).first, 3); assertEquals(0f, t.edge(3).second) // one frame per tile: whole tile
    }

    @Test fun zoomIsContinuousBetweenTheLevels() {
        val t = Timeline(LongArray(3000) { it * 33_333L })
        var last = Double.MAX_VALUE
        for (k in 0..900) {
            val z = k / 100f
            t.zoomTo(z)
            val us = Timeline.tileUs(z, 33_333)
            assertTrue("finer with every step", us < last); last = us
            assertEquals(z, Timeline.zoomFor(us, 33_333), 0.001f)
            // The tiles of the level shown, stretched, cover exactly that much time per 56 dp.
            val tile = if (t.perFrame) 33_333.0 else t.stepMs * 1000.0
            assertEquals(1.0, tile / t.tileScale / us, 1e-6)
            assertTrue("tiles stay near their size: ${t.tileScale}", t.tileScale in 0.5..1.8)
        }
        assertEquals(Timeline.LEVELS.lastIndex, t.level); assertEquals(1.0, t.tileScale, 1e-9)
    }

    @Test fun zoomLevelsGoFromMinutesToSingleFrames() {
        val t = Timeline(pts)
        assertEquals("1 s", t.levelLabel())
        while (t.zoom(+1)) Unit
        assertEquals("1 frame", t.levelLabel()); assertFalse(t.canZoomIn)
        while (t.zoom(-1)) Unit
        assertEquals("60 s", t.levelLabel()); assertFalse(t.canZoomOut)
    }

    @Test fun marksMakeInclusiveClipsInEitherOrder() {
        val s = Session()
        assertNull(s.mark(30)); assertEquals(30, s.pendingIn)
        assertEquals(Session.Clip(1, 30, 45), s.mark(45))
        assertNull(s.pendingIn)
        s.mark(80); assertEquals(Session.Clip(2, 60, 80), s.mark(60))
        s.mark(5); assertEquals(Session.Clip(3, 5, 5), s.mark(5))
    }

    @Test fun tapSelectsOneLongPressNumbersPicksInOrder() {
        val s = Session()
        repeat(4) { s.mark(it * 10); s.mark(it * 10 + 5) }
        assertEquals(1, s.tap(1)?.id); assertEquals(listOf(1), s.selection); assertNull(s.pickNumber(1))
        assertNull(s.tap(1)); assertTrue(s.selection.isEmpty())
        s.longPress(3); s.tap(1); s.tap(4)
        assertEquals(listOf(3, 1, 4), s.selection)
        assertEquals(listOf(1, 2, 3), listOf(3, 1, 4).map { s.pickNumber(it) })
        s.tap(1) // deselect the middle pick: later picks renumber
        assertEquals(listOf(1, 2), listOf(3, 4).map { s.pickNumber(it) })
        assertEquals(listOf(3, 4), s.selectedClips().map { it.id })
        s.remove(3); s.remove(4)
        assertFalse(s.multi)
    }

    @Test fun fileNameHoldsOriginalStampAndClipIds() {
        assertEquals("20261220_210543_20261220-213000_c3-c1-c4.mp4", Export.fileName("20261220_210543", "20261220-213000", listOf(3, 1, 4)))
    }
}
