package dev.crops

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** The song under the clips and how loud each row is, on the real activity and by finger; and what is saved with them. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class MusicUiTest {
    @Before fun setUp() { assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available); ExportTest.setUp() }

    companion object {
        /** An MP3 with a title: 12 s of a tone that swells and fades every two seconds. */
        val song by lazy { File(ExportTest.work, "My Song.mp3").also {
            ExportTest.engine.run("ffmpeg", listOf("-y", "-v", "error", "-f", "lavfi", "-i", "sine=f=330:r=44100:d=12,volume='0.15+0.85*abs(sin(PI*t/2))':eval=frame", "-c:a", "libmp3lame", "-b:a", "192k", "-metadata", "title=Tide", it.path))
        } }
    }

    private fun Phone.openLayers() { if (!a.result.layers) tap(R.id.layers) }
    private fun Phone.laneY() = a.result.laneOnScreen().let { (t, b) -> (t + b) / 2 }
    /** Android's file picker answers with [f]: a finger came down on it. */
    private fun Phone.choose(f: File) {
        val asked = shadowOf(a).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.intent.action); assertTrue("audio/*" in asked.intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!)
        touches++
        shadowOf(a).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(Uri.fromFile(f)))
    }
    private fun Phone.add(f: File = song) {
        while (shadowOf(a).nextStartedActivityForResult != null) { } // what the app asked for at its start
        openLayers(); tap(a.result, a.result.width / 2f, laneY()); choose(f)
        waitUntil { a.studio.music != null && a.mixed && a.result.song != null }
    }
    private fun rms(file: File, from: Double = 0.0, seconds: Double = 60.0): Double {
        val b = ExportTest.engine.run("ffmpeg", listOf("-v", "error", "-ss", "$from", "-t", "$seconds", "-i", file.path, "-ac", "1", "-f", "s16le", "-"))
        val s = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return Math.sqrt((0 until s.limit()).sumOf { s.get(it).toDouble().let { v -> v * v } } / maxOf(1, s.limit()))
    }

    @Test fun aSongInThreeTouches() = Phone.open {
        cut(30, 59); cut(90, 119); a.pick(null); settle()
        assertEquals("folded without a song: as it always was", 46 * d, a.result.height.toFloat(), 1f)
        touches = 0; add(); println("add a song: $touches touches"); assertTrue("took $touches", touches <= 3)
        val m = a.studio.music!!
        assertEquals("Tide", m.name); assertEquals(12.0, m.length / 1e6, 0.1); assertEquals(3, m.id)
        assertTrue("Crops keeps its own copy", File(m.file).run { parentFile!!.name == "music" && length() == song.length() })
        assertTrue("the preview plays it", a.onResult); assertEquals("the song makes nothing longer", a.studio.blocks.maxOf(a.studio::end), a.studio.length)
        settle(); shot("20_song"); tap(R.id.layers); settle(); shot("21_song_folded"); assertEquals(60 * d, a.result.height.toFloat(), 1f)
        // Taken off again, and back.
        openLayers(); tap(a.result, a.result.xOf(300_000), laneY()); assertEquals(m.id, a.picked); assertTrue(shown(R.id.bin)); settle(); shot("22_song_picked")
        tap(R.id.bin); assertNull(a.studio.music); assertNull(a.result.song); assertEquals(2, a.studio.blocks.size)
        tap(R.id.undo); assertEquals(m, a.studio.music); assertNotNull("its curve needs no new reading", a.result.song)
    }

    @Test fun aSongUnderTheWholeVideoKeepsThePicture() = Phone.open {
        assertEquals("Compress", text(R.id.save_title)); assertTrue(shown(R.id.layers)); openLayers(); settle(); shot("23_empty_row")
        add(); settle(); shot("24_song_whole")
        assertTrue(a.studio.blocks.isEmpty()); assertEquals("Save", text(R.id.save_title)); assertEquals(a.result.whole, a.studio.length)
        save("Original"); val out = saved()
        fun packets(f: String) = String(ExportTest.engine.run("ffmpeg", listOf("-v", "error", "-i", f, "-map", "0:v:0", "-c", "copy", "-f", "streamhash", "-")))
        assertEquals("the camera's own picture, bit for bit", packets(DesktopEngine.video), packets(out.path))
        assertTrue(ExportTest.probe(out.path, "stream_side_data=rotation", "v:0").contains("-90"))
        assertTrue("with the song: ${rms(out)} against ${rms(File(DesktopEngine.video))}", rms(out) > rms(File(DesktopEngine.video)) * 1.5)
        // The project remembers it, and is still there when it is opened again.
        flush(); val s = a.sessions.load(a.sessionId!!)!!
        assertEquals(a.studio.music, s.studio!!.music); assertEquals(a.studio.music, s.jobs.last().music); assertEquals(a.studio.rows, s.result(a.probe!!.pts).rows)
        tap(R.id.undo); assertNull(a.studio.music); assertEquals("Compress", text(R.id.save_title)); assertTrue(!a.onResult)
    }

    @Test fun movedAndTrimmedLikeAClip() = Phone.open {
        cut(30, 59); cut(90, 119); add(); a.pick(null); a.result.show(1_000_000); settle()
        val t = a.result; val s = a.studio; val y = laneY()
        // Held and dragged left: its intro is skipped, the picture stays.
        val x = t.xOf(1_200_000); val dx = -(0.7e6 * t.scale).toFloat()
        finger(t, x, y, x + dx, y, hold = 300)
        assertEquals(-700_000.0, s.music!!.offset.toDouble(), 3 / t.scale); assertEquals(0L, s.songFrom(s.music!!)); assertEquals(1_000_000L, t.position)
        assertEquals("one step back", true, s.canUndo); settle(); shot("25_song_moved")
        // Picked by that, its own grips: the end comes in, and caught at the end it goes on with more clips.
        assertEquals(s.music!!.id, a.picked)
        val end = t.xOf(s.songTo(s.music!!)); finger(t, end, y, end - (0.5e6 * t.scale).toFloat(), y)
        assertTrue("${s.songTo(s.music!!)} of ${s.length}", abs(s.songTo(s.music!!) - (s.length - 500_000)) < 40_000)
        waitUntil { a.mixed }
        finger(t, t.xOf(s.songTo(s.music!!)), y, t.xOf(s.length) + 30, y); assertEquals(s.length, s.songTo(s.music!!)); assertEquals(s.music!!.length, s.music!!.to)
        // Scrubbing on its row is scrubbing.
        a.pick(null); val at = t.position; drag(t, 200f); assertTrue(t.position < at)
    }

    @Test fun howLoudUnfoldsFromTheSpeaker() = Phone.open {
        cut(30, 59); cut(90, 119); add(); a.pick(null); settle()
        val t = a.result; val s = a.studio; val id = s.music!!.id; val speaker = t.gutter * 0.75f
        val perPercent = (t.levelBar.second - t.levelBar.first) / Studio.LOUDEST
        // In one touch: hold, slide, let go; it folds by itself.
        touches = 0; finger(t, speaker, laneY(), speaker - 0.6f * (speaker - 8 * d), laneY(), hold = 300) { assertEquals(id, t.level); shot("26_level") }
        println("turn the song down: $touches touches"); assertEquals(1, touches); assertNull(t.level)
        assertTrue("${s.music!!.volume}", s.music!!.volume in 35..60); assertTrue(s.music!!.heard)
        finger(t, speaker, laneY(), 6 * d, laneY(), hold = 300); assertEquals("silent without leaving the screen", 0, s.music!!.volume); tap(R.id.undo)
        // Held and let go it stays open: tap on the bar, or anywhere else to fold it.
        finger(t, speaker, rowY(1), hold = 300); assertEquals(1, t.level); assertTrue("nothing muted", s.block(1).heard); settle(); shot("27_level_open")
        tap(t, t.levelBar.first + 150 * perPercent, rowY(1)); assertEquals(150.0, s.block(1).volume.toDouble(), 2.0); assertEquals("still open", 1, t.level)
        tap(t, t.levelBar.first + 102 * perPercent, rowY(1)); assertEquals("as recorded catches", 100, s.block(1).volume)
        a.onBackPressedDispatcher.onBackPressed(); assertNull("back folds it", t.level); assertTrue(!a.isFinishing)
        tap(R.id.undo); assertEquals(150.0, s.block(1).volume.toDouble(), 2.0); tap(R.id.undo); assertEquals(100, s.block(1).volume)
        // A tap is still mute.
        tap(t, speaker, laneY()); assertTrue(!s.music!!.heard); tap(t, speaker, laneY()); assertTrue(s.music!!.heard)
        // What is saved is as loud as that.
        val with = s.soundCount(true); assertEquals(3, with); waitUntil { a.mixed }; save("Original"); assertTrue(saved().length() > 0)
    }

    @Test fun whatIsNoSoundIsSaidAndLeavesNothing() = Phone.open {
        val text = File(ExportTest.work, "notes.mp3").apply { writeText("no music here") }
        while (shadowOf(a).nextStartedActivityForResult != null) { }
        openLayers(); tap(a.result, a.result.width / 2f, laneY()); choose(text)
        waitUntil { shown(R.id.note) }; assertEquals("There is no sound in notes.mp3", text(R.id.note_text)); assertNull(a.studio.music); assertNull(a.result.adding)
        assertEquals(0, File(a.filesDir, "music").list()!!.size)
    }

    /** What was made, picked: Open asks which app, and that one gets the file's address and may read it. */
    @Test fun openInAnotherApp() = Phone.open {
        cut(30, 40); save("Original"); val out = saved()
        tap(R.id.made); a.tiles.pick(a.tiles.rows.first().file.uri); idle(); shotSheet("28_made_open")
        val open = a.sheet!!.findViewById<TextView>(R.id.sheet_mid)!!; assertTrue(open.isShown); assertEquals("Open", open.text)
        for (id in listOf(R.id.sheet_quiet, R.id.sheet_mid, R.id.sheet_loud)) a.sheet!!.findViewById<TextView>(id)!!.let { assertEquals("${it.text} fits", 0, it.layout.getEllipsisCount(0)); assertTrue(it.paint.measureText(it.text.toString()) < it.width - 8 * d) }
        open.performClick()
        val chooser = shadowOf(a).nextStartedActivity; assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val view = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_VIEW, view.action); assertEquals("video/mp4", view.type); assertEquals(out, FakeMediaStore.files.getValue(view.data!!))
        assertTrue(view.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        a.closeSheet(); tap(R.id.project); flush(); assertTrue("not among the projects", !a.sheet!!.findViewById<View>(R.id.sheet_mid)!!.isShown)
    }

    /** The YouTube copy of an export would be the same thing again, only worse: Save says so instead. */
    @Test fun noYouTubeCopyOfAnExport() {
        Phone.setUp()
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(Phone.context).edit().putStringSet(Compress.KEY, setOf("yt1080", "h264q")).commit()
        Phone.open {
            fun youTube() = a.ways.ways.first { it.name == "YouTube" }
            tap(R.id.save); assertNull("from the camera's file it helps", youTube().refused); a.ways.close()
            cut(30, 40); tap(R.id.save); assertEquals("Original is YouTube-ready", youTube().refused); settle(); shot("29_no_youtube_copy")
            assertEquals("a quick flick still ends on one that works", null, a.ways.ways.last().refused); a.ways.close()
        }
    }
}
