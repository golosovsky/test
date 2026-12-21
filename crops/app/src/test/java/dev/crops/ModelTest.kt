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
