package dev.crops

import android.net.Uri
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

/** Saving from the real activity, by finger: how many touches each job takes, clips, photos, and what was made. Every frame of the files is checked. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class SaveUiTest {
    @Before fun setUp() { assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available); ExportTest.setUp() }

    /** What the design is about: how often a finger comes down for each job (README's table; Save's menu still costs a tap of its own). */
    @Test fun touchesPerJob() = Phone.open {
        fun job(name: String, most: Int, what: () -> Unit) { touches = 0; what(); println("$name: $touches touches"); assertTrue("$name took $touches", touches <= most) }
        at(10)
        job("a photo", 1) { tap(a.shutter); waitUntil { !a.snapshotting }; assertTrue(a.lastSnapshot != null) }
        job("compress the whole video", 1) { save("Plays anywhere"); saved(SavedSession.COMPRESS) }
        job("cut one, save it", 2) { held(); save("Original"); saved() }
        at(100); job("one more, joined", 2) { held(); save("Original"); saved() }
        val before = a.studio.blocks.map { it.id }
        job("swap them, save both files", 2) {
            val (x, y) = spot(1); val r = a.result
            finger(r, x, y, x + ((a.studio.length + 200_000) * r.scale).toFloat(), y, hold = 300)
            assertEquals(before.reversed(), a.studio.blocks.map { it.id }); save("Plays anywhere"); saved(SavedSession.COMPRESS)
        }
    }

    @Test fun clipsAndPhotos() = Phone.open {
        val (one, two) = (20..34) to (80..99)
        cut(two.first, two.last); cut(one.first, one.last) // joined in the order they were cut
        save("Original"); assertTrue(a.exporting); assertEquals("Saving", text(R.id.save_title)); shot("06_saving")
        val out = saved(); settle(); shot("07_saved")
        assertTrue(out.path, Regex(".*/Download/crops/${File(DesktopEngine.video).nameWithoutExtension}_\\d{8}-\\d{6}_c1-c2\\.mp4").matches(out.path))
        assertEquals(two.toList() + one, ExportTest.identify(out.path).first); ExportTest.assertNoGaps(out.path, one.count() + two.count())
        assertEquals("Export: Saved · ${android.text.format.Formatter.formatShortFileSize(a, out.length())}", a.card.said()); assertTrue(shown(R.id.job_share)); assertTrue(!shown(R.id.job_retry)); assertEquals("SAVED", a.haptics.last)

        // The picked clip is saved alone; the same twice is two files; the first one keeps its bytes.
        val firstBytes = out.readBytes().contentHashCode()
        tapClip(2); assertEquals(2, a.picked); save("Original"); val again = saved()
        assertTrue("new file ${again.name}", again != out); assertEquals(one.toList(), ExportTest.identify(again.path).first)
        assertEquals(firstBytes, out.readBytes().contentHashCode())
        val log = ShadowLog.getLogsForTag(TAG).joinToString("\n") { it.msg }
        listOf("app: Crops ", "startup: first frame drawn", "video: open ", "video: streams", "probe: 142 frames", "work: trying MediaCodec", "work: trying software", "work: export SAVED")
            .forEach { assertTrue("log has '$it'", log.contains(it)) }

        // Hold the name: full path and ffprobe's details of the source video.
        v<View>(R.id.project).performLongClick(); waitUntil { a.lastInfo != null }
        listOf(DesktopEngine.video, "hevc (Main)", "1920×1080", "rotation -90°").forEach { assertTrue(it, a.lastInfo!!.contains(it)) }
        settle(); org.robolectric.shadows.ShadowDialog.getLatestDialog()!!.let { shot("07b_info", it.window!!.decorView); it.dismiss() }

        // A photo of the frame on screen, on the strip and on the result: a lossless PNG dated when that moment was filmed.
        a.pick(null); at(47); tap(a.shutter); waitUntil { !a.snapshotting }
        val snap = FakeMediaStore.files.getValue(a.lastSnapshot ?: error("photo failed"))
        assertTrue(snap.path, Regex(".*/Download/crops/snapshots/${File(DesktopEngine.video).nameWithoutExtension}_snapshot_\\d{8}-\\d{6}_f47\\.png").matches(snap.path))
        assertSnapshot(snap, 47); assertEquals("Photo saved", text(R.id.note_text))
        a.focus(true); a.result.show(a.studio.start(a.studio.block(2)) + 1000); tap(a.shutter); waitUntil { !a.snapshotting }
        assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), one.first)

        // Everything made waits behind the button at the left.
        tap(R.id.made); settle()
        assertEquals("newest first", listOf("photo", "photo", again.name, out.name), a.tiles.rows.map { if (it.photo) "photo" else it.file.name })
        fun size(f: File) = android.text.format.Formatter.formatShortFileSize(a, f.length())
        assertEquals("real sizes, until Android knows how long they are", listOf("Photo", "Photo", size(again), size(out)), a.tiles.rows.map { it.tag })
        val quiet = a.sheet!!.findViewById<View>(R.id.sheet_quiet)!!; val loud = a.sheet!!.findViewById<View>(R.id.sheet_loud)!!
        assertTrue(!loud.isShown); a.tiles.pick(a.tiles.rows[2].file.uri); idle(); assertTrue(quiet.isShown && loud.isShown); shotSheet("08_made")
        a.tiles.pick(a.tiles.rows[0].file.uri); idle(); assertTrue("a photo can only be shared", !quiet.isShown && loud.isShown)
        loud.performClick(); org.robolectric.Shadows.shadowOf(a).nextStartedActivity.getParcelableExtra(android.content.Intent.EXTRA_INTENT, android.content.Intent::class.java)!!
            .let { assertEquals("image/png", it.type); assertEquals(a.tiles.rows[0].file.uri, it.getParcelableExtra(android.content.Intent.EXTRA_STREAM, Uri::class.java)) }
        a.tiles.pick(null); assertTrue(!loud.isShown)
        a.closeSheet()

        // Open the joined one: a photo there comes from the original, frame for frame.
        open(out)
        assertEquals(listOf(two, one), a.probe!!.origin!!.clips); at(0)
        tap(a.shutter); waitUntil { !a.snapshotting }; assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), two.first)
        assertEquals("two joined: the original's date", ExportTest.probe.creationUs!! / 1000, FakeMediaStore.taken[out])
        turnWheel(-2); turnWheel(+6); assertTrue(a.timeline.perFrame); settle(); assertAllTilesExact(); shot("08g_working_on_export")
        projects(); a.sheet!!.findViewById<View>(R.id.sheet_quiet)!!.performClick(); assertEquals(SettingsActivity::class.java.name, org.robolectric.Shadows.shadowOf(a).nextStartedActivity.component!!.className)

    }

    /** Open what was made as [f]: the whole app works on it. */
    private fun Phone.open(f: File) { tap(R.id.made); a.tiles.pick(a.tiles.rows.first { it.file.name == f.name }.file.uri); a.sheet!!.findViewById<View>(R.id.sheet_quiet)!!.performClick(); waitUntil { a.probe != null && a.sessionId != null }; assertEquals(f, FakeMediaStore.files.getValue(a.uri!!)) }
}
