package dev.crops

import android.net.Uri
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * The real activity on a Robolectric Android 16 runtime, sized like a Galaxy S25 FE, driven by a finger ([Phone]). FFmpeg is
 * the desktop 9.1 binary (same command lines), and the strip's exact thumbnails come from it through the same in-memory
 * pipe code as on the phone. Here: the strip, the shutter
 * and trimming. Screenshots of each step go to app/build/screens/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class UiTest {
    @Before fun setUp() { assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available); ExportTest.setUp() }

    @Test fun stripLaneRulerAndRing() = Phone.open {
        assertEquals("events by default", LANE_EVENTS, a.laneStyle())
        waitUntil { a.loudness != null } // the audio lane under the thumbnails: FFmpeg's EBU R128 meter
        settle(); shot("01_opened")
        assertLanePinned(a)
        // Settings, Audio lane: the other looks draw the peaks, loaded on first use.
        fun lane(style: String) { androidx.preference.PreferenceManager.getDefaultSharedPreferences(a).edit().putString(LANE_KEY, style).commit(); a.applyLaneStyle() }
        lane(LANE_AREA); settle(); assertLanePinned(a)
        lane(LANE_BARS); waitUntil { a.wave != null }; settle(); assertLanePinned(a)
        lane(LANE_LINE); settle(); assertLanePinned(a)
        lane(LANE_BARS); settle() // bars for the rest: the look that used to jiggle
        assertAllTilesExact(); assertEquals(0, a.currentFrame())
        // The ruler: whole seconds at 1 s per tile, spaced so labels never crowd.
        a.strip.drawToBitmap()
        assertTrue("ruler ${a.ruler.drawn}", a.ruler.drawn.size >= 2 && a.ruler.drawn.all { Regex("\\d:\\d\\d").matches(it) } && "0:00" in a.ruler.drawn)
        assertEquals("called after the moment it was made", a.whenMade(a.createdMs), text(R.id.project_name)); assertTrue(System.currentTimeMillis() - a.createdMs in 0..600_000)
        assertEquals("0:00.000", text(R.id.time)); assertEquals("f0", text(R.id.time_sub))
        assertEquals("nothing cut: the whole video is what Save is about", a.probe!!.pts.last() + Export.frameUs(a.probe!!.pts), a.result.length)
        assertEquals("Compress", text(R.id.save_title)); assertEquals(android.text.format.Formatter.formatShortFileSize(a, File(DesktopEngine.video).length()), text(R.id.save_sub))

        // Turn the ring four detents (finger right to left): 1 s per tile down to single frames.
        turnWheel(+4)
        assertTrue("at ${a.timeline.levelLabel()}", a.timeline.perFrame)
        assertEquals(a.timeline.level, a.wheel.level)
        assertEquals("a click per detent", 4, a.wheel.felt["DETENT"])
        assertTrue("ridge ticks between detents: ${a.wheel.felt}", (a.wheel.felt["RIDGE"] ?: 0) >= 8)
        a.strip.drawToBitmap()
        assertTrue("frame ruler ${a.ruler.drawn}", a.ruler.drawn.isNotEmpty() && a.ruler.drawn.all { Regex("\\d:\\d\\d\\.\\d{3}").matches(it) })
        turnWheel(+3) // already at the finest: the ring stops (and thuds), the zoom stays
        assertTrue(a.timeline.perFrame); assertEquals("STOP", a.wheel.lastFeel)
        settle(); assertAllTilesExact(); shot("02_frame_zoom"); assertLanePinned(a)

        // Scratch forward ~30 frames by dragging the strip left, like Gallery.
        drag(a.strip, -30f * a.resources.getDimensionPixelSize(R.dimen.tile_width))
        assertEquals("playhead and player agree", a.currentFrame(), a.frameUnderPlayhead())
        assertTrue("dragged ~30 frames, at ${a.currentFrame()}", a.currentFrame() in 27..31)
        assertEquals("f${a.currentFrame()}", text(R.id.time_sub))

        // Zoom moves continuously: a fraction of a notch changes the scale a little, around the same frame.
        a.zoomTo(Timeline.DEFAULT_LEVEL.toFloat()); settle(); a.strip.measureAndLayout()
        fun edge() = a.strip.let { r -> r.getChildAt(0).let { v -> v.left - r.getChildAdapterPosition(v) * v.width } }
        val here = a.currentFrame(); val t0 = System.nanoTime(); var steps = 0; var origin = edge()
        for (k in 1..40) {
            a.zoomTo(Timeline.DEFAULT_LEVEL + k / 100f); a.strip.measureAndLayout(); steps++
            assertEquals(here, a.frameUnderPlayhead()!!, 1) // stays under the white line
            assertTrue("a small step, not a jump: $origin to ${edge()}", origin - edge() in -4..40); origin = edge()
        }
        println("zoom: %.2f ms per step".format((System.nanoTime() - t0) / 1e6 / steps))
        // One ring turns both: a second is as long on the result as on the strip.
        assertEquals(56 * d * a.timeline.tileScale / Timeline.tileUs(a.timeline.level.toFloat(), Export.frameUs(a.probe!!.pts)), a.result.scale, a.result.scale * 0.02)
    }

    /** The last tile was drawn whole however little of it was filmed: the strip went on past the end, and could be dragged there (0.22.0, the owner's recording). */
    @Test fun theStripEndsWhereTheVideoDoes() = Phone.open {
        val s = a.strip; val last = a.probe!!.pts.lastIndex; val frame = Export.frameUs(a.probe!!.pts)
        for (level in 2..Timeline.LEVELS.lastIndex) for (z in listOf(level.toFloat(), minOf(level + 0.3f, Timeline.LEVELS.lastIndex.toFloat()))) {
            at(last); a.zoomTo(z); settle(); s.measureAndLayout()
            val px = a.result.scale * frame // one frame's width
            fun end() = (s.getChildAt(s.childCount - 1).right - s.width / 2f)
            assertEquals("last tile is on screen", a.timeline.tileCount - 1, s.getChildAdapterPosition(s.getChildAt(s.childCount - 1)))
            assertEquals("zoom $z: the end is one frame after the line", if (a.timeline.perFrame) px / 2 else px, end().toDouble(), 2.5)
            s.scrollBy(5000, 0); assertEquals("zoom $z: nothing to drag into after it", 0f, end(), 1.5f); assertEquals(last, a.frameUnderPlayhead())
            a.centerOn(last - 5); s.measureAndLayout(); assertEquals(last - 5.0, a.frameUnderPlayhead()!!.toDouble(), 1 + 1.5 / px)
        }
        a.zoomTo(6f); at(last); settle(); shot("09_strip_end")
        val l = a.loudness!!; assertTrue("the sound's line goes to the end: ${l.ms.last()} of ${a.probe!!.pts.last() / 1000}", l.ms.last() > a.probe!!.pts.last() / 1000 - 100)
        assertTrue("one point each 100 ms", l.ms.toList().zipWithNext().drop(2).all { (x, y) -> y - x in 99.0..101.0 })
    }

    /** Hold for a clip, slide to lock, the way back, trim, bin, undo: each with one finger. */
    @Test fun theShutterCutsAndGripsTrim() = Phone.open {
        val s = a.shutter
        assertEquals("Tap for a photo · hold for a clip", text(R.id.hint)); assertTrue(!shown(R.id.undo) && !shown(R.id.bin)); assertTrue("a song can go under the whole video", shown(R.id.layers))
        // Held: it begins at the frame that was there at the press, plays, and ends where it is let go.
        at(20)
        finger(s, 60f, 60f, hold = 300) {
            waitUntil(step = 10) { a.currentFrame() > 30 }
            assertEquals(20, a.began); assertEquals(Shutter.State.HELD, s.state); assertTrue(a.player.isPlaying)
            assertEquals("Release to cut", text(R.id.hint)); assertTrue(shown(R.id.lock))
            idle(); shot("03_held")
        }
        assertEquals("one clip, begun where the finger came down", 20, a.studio.clips.single().a); assertTrue(a.studio.clips.single().b > 20)
        assertNull(a.began); assertTrue(!a.player.isPlaying); assertEquals("CUT", a.haptics.last)
        assertTrue(shown(R.id.undo)); tap(R.id.undo); assertTrue(a.studio.blocks.isEmpty() && !shown(R.id.undo))
        assertEquals("Compress", text(R.id.save_title))

        // Slid up: locked, the video stops, and the strip goes to the end by hand; the clip grows on both.
        at(30); finger(s, 60f, 60f, 60f, 60f - 60 * d, hold = 300)
        assertEquals(Shutter.State.LOCKED, s.state); assertTrue(!a.player.isPlaying); assertEquals("Scrub to the end, then tap", text(R.id.hint)); assertTrue(!v<View>(R.id.save).isEnabled)
        at(59); a.result.show(a.result.length); settle(); shot("04_locked")
        assertEquals(ms(59) - ms(30), a.result.growing!! / 1000, 1)
        tap(s); assertEquals(30..59, a.studio.clips.single().frames); assertEquals("Save", text(R.id.save_title)); assertEquals("1.0 s", text(R.id.save_sub))
        // The other way round is the same clip; too short is none; Back drops one that was begun.
        assertEquals(2, cut(119, 90))
        at(5); finger(s, 60f, 60f, 60f, 60f - 60 * d, hold = 300); at(5); tap(s)
        assertEquals(2, a.studio.blocks.size); assertEquals("Too short for a clip", text(R.id.note_text))
        at(5); finger(s, 60f, 60f, 60f, 60f - 60 * d, hold = 300); a.onBackPressedDispatcher.onBackPressed(); idle()
        assertNull(a.began); assertEquals(Shutter.State.READY, s.state); assertEquals(2, a.studio.blocks.size)
        assertEquals("2 clips · 2.0 s", text(R.id.save_sub))

        // A tap on its mark picks a clip: grips, bin, and Save is about it alone. Back lets go of it.
        at(45); tap(a.strip); assertEquals(1, a.picked); assertEquals("Save #1", text(R.id.save_title)); assertTrue(shown(R.id.bin) && !shown(R.id.made))
        settle(); shot("05_picked")
        val px = a.resources.getDimensionPixelSize(R.dimen.tile_width) * a.timeline.tileScale
        fun x(f: Int) = (a.strip.width / 2f + ((a.timeline.positionOf(f).let { it.first + it.second.toDouble() }) - a.timeline.positionOf(a.currentFrame()).let { it.first + it.second.toDouble() }) * px).toFloat()
        val y = a.strip.height / 2f
        finger(a.strip, x(60), y, x(70), y) {
            assertTrue("the preview shows its last frame", a.currentFrame() in 68..70); assertEquals("f${a.currentFrame()}", text(R.id.time_sub))
            assertEquals(45, a.frameUnderPlayhead()!!, 1) // the strip stays
        }
        val longer = a.studio.block(1)
        assertTrue("$longer", longer.video.first == 30 && longer.video.last in 68..70); assertTrue("picture and sound", a.studio.whole(longer))
        assertEquals("the next one follows", a.studio.end(longer), a.studio.start(a.studio.block(2))); assertEquals("back where it was", 45, a.currentFrame())
        finger(a.strip, x(30), y, x(46), y); assertEquals("a start catches on the white line", 45, a.studio.block(1).video.first)
        assertTrue("DETENT" in a.haptics.felt)
        val n = a.studio.blocks
        finger(a.strip, x(45), y, x(45) + 2, y); assertEquals("a touch is no trim", n, a.studio.blocks)
        tap(R.id.undo); tap(R.id.undo); assertEquals(30..59, a.studio.block(1).video); assertNull(a.picked)
        // Held at the side, the strip rolls on under the grip.
        a.pick(1); a.zoomTo(Timeline.LEVELS.lastIndex - 1f); at(55); settle()
        finger(a.strip, a.strip.run { x(60) }, y, a.strip.width - 8f, y, wait = 1200)
        assertTrue("rolled to ${a.studio.block(1).video}", a.studio.block(1).video.last > 75)
        tap(R.id.undo); a.pick(2); tap(R.id.bin); assertEquals(listOf(1), a.studio.blocks.map { it.id }); assertEquals("GONE", a.haptics.last)
        a.pick(1); a.onBackPressedDispatcher.onBackPressed(); idle(); assertNull(a.picked); assertTrue(!a.isFinishing)
        assertTrue("the log tells how long the video took to start", ShadowLog.getLogsForTag(TAG).any { Regex("shutter: playing \\d+ ms after the clip began, .*").matches(it.msg) })
    }

    // ---- helpers ----

    private fun View.measureAndLayout() {
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(left, top, right, bottom)
    }

    /**
     * The audio lane is pinned to the video's time: scrolled a few pixels, every moment it draws keeps
     * its height (it only slides). Bars sampled at fixed screen columns failed this and jiggled.
     */
    private fun assertLanePinned(a: MainActivity) {
        a.strip.drawToBitmap()
        val before = a.lane.drawn.toMap()
        assertTrue("lane drawn (${before.size} points)", before.size > 20)
        for (dx in listOf(7, 13, -5)) {
            a.strip.scrollBy(dx, 0); a.strip.drawToBitmap()
            val after = a.lane.drawn.toMap()
            val common = before.keys.intersect(after.keys)
            assertTrue("scrolled $dx px: ${common.size} moments drawn both times", common.size > before.size / 2)
            common.forEach { ms -> assertTrue("y at $ms ms moved: ${before[ms]} -> ${after[ms]}", kotlin.math.abs(before.getValue(ms) - after.getValue(ms)) < 0.01f) }
        }
        a.strip.scrollBy(-15, 0)
        println("lane ${a.laneStyle()}: ${before.size} points pinned at ${a.timeline.levelLabel()} per tile")
    }

    private fun assertEquals(expected: Long, actual: Long, tolerance: Int) = assertTrue("expected $expected ±$tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)
    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected ±$tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)
}
