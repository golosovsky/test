package dev.crops

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import dev.crops.Phone.Companion.context
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

/** Projects of several videos, by finger: from the start screen to the saved file. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class SeveralUiTest {
    private val dir get() = File(DesktopEngine.video).parentFile!!
    private val a1 get() = File(DesktopEngine.video)
    private val b1 get() = File(dir, "20261221_102538.mp4")
    private val c1 get() = File(dir, "20261221_102546.mp4")

    @Before fun setUp() { Phone.setUp(); ExportTest.setUp() }

    private fun Phone.count(most: Int, name: String, what: () -> Unit) { touches = 0; what(); println("$name: $touches touches"); assertTrue("$name took $touches", touches <= most) }
    /** Android's picker is up; [files] are chosen in it. */
    private fun Phone.choose(vararg files: File) {
        val asked = shadowOf(a).nextStartedActivityForResult.intent
        assertTrue("several at once", asked.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)); assertEquals("video/*", asked.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!.single())
        val all = files.map { ClipData.Item(Uri.fromFile(it)) }
        val answer = Intent().apply { clipData = ClipData("", arrayOf("video/mp4"), all[0]).also { c -> all.drop(1).forEach(c::addItem) } }
        shadowOf(a).receiveResult(asked, if (files.isEmpty()) Activity.RESULT_CANCELED else Activity.RESULT_OK, answer)
    }
    private fun started(test: Phone.() -> Unit) = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { app -> app.onActivity { a -> Phone.on(a, test) }; Unit }
    /** A project of all three. */
    private fun three(test: Phone.() -> Unit) = started {
        a.findViewById<View>(R.id.start_new).let(::tap); choose(a1, b1, c1); waitUntil { a.videos.size == 3 && a.files.isShown }; settle(); test()
    }
    private fun Phone.tab(id: Int) { tap(a.files.tab(id)!!); idle() }

    @Test fun fromTheStartToTheSavedFile() = started {
        assertTrue(a.starting); assertTrue(shown(R.id.start_empty)); settle(); shot("50_start_empty")
        count(1, "Settings") { tap(R.id.start_settings) }; assertEquals(SettingsActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        v<EditText>(R.id.start_name).setText("Morning / balcony")
        count(1, "a new project") { tap(R.id.start_new) }
        choose(a1); waitUntil { a.sessionId != null }; settle()
        assertFalse(a.starting); assertEquals("Morning / balcony", text(R.id.project_name)); assertFalse("one video: no row", a.files.isShown); shot("51_one_video")
        assertEquals("Compress", text(R.id.save_title)); assertEquals(Studio.color(1), a.studio.colour(1, 0))
        at(30)

        // Two more; the first of them is on the strip.
        count(1, "more videos") { tap(R.id.add) }; choose(b1, c1, a1)
        waitUntil { a.videos.size == 3 }; settle()
        assertEquals(listOf(0, 1, 2), a.files.tabs.map { it.id }); assertEquals(1, a.files.current); assertFalse(shown(R.id.add)); shot("52_three_videos")
        assertEquals("Save", text(R.id.save_title)); assertTrue(text(R.id.save_sub), text(R.id.save_sub).startsWith("3 videos · 12."))
        assertAllTilesExact()

        // Each stays where it was left.
        at(45); count(1, "to another video") { tab(0) }; assertEquals(30, a.frameUnderPlayhead()); waitUntil { a.currentFrame() == 30 }
        assertEquals(Uri.fromFile(a1), a.player.currentMediaItem!!.localConfiguration!!.uri); settle(); assertAllTilesExact()
        tab(1); assertEquals(45, a.frameUnderPlayhead()); waitUntil { a.currentFrame() == 45 }

        // Clips of each, in the colour of theirs.
        val b = cut(40, 49); tab(0); val a2 = cut(10, 29); tab(2); val c = cut(0, 9); settle(); shot("53_clips")
        assertEquals(listOf(1, 0, 2), a.studio.blocks.map { it.file }); assertEquals("B1 A2 C3", a.studio.blocks.joinToString(" ") { a.studio.label(it) })
        tapClip(a2); assertEquals("the strip goes to its video", 0, a.files.current); assertEquals("Save A2", text(R.id.save_title)); settle(); shot("54_picked")
        tapClip(b); assertEquals(1, a.files.current); a.pick(null)

        // The result on screen: the strip and the row go along, over the cuts.
        a.focus(true); val seen = mutableListOf<Pair<Int, Int>>()
        for (id in listOf(b, a2, c)) { a.result.run { show(a.studio.start(a.studio.block(id)) + 150_000); onScrub(position) }; idle(); seen += a.files.current to a.frameUnderPlayhead()!! }
        assertEquals("$seen", listOf(1, 0, 2), seen.map { it.first }); assertTrue("$seen", seen[0].second in 40..49 && seen[1].second in 10..29 && seen[2].second in 0..9); settle(); shot("55_result")

        // Saved as one: every frame, in order, called after the project.
        save("Original"); val out = saved()
        assertTrue(out.path, Regex(".*/Morning - balcony_studio_\\d{8}-\\d{6}\\.mp4").matches(out.path))
        ExportTest.assertNoGaps(out.path, 40)
        assertEquals("1080x1920 of the first video", "1080,1920", String(ExportTest.engine.run("ffprobe", listOf("-v", "error", "-select_streams", "v", "-show_entries", "stream=width,height:stream_side_data=rotation", "-of", "csv=p=0", out.path))).trim().split(',').take(2).joinToString(",").let { if (it == "1920,1080") "1080,1920" else it })
        // One of them alone is called after its own video.
        tapClip(b); save("Original"); val one = saved(); assertTrue(one.path, one.name.startsWith(b1.nameWithoutExtension)); ExportTest.assertNoGaps(one.path, 10)
        // A photo too.
        a.pick(null); tab(1); at(20); tap(a.shutter); waitUntil { !a.snapshotting }
        assertTrue(FakeMediaStore.files.getValue(a.lastSnapshot!!).name.startsWith("${b1.nameWithoutExtension}_snapshot_"))
    }

    @Test fun nothingCutJoinsThemAll() = three {
        assertEquals(0, a.files.current); assertTrue("a date by itself", Regex(".*20\\d\\d.*").matches(text(R.id.project_name)))
        assertEquals(listOf(0, -1, -2), a.studio.rows.map { it.id }); shot("56_nothing_cut")
        val all = a.videos.sumOf { it.probe!!.pts.size }
        save("Original"); val out = saved(); ExportTest.assertNoGaps(out.path, all)
        // One picked: that alone, as it would be by itself.
        val (x, y) = spot(-1); tap(a.result, x, y); assertEquals("Save B", text(R.id.save_title)); assertEquals(1, a.files.current); assertFalse(shown(R.id.bin)); settle(); shot("57_whole_picked")
        save("Everyday"); val one = saved(); assertTrue(one.path, one.path.contains("/compressed/${b1.nameWithoutExtension}_compressed_"))
        assertEquals(a.videos[1].probe!!.pts.size, ExportTest.engine.ffprobe(Export.countArgs(one.path)).trim().trimEnd(',').toInt())
    }

    @Test fun detailsRemoveAndUseAll() = three {
        count(1, "details") { tab(0) }; waitUntil { a.details.rows.last().second.contains("kHz") }; settle(); shotSheet("58_details")
        val d = a.details.rows.toMap(); println(d)
        assertEquals(a1.path, d["Full path"]); assertTrue(d["Size"]!!.contains("%,d bytes".format(a1.length()))); assertEquals("4.734 s", d["Length"])
        assertTrue(d["Picture"], d["Picture"]!!.startsWith("HEVC, 1920 × 1080, portrait, 30 fps, ")); assertEquals("AAC, 48 kHz, stereo", d["Sound"]); assertTrue(d["Filmed"]!!.contains("2026"))
        a.sheet!!.findViewById<View>(R.id.sheet_loud)!!.performClick(); idle()
        val all = a.studio.clips.single(); assertEquals(0..141, all.frames)
        tab(1); cut(5, 14); tab(0); a.closeSheet(); tab(0)
        if (a.sheet == null) tab(0)
        // Taken out with its clips, and brought back.
        a.sheet!!.findViewById<View>(R.id.sheet_quiet)!!.performClick(); idle()
        assertEquals(listOf(1, 2), a.videos.map { it.id }); assertEquals(listOf(1), a.studio.clips.map { it.file }); assertEquals("B2", a.studio.label(a.studio.blocks.single())); assertEquals(1, a.files.current); settle(); shot("59_removed")
        flush(); assertEquals(listOf(1, 2), a.sessions.load(a.sessionId!!)!!.all.map { it.id })
        tap(R.id.undo); assertEquals(listOf(0, 1, 2), a.videos.map { it.id }); assertEquals(2, a.studio.clips.size)
        // Down to one, whichever: no row, and the letter is no longer needed.
        a.showDetails(a.videos[0]); a.sheet!!.findViewById<View>(R.id.sheet_quiet)!!.performClick(); a.showDetails(a.videos[1]); a.sheet!!.findViewById<View>(R.id.sheet_quiet)!!.performClick(); idle()
        assertFalse(a.files.isShown); assertTrue(shown(R.id.add)); settle(); shot("60_one_left")
        save("Original"); val out = saved(); ExportTest.assertNoGaps(out.path, 10); assertTrue(out.name, out.name.startsWith(b1.nameWithoutExtension))
        // One that is added now is a new one, not the first come back.
        a.addVideos(listOf(Uri.fromFile(c1))); waitUntil { a.videos.size == 2 }; assertEquals(listOf(1, 3), a.videos.map { it.id })
    }

    @Test fun itGoesOnAsItWasLeft() {
        Phone.setUp(); var id = ""; var rows = emptyList<Studio.Block>()
        ActivityScenario.launch<MainActivity>(Intent(Intent.ACTION_SEND_MULTIPLE).setClass(context, MainActivity::class.java).setType("video/mp4").putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(Uri.fromFile(a1), Uri.fromFile(b1)))).use { app ->
            app.onActivity { a -> Phone.on(a) {
                waitUntil { a.videos.size == 2 && a.sessionId != null }; settle(); assertFalse(a.starting)
                tab(1); cut(20, 39); tab(0); cut(60, 69); at(90); tab(1); at(33); id = a.sessionId!!; rows = a.studio.rows
                // The crop is this video's alone, and catches on the shape of the first.
                v<CropView>(R.id.crop_frame).run { onBegin(); onChange(Crop(0.1, 0.0, 0.5, 1.0), false); onEnd() }; assertEquals(setOf(1), a.studio.crops.keys)
                projects(); settle(); shotSheet("61_projects")
                val open = a.rows.rows[0]; assertTrue(open.open); assertEquals(listOf("A ${a1.nameWithoutExtension}", "B ${b1.nameWithoutExtension}"), open.files.map { it.title }); assertEquals("2 videos · 2 clips · cropped", open.said)
                a.rename("Hotel"); assertEquals("Hotel", text(R.id.project_name)); a.closeSheet(); flush()
            } }
            app.recreate()
            app.onActivity { a -> Phone.on(a) {
                waitUntil { a.sessionId == id && a.files.isShown }; assertEquals("Hotel", text(R.id.project_name)); assertEquals(rows, a.studio.rows); assertEquals(1, a.files.current); waitUntil { a.currentFrame() == 33 }
                tab(0); assertEquals(90, a.frameUnderPlayhead()); assertEquals(setOf(1), a.studio.crops.keys); flush()
            } }
            app.moveToState(Lifecycle.State.CREATED)
        }
        started {
            flush(); settle(); shot("62_start"); val row = a.rows.rows.single(); assertFalse(row.open); assertEquals("Hotel", row.title); assertEquals(2, row.videos.size)
            count(1, "go on with a project") { tap(v<androidx.recyclerview.widget.RecyclerView>(R.id.start_list).getChildAt(0)) }
            waitUntil { a.sessionId == id }; assertFalse(a.starting); assertEquals(rows, a.studio.rows); assertEquals(0, a.files.current)
            save("Original"); ExportTest.assertNoGaps(saved().path, 30)
        }
        // One of its videos is gone: it asks for that one, and takes no other in its place.
        val s = Sessions(File(context.filesDir, "sessions")).load(id)!!
        val gone = s.copy(films = s.films.map { if (it.id == 1) it.copy(video = "file:///nowhere/b.mp4") else it })
        started {
            a.restoreSession(gone); idle(); choose(c1); waitUntil { a.starting && a.videos.isEmpty() }; assertEquals(rows, a.sessions.load(id)!!.studio?.rows ?: rows)
            while (shadowOf(a).nextStartedActivityForResult != null) Unit
            a.restoreSession(gone); idle(); choose(b1); waitUntil { a.sessionId == id }; assertEquals(rows, a.studio.rows)
        }
    }

    @Test fun whatDoesNotFitIsRefusedWithTheReason() = Phone.open {
        val hdr = File(context.cacheDir, "hdr.mp4"); val junk = File(context.cacheDir, "notes.mp4").apply { writeText("no video") }
        ExportTest.engine.run("ffmpeg", listOf("-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=30:d=0.5,format=yuv420p10le,setparams=color_primaries=bt2020:color_trc=arib-std-b67:colorspace=bt2020nc", "-c:v", "libx265", "-x265-params", "log-level=none", hdr.path))
        for ((f, why) in listOf(hdr to "is HDR", junk to "Could not read")) {
            a.addVideos(listOf(Uri.fromFile(f))); waitUntil { shown(R.id.note) && text(R.id.note_text).contains(why) }
            assertTrue(text(R.id.note_text).contains(f.name)); assertEquals(1, a.videos.size); assertFalse(a.files.isShown)
        }
        a.addVideos(listOf(a.uri!!)); idle(); assertEquals("the same one again", 1, a.videos.size)
    }
}
