package dev.crops

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pausing never steps back: the player gives the screen frames ahead of its clock, and those are what one sees. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class PauseTest {
    @get:Rule val decoder = PretendDecoder(200_000)

    @Test fun theFrameOnScreenIsWhereItRests() {
        val pts = LongArray(300) { it * 1_000_000L / 30 }
        assertEquals("two frames ahead, as in the owner's recording", 326, Export.restingFrame(LongArray(400) { it * 33_366L + 1 }, 10_833, 326 * 33_366L + 1))
        assertEquals("nothing handed over yet", 3, Export.restingFrame(pts, 110, Long.MIN_VALUE + 1))
        assertEquals("a frame from before a jump doesn't count", 3, Export.restingFrame(pts, 110, 5_000_000))
        assertEquals("never back", 3, Export.restingFrame(pts, 110, 33_333))
        assertEquals("already there", 3, Export.restingFrame(pts, 100, 100_000))
        assertEquals("the last one", 299, Export.restingFrame(pts, 9_960, pts[299]))
    }

    /** The owner's recording of 0.21.2: minimized while playing, it was still heard, and at the end it began the last frame again and again. */
    @Test fun atTheEndItStops() = Phone.open(plain("end")) {
        val last = a.probe!!.pts.lastIndex; var plays = 0
        a.player.setVideoSurface(Surface(SurfaceTexture(0)))
        a.player.addListener(object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) plays++ } })
        at(last - 10); tap(R.id.play)
        waitUntil(step = 10) { a.player.playbackState == Player.STATE_ENDED || a.currentFrame() == last && !a.player.isPlaying }
        repeat(60) { pass(16); Thread.sleep(16) }
        assertEquals("times it began to play", 1, plays); assertTrue(!a.player.playWhenReady)
        assertEquals(last, a.currentFrame()); assertEquals(last, a.frameUnderPlayhead())
        assertEquals(a.getString(R.string.play), v<android.view.View>(R.id.play).contentDescription)
        tap(R.id.play); waitUntil(step = 10) { a.player.isPlaying } // from the end, start over
        assertTrue("f${a.currentFrame()}", a.currentFrame() < last - 10)
        a.play()

        // The result too: changed after it has played to its end, it must not start by itself.
        cut(0, 10); val id = cut(20, 30); a.focus(true); val sp = a.resultPlayer!!; sp.exo.setVideoSurface(Surface(SurfaceTexture(0)))
        a.play(); waitUntil(step = 10) { sp.ended }; idle()
        assertTrue(!sp.exo.playWhenReady); assertEquals("the line stays at the end", a.studio.length, a.result.position)
        tapClip(id); tap(R.id.bin)
        repeat(30) { pass(16); Thread.sleep(16) }
        assertTrue(!sp.exo.isPlaying && !sp.exo.playWhenReady)
    }

    @Test fun minimizedItIsSilentAndWaitsWhereItWas() = Phone.open(plain("away")) {
        val android = InstrumentationRegistry.getInstrumentation()
        /** Home while [p] plays, a while elsewhere, and back. */
        fun away(what: String, p: Player, place: () -> Int?) {
            assertTrue("$what plays", p.isPlaying); val from = place()!!
            android.callActivityOnPause(a); android.callActivityOnStop(a)
            assertTrue("$what plays on, unseen", !p.playWhenReady)
            repeat(30) { idle(); Thread.sleep(5) }; val there = place()!!
            assertTrue("$what: f$from, then f$there", there - from in 0..2) // up to the frame already on screen
            android.callActivityOnRestart(a); android.callActivityOnStart(a); android.callActivityOnResume(a)
            repeat(30) { idle(); Thread.sleep(5) }
            assertTrue("$what starts by itself", !p.playWhenReady); assertEquals("$what is where it was", there, place()); assertEquals(there, a.frameUnderPlayhead())
            // And goes on from there; from the end it starts over: Robolectric's speaker may have swallowed the whole result at once.
            val starts = mutableListOf<Long>()
            val l = object : Player.Listener { override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) starts += p.currentPosition } }
            val stood = p.currentPosition; p.addListener(l); tap(R.id.play); waitUntil(step = 5) { starts.isNotEmpty() }; p.removeListener(l)
            val expected = if (there == 100 && p !== a.player) 0L else stood
            assertTrue("$what stood at $stood ms, f$there, went on from $starts", starts.single() - expected in 0L..100L)
            if (p === a.player) waitUntil(step = 5) { place()!! > there + 3 }
            if (p.playWhenReady) tap(R.id.play)
            idle(); assertTrue(!p.playWhenReady)
        }
        a.player.setVideoSurface(Surface(SurfaceTexture(0)))
        at(5); a.play(); waitUntil(step = 5) { a.currentFrame() > 12 }
        away("the video", a.player) { a.currentFrame() }

        cut(0, 100); a.focus(true); val sp = a.resultPlayer!!; sp.exo.setVideoSurface(Surface(SurfaceTexture(0)))
        a.result.show(0); sp.seekTo(0); a.play(); waitUntil(step = 5) { sp.exo.isPlaying && sp.position > 200_000 }
        away("the result", sp.exo) { a.studio.frameAt(a.result.position)?.first }
    }

    /** The pretend decoder passes frames on as they lie in the file, so they must lie in order: the reference clip again, without B-frames. */
    private fun plain(name: String) = java.io.File("build/plain-$name.mp4").also { plain ->
        DesktopEngine(DesktopEngine.ffDir).run("ffmpeg", listOf("-v", "error", "-y", "-i", DesktopEngine.video, "-vf", "scale=-2:240", "-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "bframes=0:log-level=none", "-tag:v", "hvc1", "-c:a", "copy", "-fps_mode", "passthrough", plain.path))
    }.path

    @Test fun pauseParksOnTheLastFrameHandedOver() {
        Phone.open(plain("pause")) {
            val pts = a.probe!!.pts; val seeks = mutableListOf<Int>() // by how many frames
            a.player.setVideoSurface(Surface(SurfaceTexture(0))) // Robolectric's PlayerView never gets one
            a.player.addListener(object : Player.Listener {
                override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) { seeks += Export.frameAt(pts, n.positionMs) - Export.frameAt(pts, o.positionMs) }
            })
            var ahead = 0
            for (from in listOf(3, 40, 77)) {
                at(from); a.play(); waitUntil(step = 5) { a.currentFrame() > from + 8 }
                seeks.clear(); val clock = a.currentFrame(); a.play(); val given = Export.frameAt(pts, a.handed / 1000)
                repeat(20) { idle(); Thread.sleep(5) }
                println("paused at f$clock by the clock, rests on f${a.currentFrame()}, handed ${a.handed}, pts ${pts[a.currentFrame()]}, moved $seeks")
                assertTrue(!a.player.isPlaying); assertTrue("not before f$given, which the screen had at the pause", a.currentFrame() >= given)
                assertTrue("$seeks: not back", seeks.all { it >= 0 })
                assertEquals("the last frame handed over", pts[a.currentFrame()], a.handed, 1)
                assertEquals(ms(a.currentFrame()), a.player.currentPosition); assertEquals(a.currentFrame(), a.frameUnderPlayhead())
                assertEquals("f${a.currentFrame()}", text(R.id.time_sub))
                ahead += a.currentFrame() - clock
            }
            assertTrue("the player does run ahead here, or this tests nothing", ahead > 0)

            // A clip made by holding ends on that frame too.
            at(20); val s = a.shutter
            finger(s, 60f, 60f, hold = 300) { waitUntil(step = 5) { a.currentFrame() > 30 }; seeks.clear() }
            repeat(20) { idle(); Thread.sleep(5) }
            println("cut ${a.studio.clips}, moved $seeks")
            assertTrue("$seeks", seeks.all { it >= 0 }); assertEquals(a.currentFrame(), a.studio.clips.single().b)

            // The result: its place, and so a photo of it, is the frame on screen; also when that is already past a cut.
            cut(100, 110); a.focus(true); val sp = a.resultPlayer!!; sp.exo.setVideoSurface(Surface(SurfaceTexture(0)))
            val s2 = a.studio; val cut = s2.runs()[1].from; ahead = 0
            // Every frame of the result can be stood on: FFmpeg rounds a frame's time and ExoPlayer cuts it off, 1 µs apart.
            val frames = s2.blocks.flatMap { b -> b.video.map { s2.videoFrom(b) + pts[it] - pts[b.video.first] } }
            assertEquals("frames that show another", emptyList<Long>(), frames.filter { t ->
                sp.seekTo(t); waitUntil { sp.exo.playbackState == Player.STATE_READY } // drawn, that is
                sp.handed - (t - s2.runs()[s2.runIndexAt(t)].from) !in -1L..1L
            })
            for (stop in listOf(150_000L, cut - 20_000, cut + 100_000)) {
                a.result.show(0); sp.seekTo(0); waitUntil(step = 5) { sp.exo.playbackState == Player.STATE_READY }
                a.play(); waitUntil(step = 1) { sp.position >= stop }
                val clock = s2.frameAt(sp.position)!!.first; a.play()
                repeat(20) { idle(); Thread.sleep(5) }
                val (f, at) = s2.frameAt(a.result.position)!!
                println("result paused by ${stop / 1000} ms at f$clock by the clock, rests on f$f, handed ${sp.handed}")
                assertTrue(!sp.exo.isPlaying); waitUntil(5000) { sp.handed - (at - s2.runs()[s2.runIndexAt(at)].from) in -1L..1L } // that is the frame on screen
                assertEquals("the strip shows it too", f, a.frameUnderPlayhead())
                if (f != clock) ahead++
            }
            assertTrue("$ahead", ahead > 0)

            // Paused when the player is past the cut, even at the end, but the screen hasn't heard of it yet: the line goes along.
            a.result.show(0); sp.seekTo(0); waitUntil(step = 5) { sp.exo.playbackState == Player.STATE_READY }
            a.play(); waitUntil(step = 1) { sp.position >= cut - 250_000 }
            val last = s2.blocks[1].video.run { pts[last] - pts[first] }; var waited = 0; var past = false
            fun onlyThePlayer() { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + 1); Thread.sleep(5) }
            while (waited++ < 1000 && !(past && sp.handed >= last)) { val before = sp.handed; onlyThePlayer(); if (sp.handed < before) past = true }
            repeat(60) { onlyThePlayer() } // the last frame's time, too
            assertTrue("played through", past); assertEquals("and the screen doesn't know", 0, sp.exo.currentMediaItemIndex)
            a.play(); repeat(20) { idle(); Thread.sleep(5) }
            println("paused past the cut: line at ${a.result.position / 1000} ms, player ${sp.position / 1000} ms, ended ${sp.ended}, cut at ${cut / 1000} ms")
            assertTrue(!sp.exo.playWhenReady); assertEquals(if (sp.ended) s2.length else sp.position, a.result.position)
            assertEquals(s2.blocks[1].video.last, a.frameUnderPlayhead())
        }
    }
}
private fun assertEquals(m: String, e: Long, a: Long, d: Long) = assertTrue("$m: $e, $a", kotlin.math.abs(e - a) <= d)
