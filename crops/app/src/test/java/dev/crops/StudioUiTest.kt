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
        // The player, parked on the last frame, may first queue that frame's sound, before or after we press play.
        waitUntil(step = 10) { sp.exo.playbackState == androidx.media3.common.Player.STATE_READY || sp.ended }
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
        val mix = File(a.cacheDir, "studio").listFiles()!!.single().readBytes()
        val queued = heard.size() - mix.size
        println("queued $queued, then heard ${mix.size} bytes")
        val fade = Studio.RATE / 50 * Studio.FRAME_BYTES // ExoPlayer fades in the first 20 ms, so starting doesn't click
        assertTrue("only the parked frame's sound besides the mix: $queued bytes", queued in 0..Studio.RATE / 25 * Studio.FRAME_BYTES)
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
        waitUntil { a.mixed && a.loudness != null }; settle()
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

    /** Two clips of a second, back to back on the timeline, sound mixed. */
    private fun twoClips(a: MainActivity): Studio {
        a.findViewById<View>(R.id.tab_studio).performClick(); idle()
        mark(a, 30, 59); mark(a, 90, 119)
        a.findViewById<View>(R.id.export).performClick()
        waitUntil { a.mixed && a.loudness != null }; settle()
        return a.studio!!
    }

    /** The middle of clip [id]'s row (its picture, its sound, or both), and the x of a moment. */
    private fun rowY(a: MainActivity, id: Int, at: Float = 0.5f) = a.studioTimeline.rowOnScreen(a.studio!!.blocks.indexOfFirst { it.id == id }).let { (t, b) -> t + (b - t) * at }

    /** A finger on the timeline: [hold] ms still, then to [x1], [y1], then [wait] ms there before lifting. */
    private fun finger(a: MainActivity, x0: Float, y0: Float, x1: Float = x0, y1: Float = y0, hold: Long = 0, wait: Long = 0, during: () -> Unit = {}) {
        val v = a.studioTimeline; val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
        // Frames come with Android's clock here; otherwise each frame asked for moves the clock on, and scrolling at the edge never ends.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true); org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        send(MotionEvent.ACTION_DOWN, x0, y0)
        if (hold > 0) pass(hold)
        if (x1 != x0 || y1 != y0) for (i in 1..20) { pass(16); send(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 20, y0 + (y1 - y0) * i / 20) }
        if (wait > 0) pass(wait)
        during()
        send(MotionEvent.ACTION_UP, x1, y1)
        pass(32); org.robolectric.shadows.ShadowChoreographer.setPaused(false)
    }
    private fun later() { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)) } // past the double-tap window
    private fun tap(a: MainActivity, x: Float, y: Float) { finger(a, x, y); later() }
    private fun doubleTap(a: MainActivity, x: Float, y: Float) {
        finger(a, x, y); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(80)); finger(a, x, y); later()
    }

    /** What plays is what the timeline says: as many items as runs, and their sound is as long as the picture. */
    private fun assertPlaysTheTimeline(a: MainActivity) {
        waitUntil { a.mixed }
        val s = a.studio!!
        assertEquals(s.runs().size, a.studioPlayer!!.exo.mediaItemCount)
        assertEquals(Studio.sample(s.length) * Studio.FRAME_BYTES, File(a.cacheDir, "studio").listFiles()!!.single().length())
    }

    @Test fun tapSelectsAndLongPressMoves() = launch { a ->
        val s = twoClips(a); val t = a.studioTimeline
        val x2 = t.xOf(s.start(s.block(2)) + 200_000)
        tap(a, x2, rowY(a, 2)); assertEquals(2, t.selected)
        settle(); shot(a, "16_studio_selected")
        tap(a, t.xOf(-300_000), rowY(a, 1)); assertEquals("an empty spot selects nothing", null, t.selected)

        // Without the long press a drag scrubs and moves nothing.
        val was = s.blocks
        finger(a, x2, rowY(a, 2), x2 - 60, hold = 30); later()
        assertEquals(was, s.blocks); assertTrue(t.position > 0)
        drag(t, 5000f, 0f); later(); assertEquals(0L, t.position)

        // Held, it moves: 0.3 s later leaves black between the clips.
        val from = s.start(s.block(2)); val dx = (0.3e6 * t.scale).toFloat()
        finger(a, x2, rowY(a, 2), x2 + dx, hold = 700)
        assertEquals("GRAB", "GRAB".takeIf { t.haptics.felt["GRAB"] == 1 })
        assertEquals(from + 300_000.0, s.start(s.block(2)).toDouble(), 2 / t.scale)
        assertEquals(listOf(1, null, 2), s.runs().map { it.block?.id })
        assertEquals("picture and sound together", s.videoFrom(s.block(2)), s.audioFrom(s.block(2)))
        assertPlaysTheTimeline(a); settle(); shot(a, "17_studio_gap")

        // Back, let go a few px short: it catches on clip 1's end, exactly.
        val x = t.xOf(s.start(s.block(2)) + 200_000)
        finger(a, x, rowY(a, 2), x - dx + 12, hold = 700)
        assertEquals(s.end(s.block(1)), s.start(s.block(2)))

        // Up a row and over clip 1: now clip 2 is on top. Far left: the wall is 0.
        finger(a, t.xOf(s.start(s.block(2)) + 200_000), rowY(a, 2), t.gutter + 60f * 3, rowY(a, 1), hold = 700)
        assertEquals(listOf(2, 1), s.blocks.map { it.id }); assertEquals(0L, s.start(s.block(2)))
        assertEquals(90, s.frameAt(0)!!.first)
        assertPlaysTheTimeline(a)

        // Held at the right side, the timeline scrolls on under the finger and the clip keeps going.
        val far = t.width - 20f
        finger(a, t.xOf(200_000), rowY(a, 1), far, hold = 700, wait = 1500)
        assertTrue("moved to ${s.start(s.block(1))}", s.start(s.block(1)) > ((far - t.width / 2f) / t.scale).toLong() + 100_000)
        assertPlaysTheTimeline(a)

        // New picks keep all that.
        val edits = s.blocks
        a.findViewById<TabLayout>(R.id.studio_steps).getTabAt(0)!!.select(); idle()
        mark(a, 5, 9); a.findViewById<View>(R.id.export).performClick(); waitUntil { a.mixed }
        assertEquals(edits, a.studio!!.blocks.dropLast(1)); assertEquals(3, a.studio!!.blocks.last().id)
    }

    /** The button makes the file the timeline shows, trim mode aside, and it turns up in Artifacts and opens like any video. */
    @Test fun exportSavesTheTimelineAsANewVideo() = launch { a ->
        val s = twoClips(a); val t = a.studioTimeline
        val button = a.findViewById<View>(R.id.studio_export)
        doubleTap(a, t.xOf(500_000), rowY(a, 1)); assertEquals("not while trimming", View.GONE, button.visibility)
        a.findViewById<View>(R.id.studio_discard).performClick(); later(); assertEquals(View.VISIBLE, button.visibility)
        val length = s.length; val shots = s.shots()
        settle(); button.performClick(); idle()
        assertTrue(a.exporting); assertEquals("Cancel", (button as android.widget.TextView).text.toString()); assertTrue(status(a), status(a).contains("_studio_"))
        shot(a, "21_studio_exporting")
        val service = shadowOf(a.application).nextStartedService
        assertEquals("a service keeps it going when minimized", WorkService::class.java.name, service.component!!.className)
        val running = Robolectric.buildService(WorkService::class.java, service).create().startCommand(0, 1)
        assertTrue(shadowOf(running.get()).lastForegroundNotification.extras.getString("android.title")!!.contains("_studio_"))
        assertEquals(android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, running.get().foregroundServiceType)
        s.move(2, 1_000_000) // edits made meanwhile are not in the file
        waitUntil { !a.exporting }; idle()
        assertTrue(status(a), status(a).contains("Download/crops/studio/")); assertTrue(button.isEnabled)
        assertEquals("and goes when done", null, WorkService.title); assertEquals(service.component, shadowOf(a.application).nextStoppedService.component)
        running.destroy()
        val file = FakeMediaStore.files.getValue(a.lastExport ?: error("export failed"))
        assertTrue(file.path, file.parent!!.endsWith("Download/crops/studio"))
        val e = Engine.instance as DesktopEngine
        val made = Export.parseProbe(e.ffprobe(Export.probeStreamsArgs(file.path)), e.ffprobe(Export.probeFramesArgs(file.path)))!!
        assertEquals(shots.sumOf { it.frames!!.count() }, made.pts.size); assertEquals(length / 1e6, Taken.durationUs(made.pts) / 1e6, 0.034)
        assertEquals("knows its source frames", Origin.STUDIO to shots.map { it.frames }, made.origin!!.kind to made.origin!!.clips)
        assertEquals(a.probe!!.creationUs, made.creationUs)

        a.findViewById<View>(R.id.tab_artifacts).performClick(); idle(); settle(); shot(a, "22_studio_artifact")
        val row = a.rows.rows.indexOfFirst { it.title == "Studio (1) · Download/crops/studio" }
        assertTrue(row >= 0); assertEquals(file.name, a.rows.rows[row + 1].title)
        a.rows.rows[row + 1].onClick!!(); waitUntil { a.uri == a.lastExport && a.probe != null }
        assertEquals(made.pts.size, a.probe!!.pts.size)
    }

    @Test fun doubleTapTrimsPictureAndSoundSeparately() = launch { a ->
        val s = twoClips(a); val t = a.studioTimeline
        val buttons = a.findViewById<View>(R.id.studio_trim); val view = a.findViewById<androidx.media3.ui.PlayerView>(R.id.player)
        assertEquals(View.GONE, buttons.visibility)
        doubleTap(a, t.xOf(500_000), rowY(a, 1))
        assertEquals(1, t.trimming); assertEquals(View.VISIBLE, buttons.visibility)
        settle(); shot(a, "18_studio_trim")

        // The picture's right end, a third of a second later: ten more frames, over nothing but its own bar.
        val crops = a.player.currentPosition; val was = s.blocks
        fun px(us: Double) = (us * t.scale).toFloat()
        finger(a, t.xOf(s.videoTo(s.block(1))), rowY(a, 1, 0.25f), t.xOf(s.videoTo(s.block(1))) + px(333_333.0), hold = 0) {
            assertEquals("the preview shows the source there", a.player, view.player)
            assertEquals(s.block(1).video.last, a.currentFrame())
            shot(a, "19_studio_trimming")
        }
        assertEquals(69, s.block(1).video.last, 1); assertEquals(was[0].audioTo, s.block(1).audioTo); assertEquals(was[0].offset, s.block(1).offset)
        assertEquals(was[1], s.block(2))
        assertEquals("then the new video again", a.studioPlayer!!.exo, view.player); assertEquals("and Crops where it was", crops, a.player.currentPosition)
        assertPlaysTheTimeline(a)
        // The sound's left end, earlier: it starts before 0, so everything makes room.
        val at = t.xOf(s.audioFrom(s.block(1)))
        finger(a, at, rowY(a, 1, 0.75f), at - px(400_000.0))
        val b = s.block(1)
        assertEquals(0L, s.audioFrom(b)); assertEquals(400_000.0, s.videoFrom(b).toDouble(), 3 / t.scale)
        assertPlaysTheTimeline(a)
        a.findViewById<View>(R.id.studio_discard).performClick(); later()
        assertEquals("Discard undoes both", was, s.blocks); assertEquals(null, t.trimming); assertEquals(View.GONE, buttons.visibility)
        assertPlaysTheTimeline(a)

        // Walls: far past the source's start. Back leaves too, Apply keeps, and the pair then moves as one.
        doubleTap(a, t.xOf(500_000), rowY(a, 1))
        val l = t.xOf(s.videoFrom(s.block(1)))
        finger(a, l, rowY(a, 1, 0.25f), t.gutter + 10f, wait = 3000)
        assertEquals(0, s.block(1).video.first); assertTrue("a thud at the wall", (t.haptics.felt["STOP"] ?: 0) > 0)
        a.onBackPressedDispatcher.onBackPressed(); later(); assertEquals(was, s.blocks); assertTrue(!a.isFinishing)
        doubleTap(a, t.xOf(500_000), rowY(a, 1))
        val r = t.xOf(s.audioTo(s.block(1)))
        finger(a, r, rowY(a, 1, 0.75f), r - px(500_000.0))
        a.findViewById<View>(R.id.studio_apply).performClick(); later()
        val short = s.block(1)
        assertEquals(was[0].audioTo - 500_000.0, short.audioTo.toDouble(), 3 / t.scale); assertEquals(null, t.trimming)
        val x = t.xOf(s.start(short) + 200_000)
        finger(a, x, rowY(a, 1), x + 90, hold = 700)
        assertEquals("trimmed ranges travel together", short, s.block(1).copy(offset = short.offset)); assertTrue(s.block(1).offset > short.offset)
        assertPlaysTheTimeline(a)
    }

    /** Muting while it plays changes what is heard and nothing else: no reload, no jump, no black. */
    @Test fun mutingWhilePlayingNeverTouchesThePicture() = launch { a ->
        val s = twoClips(a); val sp = a.studioPlayer!!
        val events = mutableListOf<String>()
        waitUntil(step = 10) { sp.exo.playbackState == androidx.media3.common.Player.STATE_READY }
        sp.exo.addListener(object : androidx.media3.common.Player.Listener {
            override fun onTimelineChanged(t: androidx.media3.common.Timeline, reason: Int) { if (reason == androidx.media3.common.Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) events += "reload" }
            override fun onPositionDiscontinuity(o: androidx.media3.common.Player.PositionInfo, n: androidx.media3.common.Player.PositionInfo, reason: Int) { if (reason != androidx.media3.common.Player.DISCONTINUITY_REASON_AUTO_TRANSITION) events += "jump ${o.positionMs} to ${n.positionMs}" }
            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { events += "play $on" }
        })
        fun heard(during: () -> Unit): ByteArray { // everything the speaker gets, from the start to the end
            val out = ByteArrayOutputStream()
            val l = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, _ -> synchronized(out) { out.write(bytes) } }
            ShadowAudioTrack.addAudioDataListener(l)
            during(); ShadowAudioTrack.removeAudioDataListener(l)
            return synchronized(out) { out.toByteArray() }
        }
        fun file() = File(a.cacheDir, "studio").listFiles()!!.single().readBytes()
        val before = file()
        a.findViewById<View>(R.id.studio_play).performClick()
        s.toggleAudio(2); a.studioTimeline.onEdited("#2 sound muted")
        assertTrue("the old sound until the new one is there", !a.mixed); assertEquals(listOf("play true"), events)
        waitUntil(step = 10) { a.mixed }
        assertEquals("only the sound was swapped", listOf("play true"), events)
        assertTrue(!before.contentEquals(file()))

        // The other way, paused: the speaker's buffer is refilled, so ▶ starts with the new sound at once.
        waitUntil(step = 10) { sp.ended }; sp.exo.pause(); sp.seekTo(0); waitUntil(step = 10) { sp.exo.playbackState == androidx.media3.common.Player.STATE_READY }
        events.clear()
        val out = heard {
            s.toggleAudio(1); s.toggleAudio(2); a.studioTimeline.onEdited("#1 muted, #2 on"); waitUntil { a.mixed }
            assertTrue("$events", "reload" !in events); assertEquals(0L, sp.exo.currentPosition)
            sp.exo.play(); waitUntil(step = 10) { sp.ended }
        }
        val mix = file(); val fade = Studio.RATE / 50 * Studio.FRAME_BYTES
        assertArrayEquals("played what was mixed", mix.drop(fade).toByteArray(), out.takeLast(mix.size - fade).toByteArray())

        // An eye does change the picture: new cuts, going on from the very moment, and the last picture stays up meanwhile.
        s.toggleVideo(1); a.studioTimeline.onEdited("#1 hidden"); assertTrue("reload" in events)
        assertTrue(a.findViewById<androidx.media3.ui.PlayerView>(R.id.player).let { v -> v.javaClass.getDeclaredField("keepContentOnPlayerReset").apply { isAccessible = true }.getBoolean(v) })
    }

    @Test fun eyeHidesThePictureAndSpeakerMutes() = launch { a ->
        val s = twoClips(a); val t = a.studioTimeline; val length = s.length
        val eye = t.gutter * 0.25f; val speaker = t.gutter * 0.75f
        tap(a, eye, rowY(a, 1))
        assertTrue(!s.block(1).seen && s.block(1).heard); assertEquals(length, s.length)
        assertEquals(listOf(null, 2), s.runs().map { it.block?.id }); assertPlaysTheTimeline(a)
        tap(a, speaker, rowY(a, 2))
        assertTrue(s.block(2).seen && !s.block(2).heard); assertPlaysTheTimeline(a)
        val mix = File(a.cacheDir, "studio").listFiles()!!.single().readBytes(); val cut = (Studio.sample(s.start(s.block(2))) * Studio.FRAME_BYTES).toInt()
        assertTrue("clip 1 still heard", mix.take(cut).any { it.toInt() != 0 })
        assertTrue("clip 2 silent", mix.drop(cut + 4800).all { it.toInt() == 0 })
        settle(); shot(a, "20_studio_hidden_muted")
        tap(a, speaker, rowY(a, 1)); assertTrue("all muted needs no mix", a.mixed)
        tap(a, eye, rowY(a, 1)); tap(a, speaker, rowY(a, 1)); tap(a, speaker, rowY(a, 2))
        assertTrue(s.blocks.all { it.seen && it.heard }); assertPlaysTheTimeline(a)
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) = assertTrue("expected $expected ±$tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)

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
