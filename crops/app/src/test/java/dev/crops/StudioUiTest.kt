package dev.crops

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioTrack
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.File

/** The Studio tab on the real activity, driven by touch: pick clips, Next, scrub, scroll 20 rows, zoom, play. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class StudioUiTest {
    private val screens = File("build/screens").apply { mkdirs() }

    private fun launch(test: (MainActivity) -> Unit) {
        assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
        Engine.instance = DesktopEngine(DesktopEngine.ffDir)
        ShadowLog.stream = System.out
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
        val intent = Intent(Intent.ACTION_VIEW, Uri.fromFile(File(DesktopEngine.video)), ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).onActivity { a -> waitUntil { a.probe != null }; test(a) }
    }

    @Test fun pickNextScrubAndPlay() = launch { a ->
        a.findViewById<View>(R.id.tab_studio).performClick(); idle()
        val next = a.findViewById<MaterialButton>(R.id.export); val editor = a.findViewById<View>(R.id.editor)
        val steps = a.findViewById<TabLayout>(R.id.studio_steps)
        assertEquals(View.VISIBLE, steps.visibility); assertEquals(View.VISIBLE, editor.visibility)
        assertEquals("Next", next.text.toString()); assertTrue(!next.isEnabled)
        steps.getTabAt(1)!!.select(); idle() // nothing marked yet: stays on step 1
        assertTrue(!a.arranging); assertEquals(0, steps.selectedTabPosition)

        mark(a, 30, 59); mark(a, 90, 104); mark(a, 0, 9)
        assertEquals("Next: 3 clips", next.text.toString())
        settle(); shot(a, "11_studio_select")
        val chips = a.findViewById<ChipGroup>(R.id.clips)
        chips.getChildAt(1).performLongClick(); chips.getChildAt(0).performClick() // ① #2 ② #1
        assertEquals("Next: 2 clips", next.text.toString())
        next.performClick()
        waitUntil { a.mixed }; settle()

        val s = a.studio!!; val t = a.studioTimeline; val sp = a.studioPlayer!!
        assertTrue(a.arranging); assertEquals(1, steps.selectedTabPosition)
        assertEquals("pick order", listOf(2, 1), s.blocks.map { it.id })
        assertEquals(sp.exo, a.findViewById<androidx.media3.ui.PlayerView>(R.id.player).player)
        shot(a, "12_studio_edit")
        assertEquals(listOf(2, 1), t.drawn)

        // Scrub by finger: one second to the left is one second later, and the player shows that moment's frame.
        drag(t, -(1_000_000 * t.scale).toFloat(), 0f)
        assertTrue("at ${t.position}", t.position in 900_000..1_050_000)
        val (frame, shownAt) = s.frameAt(t.position)!!
        assertTrue("clip #1 follows #2's half second", frame in 44..47)
        assertEquals(1, sp.exo.currentMediaItemIndex)
        assertEquals((shownAt - s.runs()[1].from) / 1000, sp.exo.currentPosition)
        assertTrue(status(a), status(a).contains("#1 f$frame"))
        drag(t, 5000f, 0f); assertEquals("stops at the start", 0L, t.position)
        drag(t, -9000f, 0f); assertEquals("and at the end", s.length, t.position)

        // Play from the end: starts over. What reaches the speaker is the mix, every sample, across the cut.
        val heard = ByteArrayOutputStream()
        ShadowAudioTrack.addAudioDataListener { _, bytes, _ -> synchronized(heard) { heard.write(bytes) } }
        // The player, parked on the last frame, first queues that frame's sound; starting over must drop it, not play it.
        waitUntil(step = 10) { sp.exo.playbackState == androidx.media3.common.Player.STATE_READY || sp.ended }
        val queued = synchronized(heard) { heard.size() }
        val play = a.findViewById<View>(R.id.studio_play)
        val story = mutableListOf<String>() // Robolectric's speaker takes sound instantly, so playing is over in a blink
        sp.exo.addListener(object : androidx.media3.common.Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { story += if (isPlaying) "play ${sp.position / 1000}, button ${play.contentDescription}" else "stop" }
            override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) { story += "run ${sp.exo.currentMediaItemIndex}" }
        })
        play.performClick()
        waitUntil(step = 10) { sp.ended && story.lastOrNull() == "stop" }
        println("played: $story")
        assertTrue("$story", Regex("run 0, play \\d\\d?, button Pause, run 1, stop").matches(story.joinToString()))
        idle()
        assertEquals(s.length, t.position); assertEquals("Play", play.contentDescription.toString())
        val mix = File(a.cacheDir, "studio").listFiles()!!.single().let { d -> s.runs().indices.map { File(d, "$it.wav").readBytes().drop(44).toByteArray() }.reduce { x, y -> x + y } }
        println("queued $queued, then heard ${heard.size() - queued} bytes of ${mix.size}")
        val fade = Studio.RATE / 50 * Studio.FRAME_BYTES // ExoPlayer fades in the first 20 ms, so starting doesn't click
        assertEquals(mix.size, heard.size() - queued)
        assertArrayEquals(mix.drop(fade).toByteArray(), heard.toByteArray().drop(queued + fade).toByteArray())

        // Back to picking and Next again: same clips, same timeline. Other tabs get the source player back.
        steps.getTabAt(0)!!.select(); idle()
        assertEquals(View.VISIBLE, editor.visibility)
        assertEquals(a.player, a.findViewById<androidx.media3.ui.PlayerView>(R.id.player).player)
        next.performClick(); idle(); assertTrue(a.studio === s)
        a.findViewById<View>(R.id.tab_crops).performClick(); idle()
        assertEquals(View.VISIBLE, editor.visibility); assertEquals(View.GONE, steps.visibility)
        assertEquals("Export 2 joined", next.text.toString())
        a.findViewById<View>(R.id.tab_studio).performClick(); idle()
        assertTrue("still on step 2", a.arranging); assertEquals(View.INVISIBLE, editor.visibility)
    }

    @Test fun twentyClipsScrollAndThePreviewKeepsItsSize() = launch { a ->
        a.findViewById<View>(R.id.tab_studio).performClick(); idle()
        repeat(20) { mark(a, it * 7, it * 7 + 5) }
        settle(); shot(a, "13_studio_select_20")
        val before = a.findViewById<View>(R.id.player).height
        a.findViewById<View>(R.id.export).performClick()
        waitUntil { a.mixed && a.wave != null }; settle()
        val t = a.studioTimeline; val s = a.studio!!
        shot(a, "14_studio_20")
        assertEquals("the preview keeps its size", before, a.findViewById<View>(R.id.player).height)
        val first = t.drawn.toList()
        assertTrue("only the rows on screen are drawn: $first", first.first() == 1 && first.size in 4..8)
        val at = t.position
        drag(t, 0f, -0.6f * t.height)
        assertTrue(t.rowScroll > t.rowHeight); assertEquals("scrolling rows doesn't scrub", at, t.position)
        repeat(12) { drag(t, 0f, -0.6f * t.height) }
        t.drawToBitmap(); assertEquals("the last row", 20, t.drawn.last())
        assertEquals("nothing past it", 20 * t.rowHeight + t.rulerHeight - t.height, t.rowScroll)

        // The white line runs from the ruler to the bottom, over every row.
        val b = t.drawToBitmap()
        for (y in 0 until b.height step 7) assertEquals("white at $y", 0xFFFFFFFF.toInt(), b.getPixel(b.width / 2, y))

        // The ring zooms around the white line.
        drag(t, -(1_500_000 * t.scale).toFloat(), 0f)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); t.drawToBitmap()
        assertTrue("the rows follow the clip under the white line: ${t.drawn}", s.runs()[s.runIndexAt(t.position)].block!!.id in t.drawn)
        val here = t.position; val scale = t.scale
        drag(a.findViewById(R.id.studio_zoom), -2f * a.resources.getDimensionPixelSize(R.dimen.wheel_step), 0f)
        assertTrue("zoomed in", t.scale > scale * 1.9); assertEquals(here, t.position)
        settle(); shot(a, "15_studio_20_scrolled_zoomed")

        // Opening another video starts Studio over.
        a.openArtifact(Library.Item(Uri.fromFile(File(DesktopEngine.video)), "again.mp4", 0, 0, 0))
        assertTrue(a.studio == null && !a.arranging)
    }

    /** Mark frames [from]..[to] with the button, like a finger would. */
    private fun mark(a: MainActivity, from: Int, to: Int) {
        for (f in listOf(from, to)) {
            a.player.seekTo(Export.ms(a.probe!!.pts, f)); waitUntil { a.currentFrame() == f }
            a.findViewById<View>(R.id.mark).performClick()
        }
        assertEquals(from..to, a.session.clips.last().frames)
    }

    private fun status(a: MainActivity) = a.findViewById<TextView>(R.id.status).text.toString()
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun settle() = repeat(15) { idle(); Thread.sleep(20) }

    /** [step]: also move Android's clock by this many ms per check, for playback. */
    private fun waitUntil(timeoutMs: Long = 30_000, step: Long = 0, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            if (step > 0) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(step)); Thread.sleep(step) } else { idle(); Thread.sleep(20) }
        }
        idle()
    }

    private fun drag(v: View, dx: Float, dy: Float) {
        val x0 = v.width / 2f; val y0 = v.height / 2f
        val down = SystemClock.uptimeMillis(); var t = down
        fun send(action: Int, k: Float) = MotionEvent.obtain(down, t, action, x0 + dx * k, y0 + dy * k, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, 0f)
        for (i in 1..40) { t += 200; send(MotionEvent.ACTION_MOVE, i / 40f); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
        t += 1000; send(MotionEvent.ACTION_MOVE, 1f); send(MotionEvent.ACTION_UP, 1f)
        idle()
    }

    private fun shot(a: MainActivity, name: String) =
        File(screens, "$name.png").outputStream().use { a.window.decorView.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
}
