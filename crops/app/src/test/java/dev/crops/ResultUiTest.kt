package dev.crops

import android.net.Uri
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAudioTrack
import java.io.ByteArrayOutputStream
import java.io.File

/** The result under the strip, on the real activity and by finger: scrub, play, reorder, layers, mute, hide, save. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class ResultUiTest {
    private val Phone.playerOnScreen get() = v<androidx.media3.ui.PlayerView>(R.id.player).player
    private fun mix(p: Phone) = File(p.a.cacheDir, "studio").listFiles()!!.single()
    /** Two clips of a second, back to back, sound mixed. */
    private fun Phone.twoClips(): Studio { cut(30, 59); cut(90, 119); waitUntil { a.mixed && a.loudness != null }; settle(); return a.studio }
    /** What plays is what the result says: as many items as runs, and their sound is as long as the picture. */
    private fun Phone.assertPlaysTheResult() {
        waitUntil { a.mixed }
        assertEquals(a.studio.runs().size, a.resultPlayer!!.exo.mediaItemCount)
        assertEquals(Studio.sample(a.studio.length) * Studio.FRAME_BYTES, mix(this).length())
    }

    @Test fun scrubAndPlay() = Phone.open {
        cut(90, 104); cut(30, 59); waitUntil { a.mixed }; settle()
        val s = a.studio; val t = a.result
        assertEquals("not looked at yet: no second player", null, a.resultPlayer); assertEquals(a.player, playerOnScreen)
        assertEquals("it waits at its end, for the next clip", s.length, t.position)
        drag(t, 5000f); assertEquals("stops at the start", 0L, t.position)
        val sp = a.resultPlayer!!
        assertTrue(a.onResult); assertEquals(sp.exo, playerOnScreen); assertEquals("the strip steps back", 0.55f, v<View>(R.id.strip_lane).alpha, 0f)
        settle(); shot("11_result"); assertEquals(setOf(1, 2), t.drawn.toSet())

        // One second to the left is one second later, and the player shows that moment's frame.
        drag(t, -(1_000_000 * t.scale).toFloat())
        assertTrue("at ${t.position}", t.position in 900_000..1_050_000)
        val (frame, shownAt) = s.frameAt(t.position)!!
        assertTrue("clip #2 follows #1's half second", frame in 44..47)
        assertEquals(1, sp.exo.currentMediaItemIndex)
        assertEquals((shownAt - s.runs()[1].from) / 1000, sp.exo.currentPosition)
        assertEquals("of 0:0" + "%.3f".format(s.length / 1000 / 1000.0), text(R.id.time_sub))
        drag(t, -9000f); assertEquals("and at the end", s.length, t.position)

        // Play from the end: starts over. What reaches the speaker is the mix, every sample, across the cut.
        val heard = ByteArrayOutputStream()
        ShadowAudioTrack.addAudioDataListener { _, bytes, _ -> synchronized(heard) { heard.write(bytes) } }
        // The player, parked on the last frame, may first queue that frame's sound, before or after we press play.
        waitUntil(step = 10) { sp.exo.playbackState == Player.STATE_READY || sp.ended }
        val play = v<View>(R.id.play)
        val story = mutableListOf<String>() // Robolectric's speaker takes sound instantly, so playing is over in a blink
        sp.exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { story += if (isPlaying) "play ${sp.position / 1000}, button ${play.contentDescription}" else "stop" }
            override fun onMediaItemTransition(item: androidx.media3.common.MediaItem?, reason: Int) { story += "run ${sp.exo.currentMediaItemIndex}" }
        })
        tap(v<View>(R.id.player)) // the picture itself plays, as the button does
        waitUntil(step = 10) { sp.ended && story.lastOrNull() == "stop" }
        println("played: $story")
        assertTrue("$story", Regex("run 0, play \\d{1,3}, button Pause, run 1, stop").matches(story.joinToString()))
        idle()
        assertEquals(s.length, t.position); assertEquals("Play", play.contentDescription.toString())
        val mix = mix(this).readBytes()
        val queued = heard.size() - mix.size
        println("queued $queued, then heard ${mix.size} bytes")
        val fade = Studio.RATE / 50 * Studio.FRAME_BYTES // ExoPlayer fades in the first 20 ms, so starting doesn't click
        assertTrue("only the parked frame's sound besides the mix: $queued bytes", queued in 0..Studio.RATE / 25 * Studio.FRAME_BYTES)
        assertArrayEquals(mix.drop(fade).toByteArray(), heard.toByteArray().drop(queued + fade).toByteArray())

        // Touching the strip goes back to what was filmed; cutting on goes there by itself.
        drag(a.strip, -100f); assertTrue(!a.onResult); assertEquals(a.player, playerOnScreen); assertEquals(1f, v<View>(R.id.strip_lane).alpha, 0f)
        drag(t, 200f); assertTrue(a.onResult); cut(5, 9); assertTrue(!a.onResult); assertEquals(s.length, t.position)
        // Opening another video starts over.
        a.openArtifact(Library.Item(Uri.fromFile(File(DesktopEngine.video)), "again.mp4", 0, 0, 0))
        assertTrue(a.studio !== s && a.studio.blocks.isEmpty() && !a.onResult)
    }

    /** Under the result the strip shows where in the video that is: along a clip, a jump at each cut, and on from there. */
    @Test fun theStripFollowsTheResult() = Phone.open {
        cut(90, 104); cut(30, 59); waitUntil { a.mixed }; settle()
        val s = a.studio; val t = a.result; val parked = a.currentFrame()
        fun strip() = a.frameUnderPlayhead()
        fun follows() { val f = s.frameAt(t.position.coerceAtMost(s.length - 1))!!.first; waitUntil { strip() == f } }
        drag(t, 5000f); waitUntil { strip() == 90 }
        assertEquals("the strip's own player isn't moved along: one video decodes at a time", parked, a.currentFrame())
        val seen = mutableListOf<Int>()
        a.zoomTo(a.timeline.zoom + 3); idle() // closer, for small steps
        while (t.position < s.length && seen.size < 60) { drag(t, -60 * d); follows(); seen += strip()!! } // slower would be a hold
        a.zoomTo(a.timeline.zoom - 3); idle()
        println("strip under the result: $seen")
        assertTrue("$seen: through #1, then a jump back to #2", seen.zipWithNext().count { (p, n) -> n < p } == 1 && seen.first() in 91..104 && seen.last() == 59)
        drag(t, 5000f); drag(t, -(1_000_000 * t.scale).toFloat()); follows(); assertTrue(strip()!! in 40..47); settle(); shot("11b_strip_follows")

        // Zooming keeps that moment under the line; playing takes the strip along to the end.
        val here = strip()!!; a.zoomTo(a.timeline.zoom + 1); idle(); waitUntil { strip() == here }; a.zoomTo(a.timeline.zoom - 1); idle()
        a.play(); waitUntil(step = 10) { a.resultPlayer!!.ended }; waitUntil { strip() == 59 }

        // The strip and the shutter go on from the moment that was under the line.
        drag(t, 5000f); waitUntil { strip() == 90 }
        held(); assertTrue(!a.onResult); assertEquals("a clip begins there", 90, s.clips.maxBy { it.id }.frames.first)
        a.focus(true); drag(t, 5000f); waitUntil { strip() == 90 }
        drag(a.strip, -100f); assertTrue(!a.onResult); assertTrue("on from f90: f${a.currentFrame()}", a.currentFrame() in 91..112); assertEquals(a.currentFrame(), strip())
    }

    @Test fun holdingAClipReordersTheRow() = Phone.open {
        val s = twoClips(); val t = a.result; cut(5, 9); a.focus(true); drag(t, 5000f); settle()
        // Without holding, a drag scrubs and moves nothing.
        val was = s.blocks; val (x2, y) = spot(2)
        finger(t, x2, y, x2 - 60 * d, y, hold = 30); assertEquals(was, s.blocks); assertTrue(t.position > 0); drag(t, 5000f)
        tapClip(2); assertEquals(2, a.picked); settle(); shot("12_result_picked")
        tapClip(2); assertNull("again lets go", a.picked); tapClip(2)
        tap(t, t.xOf(-300_000), y); assertNull("an empty spot too", a.picked)

        // Held it comes along; the others make room as it passes them.
        finger(t, x2, y, t.xOf(-200_000), y, hold = 300) { assertEquals(listOf(2, 1, 3), s.blocks.map { it.id }); idle(); shot("13_result_moving") }
        assertEquals(listOf(2, 1, 3), s.blocks.map { it.id }); assertTrue(!s.edited); assertEquals(1, t.haptics.felt["GRAB"]); assertEquals("it stays picked", 2, a.picked)
        s.blocks.zipWithNext { p, q -> assertEquals(s.end(p), s.start(q)) }; assertPlaysTheResult()
        // Held at the side, the row scrolls on until the end.
        val (x, _) = spot(2); finger(t, x, y, t.width - 10f, y, hold = 300, wait = 2500); assertEquals(listOf(1, 3, 2), s.blocks.map { it.id })
        tap(R.id.undo); tap(R.id.undo); assertEquals(was, s.blocks); assertPlaysTheResult()
        val (x3, _) = spot(3); finger(t, x3, y, x3 + 1, y, hold = 300); assertEquals("picked up and put back: nothing to undo", was, s.blocks)
        tap(R.id.undo); assertEquals("the last cut goes", listOf(1, 2), s.blocks.map { it.id })
    }

    @Test fun layersPlaceClipsAnywhere() = Phone.open {
        val s = twoClips(); val t = a.result; val preview = v<View>(R.id.player).height
        tap(R.id.layers); drag(t, 5000f); settle(); assertTrue(t.layers && a.onResult); assertEquals(188 * d, t.height.toFloat(), 1f); assertTrue(v<View>(R.id.player).height < preview)
        shot("14_layers")
        // 0.5 s later leaves black between the clips.
        val (x2, y2) = spot(2, 200_000); val from = s.start(s.block(2)); val dx = (0.5e6 * t.scale).toFloat()
        finger(t, x2, y2, x2 + dx, y2, hold = 300)
        assertEquals(from + 500_000.0, s.start(s.block(2)).toDouble(), 2 / t.scale)
        assertEquals(listOf(1, null, 2), s.runs().map { it.block?.id }); assertTrue(s.edited); assertPlaysTheResult(); settle(); shot("15_layers_gap")
        // Back, let go a few px short: it catches on clip 1's end, exactly.
        val (x, _) = spot(2, 200_000)
        finger(t, x, y2, x - dx + 12, y2, hold = 300); assertEquals(s.end(s.block(1)), s.start(s.block(2)))
        // Up a row and over clip 1: now clip 2 is on top. Far left: the wall is 0.
        val (up, _) = spot(2, 200_000)
        finger(t, up, rowY(2), t.gutter + 60f * d, rowY(1), hold = 300)
        assertEquals(listOf(2, 1), s.blocks.map { it.id }); assertEquals(0L, s.start(s.block(2))); assertEquals(90, s.frameAt(0)!!.first); assertPlaysTheResult()
        // Held at the right side, the result scrolls on under the finger and the clip keeps going.
        val far = t.width - 20f; val (x1, y1) = spot(1)
        finger(t, x1, y1, far, y1, hold = 300, wait = 1500)
        assertTrue("moved to ${s.start(s.block(1))}", s.start(s.block(1)) > ((far - t.width / 2f) / t.scale).toLong() + 100_000); assertPlaysTheResult()
        // A new clip keeps all that and lands on top, at the end; without the layers it is still one row's height.
        val edits = s.blocks; val end = s.length; cut(5, 9)
        assertEquals(edits, s.blocks.drop(1)); assertEquals(end, s.start(s.block(3)))
        tap(R.id.layers); settle(); assertEquals(46 * d, t.height.toFloat(), 1f); assertEquals(edits, s.blocks.drop(1)); shot("16_placed_in_one_row")
    }

    @Test fun twentyClipsInLayersScroll() = Phone.open {
        repeat(20) { a.studio.add(it * 7, it * 7 + 5) }; a.edited("twenty clips")
        val s = a.studio; val t = a.result
        tap(R.id.layers); drag(t, 9000f); waitUntil { a.mixed && a.loudness != null }; settle(); shot("17_layers_20")
        val first = t.drawn.toList()
        assertTrue("only the rows on screen are drawn: $first", first.first() == 1 && first.size in 2..4)
        val at = t.position
        drag(t, 0f, -0.8f * t.height); assertTrue(t.rowScroll > t.rowHeight); assertEquals("scrolling rows doesn't scrub", at, t.position)
        repeat(14) { drag(t, 0f, -0.8f * t.height) }
        drag(t, -9000f); pass(400); t.drawToBitmap(); assertEquals("the last row", 20, t.drawn.last())
        val b = t.drawToBitmap() // the white line runs over every row, but not through the button for a song
        for (y in 0 until t.laneOnScreen().first.toInt() step 7) assertEquals("white at $y", 0xFFFFFFFF.toInt(), b.getPixel(b.width / 2, y))
        drag(t, 9000f); drag(t, -(1_500_000 * t.scale).toFloat())
        pass(300); t.drawToBitmap()
        assertTrue("the rows follow the clip under the white line: ${t.drawn}", s.runs()[s.runIndexAt(t.position)].block!!.id in t.drawn)
        // The ring zooms around the white line.
        val here = t.position; val scale = t.scale
        drag(v<View>(R.id.zoom_wheel), -2.5f * a.resources.getDimensionPixelSize(R.dimen.wheel_step)); assertTrue("zoomed in", t.scale > scale * 1.9); assertEquals(here, t.position)
    }

    /** Save makes the file the result shows, and it can be opened like any video. */
    @Test fun saveMakesTheResultANewVideo() = Phone.open {
        val s = twoClips(); s.remember(); s.move(2, -300_000); s.toRow(2, 0); a.edited("overlaid")
        val length = s.length; val shots = s.shots(); waitUntil { a.mixed }
        save("Original"); assertTrue(a.exporting)
        val service = shadowOf(a.application).nextStartedService
        assertEquals("a service keeps it going when minimized", WorkService::class.java.name, service.component!!.className)
        val running = Robolectric.buildService(WorkService::class.java, service).create().startCommand(0, 1)
        assertTrue(shadowOf(running.get()).lastForegroundNotification.extras.getString("android.title")!!.contains("_studio_"))
        assertEquals(android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, running.get().foregroundServiceType)
        s.move(2, 1_000_000) // edits made meanwhile are not in the file
        val file = saved()
        assertEquals("and goes when done", null, WorkService.title); assertEquals(service.component, shadowOf(a.application).nextStoppedService.component)
        running.destroy()
        assertTrue(file.path, file.parent!!.endsWith("Download/crops/studio"))
        val e = Engine.instance as DesktopEngine
        val made = Export.parseProbe(e.ffprobe(Export.probeStreamsArgs(file.path)), e.ffprobe(Export.probeFramesArgs(file.path)))!!
        assertEquals(shots.sumOf { it.frames!!.count() }, made.pts.size); assertEquals(length / 1e6, Taken.durationUs(made.pts) / 1e6, 0.034)
        assertEquals("knows its source frames", Origin.STUDIO to shots.map { it.frames }, made.origin!!.kind to made.origin!!.clips)
        assertEquals(a.probe!!.creationUs, made.creationUs)
        tap(R.id.made); a.openArtifact(a.tiles.rows.first { it.file.name == file.name }.file); waitUntil { a.uri == a.lastExport && a.probe != null }
        assertEquals(made.pts.size, a.probe!!.pts.size)
    }

    /** Muting while it plays changes what is heard and nothing else: no reload, no jump, no black. */
    @Test fun mutingWhilePlayingNeverTouchesThePicture() = Phone.open {
        val s = twoClips(); a.focus(true); drag(a.result, 9000f); val sp = a.resultPlayer!!
        val events = mutableListOf<String>()
        waitUntil(step = 10) { sp.exo.playbackState == Player.STATE_READY }
        sp.exo.addListener(object : Player.Listener {
            override fun onTimelineChanged(t: androidx.media3.common.Timeline, reason: Int) { if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) events += "reload" }
            override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) { if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) events += "jump ${o.positionMs} to ${n.positionMs}" }
            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { events += "play $on" }
        })
        fun heard(during: () -> Unit): ByteArray { // everything the speaker gets, from the start to the end
            val out = ByteArrayOutputStream()
            val l = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, _ -> synchronized(out) { out.write(bytes) } }
            ShadowAudioTrack.addAudioDataListener(l)
            during(); ShadowAudioTrack.removeAudioDataListener(l)
            return synchronized(out) { out.toByteArray() }
        }
        val before = mix(this).readBytes()
        a.play()
        s.toggleAudio(2); a.edited("#2 sound muted")
        assertTrue("the old sound until the new one is there", !a.mixed); assertEquals(listOf("play true"), events)
        waitUntil(step = 10) { a.mixed }
        assertEquals("only the sound was swapped", listOf("play true"), events)
        assertTrue(!before.contentEquals(mix(this).readBytes()))

        // The other way, paused: the speaker's buffer is refilled, so ▶ starts with the new sound at once.
        waitUntil(step = 10) { sp.ended }; sp.exo.pause(); sp.seekTo(0); waitUntil(step = 10) { sp.exo.playbackState == Player.STATE_READY }
        events.clear()
        val out = heard {
            s.toggleAudio(1); s.toggleAudio(2); a.edited("#1 muted, #2 on"); waitUntil { a.mixed }
            assertTrue("$events", "reload" !in events); assertEquals(0L, sp.exo.currentPosition)
            sp.exo.play(); waitUntil(step = 10) { sp.ended }
        }
        val mix = mix(this).readBytes(); val fade = Studio.RATE / 50 * Studio.FRAME_BYTES
        assertArrayEquals("played what was mixed", mix.drop(fade).toByteArray(), out.takeLast(mix.size - fade).toByteArray())

        // An eye does change the picture: new cuts, going on from the very moment, and the last picture stays up meanwhile.
        s.toggleVideo(1); a.edited("#1 hidden"); assertTrue("reload" in events)
    }

    @Test fun eyeHidesThePictureAndSpeakerMutes() = Phone.open {
        val s = twoClips(); val t = a.result; val length = s.length
        tap(R.id.layers); settle()
        fun eye(id: Int) = tap(t, t.gutter * 0.25f, rowY(id))
        fun speaker(id: Int) = tap(t, t.gutter * 0.75f, rowY(id))
        eye(1)
        assertTrue(!s.block(1).seen && s.block(1).heard); assertEquals(length, s.length); assertNull("not picked by it", a.picked)
        assertEquals(listOf(null, 2), s.runs().map { it.block?.id }); assertPlaysTheResult()
        speaker(2)
        assertTrue(s.block(2).seen && !s.block(2).heard); assertPlaysTheResult()
        val mix = mix(this).readBytes(); val cut = (Studio.sample(s.start(s.block(2))) * Studio.FRAME_BYTES).toInt()
        assertTrue("clip 1 still heard", mix.take(cut).any { it.toInt() != 0 })
        assertTrue("clip 2 silent", mix.drop(cut + 4800).all { it.toInt() == 0 })
        settle(); shot("18_hidden_muted")
        speaker(1)
        assertTrue("all muted needs no mix", a.mixed)
        repeat(3) { tap(R.id.undo) }
        assertTrue(s.blocks.all { it.seen && it.heard }); assertPlaysTheResult()
    }
}
