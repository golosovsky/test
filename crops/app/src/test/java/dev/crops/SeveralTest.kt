package dev.crops

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A project of several videos: its model, its file, and what FFmpeg makes of it, against the camera's own pictures and sound. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SeveralTest {
    private val engine get() = ExportTest.engine
    private val work = File(System.getProperty("java.io.tmpdir"), "crops-several-test").apply { mkdirs() }
    private val dir get() = File(DesktopEngine.video).parentFile!!
    private val portrait get() = File(DesktopEngine.video)
    private val landscape get() = File(dir, "20261221_102538.mp4")
    private val other get() = File(dir, "20261221_102546.mp4")
    private fun probe(f: File) = Export.probe { f.path }!!
    private fun film(f: File, crop: Crop? = null) = Studio.Film(probe(f).cropped(crop)) { engine.once(f.path) }

    @Before fun setUp() { assumeTrue(DesktopEngine.available); ExportTest.setUp(); Engine.instance = ExportTest.engine }

    private val a = LongArray(100) { it * 33_333L }; private val b = LongArray(60) { it * 40_000L }

    // ---- the model ----

    @Test fun nothingCutIsAllOfThemInOrder() {
        val s = Studio(a); assertTrue("one video, nothing done: nothing to save", s.rows.isEmpty())
        s.addReel(Studio.Reel(1, b))
        assertEquals(listOf(0 to 0..99, 1 to 0..59), s.rows.map { it.file to it.video }); assertEquals(100 * 33_333L + 60 * 40_000L, s.length)
        assertEquals(0, s.fileAt(0)); assertEquals(1, s.fileAt(s.length - 1)); assertEquals(59, s.frameAt(s.length - 1)!!.first); assertEquals(listOf("A0", "B-1").size, s.shots().size)
        val id = s.add(10, 20, 1); assertEquals("a clip takes their place", listOf(1), s.rows.map { it.file }); assertEquals(b[10], s.block(id).audioFrom)
        s.trim(id, false, 1000); assertEquals("its own video ends it", 59, s.block(id).video.last)
        assertTrue(s.undo()); assertEquals(2, s.rows.size)
    }

    @Test fun aVideoGoesWithItsClipsAndComesBack() {
        val s = Studio(a); s.addReel(Studio.Reel(1, b)); s.crop(1, Crop(0.0, 0.0, 1.0, 0.5)); s.add(1, 5, 0); s.add(6, 9, 1); s.add(20, 30, 0)
        s.removeReel(1); assertEquals(listOf(1, 3), s.blocks.map { it.id }); assertEquals("no hole", s.end(s.block(1)), s.start(s.block(3))); assertFalse(s.several)
        s.undo(); assertEquals(listOf(1, 2, 3), s.blocks.map { it.id }); assertTrue(s.several)
        s.addReel(Studio.Reel(2, b)); s.undo(); assertEquals("undoing older steps leaves a new video there", listOf(0, 1, 2), s.reels.map { it.id })
        while (s.undo()) Unit; assertEquals(3, s.wholes.size); assertEquals("nor two of them at one place", s.wholes[0].audioTo + s.wholes[1].audioTo, s.wholes[2].offset)
    }

    @Test fun theProjectFileKeepsThem() {
        val c = Crop(0.1, 0.2, 0.3, 0.4)
        val films = listOf(SavedSession.Film(0, "u", "one.mp4", "/a/one.mp4", 100, a.last(), null, 7), SavedSession.Film(2, "v", "two.mp4", null, 60, b.last(), c, 59))
        val clips = listOf(Clip(1, 80, 99), Clip(2, 0, 59, 2))
        val s = SavedSession("20261221-103100-1234", 9, "u", "one.mp4", "/a/one.mp4", 100, a.last(), clips, nextId = 3, title = "Beach", films = films, open = 2, studio = SavedSession.Edit(Studio(listOf(Studio.Reel(0, a), Studio.Reel(2, b)), clips).blocks, false, 5),
            jobs = listOf(SavedSession.Job("j", 1, null, clips, stages = listOf(SavedSession.Stage(SavedSession.EXPORT)), films = films, title = "Beach")))
        assertEquals(s, SavedSession.decode(s.encode())); assertTrue("0.24.0 must not cut it from the wrong video", s.encode().contains("\"crops_session\":2"))
        val back = s.result(listOf(Studio.Reel(0, a), Studio.Reel(2, b))); assertEquals(mapOf(2 to c), back.crops); assertEquals(listOf(0, 2), back.blocks.map { it.file })
        assertNull("frame 80 is not in the second", SavedSession.decode(s.copy(clips = listOf(Clip(1, 80, 99, 2))).encode()))
        // One video: 0.24.0 can go on with it, and a project from before knows when it was made.
        assertTrue(s.copy(films = emptyList(), clips = clips.take(1), studio = null, jobs = emptyList()).encode().contains("\"crops_session\":1"))
        val old = SavedSession.read(File(dir, "session-0.15.0.json").readText()); assertNull(old.title); assertEquals("2026-12-22 10:04", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").format(old.createdMs))
        assertEquals(1, old.all.size); assertEquals(old.video, old.all[0].video)
    }

    // ---- FFmpeg ----

    private fun export(s: Studio, films: Map<Int, Studio.Film>, name: String, preset: Compress.Preset? = null, batch: Int = Studio.BATCH): File {
        val scratch = File(work, name).apply { deleteRecursively(); mkdirs() }
        val t = System.nanoTime(); val j = s.exportJob(films, false, scratch.path, preset = preset, batch = batch)
        j.texts.forEach { (f, x) -> File(f).writeText(x) }; j.commands.forEach { engine.make(it) }
        println("several, $name: %.1f s of video in %d ms".format(s.length / 1e6, (System.nanoTime() - t) / 1_000_000)); return File(j.result)
    }
    /** Luma SSIM of frames [at] of [out] against [frames] of [src], through [how] (what a player would show, scaled by hand). */
    private fun ssim(out: File, at: IntRange, how: String, src: File, frames: IntRange, by: String): Double {
        val said = String(engine.run("ffmpeg", listOf("-v", "error", "-i", out.path, "-i", src.path, "-lavfi",
            "[0:v]select=between(n\\,${at.first}\\,${at.last}),settb=1/30,setpts=N,$how,format=gray[a];[1:v]select=between(n\\,${frames.first}\\,${frames.last}),settb=1/30,setpts=N,$by,format=gray[b];[a][b]ssim=stats_file=-:shortest=1", "-f", "null", "-")))
        val all = said.trim().lines().map { Regex("Y:([0-9.]+)").find(it)!!.groupValues[1].toDouble() }; assertEquals("frames compared", frames.count(), all.size); return all.average()
    }
    private fun black(f: File, frame: Int, box: String): Int = engine.run("ffmpeg", listOf("-v", "error", "-i", f.path, "-vf", "select=eq(n\\,$frame),crop=$box,format=rgb24", "-frames:v", "1", "-f", "rawvideo", "-")).maxOf { it.toInt() and 255 }

    @Test fun otherShapesLieInBlackFrameByFrame() {
        val films = mapOf(0 to film(portrait), 1 to film(landscape), 2 to film(other))
        val s = Studio(films.map { (id, f) -> Studio.Reel(id, f.probe.pts) }, listOf(Clip(1, 30, 44, 0), Clip(2, 10, 24, 1), Clip(3, 40, 54, 2), Clip(4, 70, 84, 0), Clip(5, 0, 14, 1)))
        val f = export(s, films, "shapes"); val p = probe(f)
        assertEquals("every frame there is", 75, p.pts.size); assertEquals("the first one's shape", 1080 to 1920, p.upright)
        val want = s.shots().flatMap { x -> x.frames!!.map { maxOf(x.from, x.offset + films.getValue(x.file).probe.pts[it]) } }
        assertTrue("on time", want.indices.all { kotlin.math.abs(want[it] - p.pts[it]) <= 25 })
        ssim(f, 0..14, "null", portrait, 30..44, "null").let { println("first: SSIM %.4f".format(it)); assertTrue("$it", it > 0.96) }
        // 1080 wide: 608 high in the middle (607.5, made even).
        ssim(f, 15..29, "crop=1080:608:0:656", landscape, 10..24, "scale=1080:608").let { println("landscape: SSIM %.4f".format(it)); assertTrue("$it", it > 0.95) }
        ssim(f, 30..44, "null", other, 40..54, "null").let { println("third: SSIM %.4f".format(it)); assertTrue("$it", it > 0.96) }
        ssim(f, 60..74, "crop=1080:608:0:656", landscape, 0..14, "scale=1080:608").let { assertTrue("in the next batch: $it", it > 0.95) }
        assertTrue("black above and below", black(f, 20, "1080:640:0:0") < 6 && black(f, 20, "1080:640:0:1280") < 6)
        // The other way round: upright in the middle of a wide picture.
        val turned = Studio(listOf(Studio.Reel(1, films.getValue(1).probe.pts), Studio.Reel(0, films.getValue(0).probe.pts)), listOf(Clip(1, 0, 4, 1), Clip(2, 30, 44, 0)))
        val g = export(turned, films, "wide"); assertEquals(1920 to 1080, probe(g).upright)
        ssim(g, 5..19, "crop=608:1080:656:0", portrait, 30..44, "scale=608:1080").let { println("upright in a wide one: SSIM %.4f".format(it)); assertTrue("$it", it > 0.95) }
    }

    @Test fun aCropFillsTheShape() {
        val c = Crop(0.3, 0.0, 0.31640625, 1.0) // 9:16 out of a wide picture
        val films = mapOf(0 to film(portrait), 1 to film(landscape, c)); val s = Studio(films.map { (id, f) -> Studio.Reel(id, f.probe.pts) }, listOf(Clip(1, 0, 4, 0), Clip(2, 10, 24, 1)))
        val f = export(s, films, "filled"); assertEquals(1080 to 1920, probe(f).upright); assertTrue("no black left", black(f, 10, "1080:16:0:0") > 20)
        val (x, y, w, h) = c.pixels(1920, 1080); ssim(f, 5..19, "null", landscape, 10..24, "crop=$w:$h:$x:$y,scale=1080:1920").let { println("cropped to fill: SSIM %.4f".format(it)); assertTrue("$it", it > 0.95) }
    }

    @Test fun oneShapeGoesThroughTheOldFilters() {
        val films = mapOf(0 to film(portrait), 1 to film(other)); val reels = films.map { (id, f) -> Studio.Reel(id, f.probe.pts) }
        val s = Studio(reels, listOf(Clip(1, 0, 9), Clip(2, 5, 14, 1))); val j = s.exportJob(films, true, "/s")
        assertTrue(j.commands[0].joinToString(" "), j.commands[0].joinToString(" ").contains("interleave=n=2,${Export.FIT_1080}[v]")); assertFalse(j.commands[0].joinToString(" ").contains("pad="))
        assertEquals("one video still keeps the camera's own picture", 1, Studio(films.getValue(0).probe.pts).exportJob({ "x" }, films.getValue(0).probe, true, "/s").commands.size)
    }

    /** Nothing cut: Save joins them, and small if asked, in one encode. */
    @Test fun wholeVideosJoinWithTheirSound() {
        val films = mapOf(0 to film(portrait), 1 to film(landscape)); val s = Studio(films.map { (id, f) -> Studio.Reel(id, f.probe.pts) })
        val f = export(s, films, "whole", Compress.preset("h264q")); val p = probe(f)
        assertEquals(films.values.sumOf { it.probe.pts.size }, p.pts.size)
        fun pcm(args: List<String>) = engine.run("ffmpeg", args.map { if (it == Export.PIPE) "-" else it }).let { x -> ShortArray(x.size / 2).also { ByteBuffer.wrap(x).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) } }
        val mix = pcm(s.mixArgs({ true }) { engine.once(listOf(portrait, landscape)[it].path) }); val at = (Studio.sample(s.start(s.wholes[1])) * 2).toInt()
        val own = pcm(listOf("-v", "error", "-i", landscape.path, "-af", "aresample=48000:async=1:first_pts=0", "-ac", "2", "-f", "s16le", "-"))
        assertEquals("the preview's sound is as long as its picture", Studio.sample(s.length) * 2, mix.size.toLong())
        assertTrue("the second one's own sound at its place", (4800 until minOf(own.size, mix.size - at) - 4800 step 97).all { kotlin.math.abs(own[it] - mix[at + it]) <= 1 })
        val got = pcm(listOf("-v", "error", "-i", f.path, "-f", "s16le", "-ar", "48000", "-ac", "2", "-")); val r = 4800 until minOf(got.size, mix.size) - 4800
        val off = r.sumOf { i -> (got[i] - mix[i]).toDouble().let { it * it } } / r.sumOf { i -> mix[i].toDouble().let { it * it } }; assertTrue("file against preview: $off", off < 0.05)
    }

    @Test fun aPhotoOfTheResultGoesBackToItsVideo() {
        fun source(f: File, id: Int, c: Crop? = null) = Work.Source(Uri.fromFile(f), f.path, f.nameWithoutExtension, probe(f).cropped(c), id)
        val c = Crop(0.1, 0.1, 0.5, 0.5); val x = source(portrait, 0); val y = source(landscape, 1, c)
        val o = Origin.of(Origin.EXPORT, listOf(x, y, x), listOf(5..9, 20..29, 50..59)); assertEquals(o, Origin.decode(o.encode()))
        val made = Export.Probe(LongArray(25) { it * 33_333L }, 1080, "h264_mediacodec", true, origin = o)
        fun at(f: Int) = Snapshot.resolve(Uri.EMPTY, made, f, Uri::parse, { u -> probe(File(u.path!!)) })
        at(2).let { assertEquals(Uri.fromFile(portrait), it.uri); assertEquals(7, it.frame); assertNull(it.crop) }
        at(7).let { assertEquals(Uri.fromFile(landscape), it.uri); assertEquals(22, it.frame); assertEquals(c, it.crop) }
        at(24).let { assertEquals(Uri.fromFile(portrait), it.uri); assertEquals(59, it.frame) }
        assertEquals("each frame keeps its own time", Taken.ofFrame(y.probe, 22), Taken.ofFrame(made, 7)!! + (y.probe.pts[22] - y.probe.pts[20]) - (made.pts[7] - made.pts[5]))
    }
}
