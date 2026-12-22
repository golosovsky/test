package dev.crops

import android.graphics.SurfaceTexture
import android.view.Surface
import androidx.media3.common.Player
import androidx.test.ext.junit.runners.AndroidJUnit4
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

    @Test fun pauseParksOnTheLastFrameHandedOver() {
        // It passes frames on as they lie in the file, so they must lie in order: the reference clip again, without B-frames.
        val plain = java.io.File("build/plain.mp4")
        DesktopEngine(DesktopEngine.ffDir).run("ffmpeg", listOf("-v", "error", "-y", "-i", DesktopEngine.video, "-vf", "scale=-2:240", "-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "bframes=0:log-level=none", "-tag:v", "hvc1", "-c:a", "copy", "-fps_mode", "passthrough", plain.path))
        Phone.open(plain.path) {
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
        }
    }
}
private fun assertEquals(m: String, e: Long, a: Long, d: Long) = assertTrue("$m: $e, $a", kotlin.math.abs(e - a) <= d)
