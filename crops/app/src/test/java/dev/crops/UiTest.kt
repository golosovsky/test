package dev.crops

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.asImage
import coil3.request.SuccessResult
import coil3.test.FakeImageLoaderEngine
import coil3.video.videoFrameMicros
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The real activity on a Robolectric Android 16 runtime, sized like a Galaxy S25 FE. FFmpeg is the
 * desktop 9.1 binary (same command lines), thumbnails are real frames of the clip. The test drags the
 * scrub strip with touch events, zooms, marks IN/OUT, multi-selects in pick order and exports, then
 * checks every frame of the exported file. Screenshots of each step go to app/build/screens/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class UiTest {

    private val screens = File("build/screens").apply { mkdirs() }
    private lateinit var thumbs: File

    @Before fun setUp() {
        assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
        ExportTest.setUp()
        Engine.instance = ExportTest.engine
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
        // Real frames for the strip: every frame, display-rotated, extracted once with desktop FFmpeg.
        thumbs = File(ExportTest.work, "thumbs").apply { mkdirs() }
        if (thumbs.list().isNullOrEmpty()) ExportTest.engine.run("ffmpeg", listOf("-v", "error", "-i", DesktopEngine.video,
            "-vf", "scale=-2:200", "-fps_mode", "passthrough", "-start_number", "0", "${thumbs.path}/%04d.jpg"))
        val pts = ExportTest.probe.pts
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(ctx).components {
            add(FakeImageLoaderEngine.Builder().addInterceptor { chain ->
                val i = pts.indexOfFirst { it >= chain.request.videoFrameMicros }.coerceAtLeast(0)
                val bmp: Bitmap = BitmapFactory.decodeFile(File(thumbs, "%04d.jpg".format(i)).path)
                SuccessResult(bmp.asImage(), chain.request)
            }.build())
        }.build())
    }

    @Test fun scrubMarkSelectExport() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.fromFile(File(DesktopEngine.video)),
            ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).onActivity { a ->
            waitUntil { a.probe != null }
            settle(); shot(a, "01_opened")
            assertEquals(0, a.currentFrame())

            // Zoom from 1 s per tile down to single frames with the + button.
            repeat(4) { a.findViewById<View>(R.id.zoom_in).performClick() }
            assertTrue(a.timeline.perFrame)
            settle(); shot(a, "02_frame_zoom")

            // Scratch forward ~30 frames by dragging the strip left, like Gallery.
            val tile = a.resources.getDimensionPixelSize(R.dimen.tile_width)
            drag(a.strip, -30f * tile)
            val in1 = a.currentFrame()
            assertEquals("playhead and player agree", in1, a.frameUnderPlayhead())
            assertTrue("dragged ~30 frames, at $in1", in1 in 27..31)
            a.findViewById<View>(R.id.mark).performClick()
            settle(); shot(a, "03_in_marked")

            // Scratch back and forth, ending ~15 frames later, then OUT.
            drag(a.strip, -20f * tile); drag(a.strip, +5f * tile)
            val out1 = a.currentFrame()
            assertEquals(in1 + 15, out1, 2)
            a.findViewById<View>(R.id.mark).performClick()
            assertEquals(Session.Clip(1, in1, out1), a.session.clips.single())
            settle(); shot(a, "04_clip1")

            // Zoom out to 1 s per tile: clip #1 stays visible on the strip; make clip #2 around 3 s.
            repeat(4) { a.findViewById<View>(R.id.zoom_out).performClick() }
            drag(a.strip, -1.6f * tile)
            val in2 = a.currentFrame()
            a.findViewById<View>(R.id.mark).performClick()
            drag(a.strip, -0.6f * tile)
            val out2 = a.currentFrame()
            a.findViewById<View>(R.id.mark).performClick()
            assertTrue("clip 2 after clip 1: $in2..$out2", in2 > out1 && out2 > in2)
            settle(); shot(a, "05_two_clips_zoomed_out")

            // Long-press #2 (becomes ①), then tap #1 (②): export joins them in that order.
            val chips = a.findViewById<ChipGroup>(R.id.clips)
            (chips.getChildAt(1) as Chip).performLongClick()
            (chips.getChildAt(0) as Chip).performClick()
            assertEquals(listOf(2, 1), a.session.selection)
            assertTrue((chips.getChildAt(1) as Chip).text.startsWith("① #2"))
            assertTrue((chips.getChildAt(0) as Chip).text.startsWith("② #1"))
            settle(); shot(a, "06_multi_select")

            a.findViewById<View>(R.id.export).performClick()
            waitUntil(120_000) { !a.exporting }
            settle(); shot(a, "07_exported")
            val out = FakeMediaStore.files.getValue(a.lastExport ?: error("export failed"))
            assertTrue(out.path, Regex(".*/Download/crops/ref_\\d{8}-\\d{6}_c2-c1\\.mp4").matches(out.path))
            val (ids, _) = ExportTest.identify(out.path)
            assertEquals((in2..out2).toList() + (in1..out1).toList(), ids)
            ExportTest.assertNoGaps(out.path, ids.size)
            println("exported ${out.name}: frames $in2..$out2 then $in1..$out1 (${ids.size})")

            // Export the same selection again: a second, new file; the first one keeps its bytes.
            val firstBytes = out.readBytes().contentHashCode()
            a.findViewById<View>(R.id.export).performClick()
            waitUntil(120_000) { !a.exporting }
            val again = FakeMediaStore.files.getValue(a.lastExport ?: error("second export failed"))
            println("exported again: ${again.name}")
            assertTrue("new file ${again.name}", again != out && again.length() > 0)
            assertEquals(firstBytes, out.readBytes().contentHashCode())

            // The Logcat story a shared log would tell.
            val log = ShadowLog.getLogsForTag(TAG).joinToString("\n") { it.msg }
            listOf("Crops ", "open ", "streams:", "probe: 142 frames", "export: trying MediaCodec", "export: trying libx264", "export saved")
                .forEach { assertTrue("log has '$it'", log.contains(it)) }
        }
    }

    // ---- helpers ----

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun waitUntil(timeoutMs: Long = 30_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            idle(); Thread.sleep(20)
        }
        idle()
    }

    /** Let async work (thumbnail loads, player) land before a screenshot. */
    private fun settle() = repeat(15) { idle(); Thread.sleep(20) }

    /** A slow finger drag (no fling): negative dx = finger moves left = later frames. */
    private fun drag(v: View, dx: Float) {
        val y = v.height / 2f; val x0 = v.width / 2f
        val down = SystemClock.uptimeMillis(); var t = down
        v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_DOWN, x0, y, 0))
        val steps = 40
        for (i in 1..steps) {
            t += 200
            v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_MOVE, x0 + dx * i / steps, y, 0))
            idle()
        }
        t += 1000
        v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_MOVE, x0 + dx, y, 0))
        v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_UP, x0 + dx, y, 0))
        idle()
    }

    private fun shot(a: MainActivity, name: String) {
        File(screens, "$name.png").outputStream().use { a.window.decorView.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected ±$tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)
}
