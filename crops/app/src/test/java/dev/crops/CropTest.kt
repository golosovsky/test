package dev.crops

import android.net.Uri
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The crop: its arithmetic, what FFmpeg makes of it (compared with the picture itself), photos, projects, and the frame under a finger. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class CropTest {
    private val W = 1080; private val H = 1920
    private fun px(c: Crop?) = (c ?: Crop.ALL).pixels(W, H).toList()

    // ---- arithmetic ----

    @Test fun theRectangleIsTurnedNotThePicture() {
        val c = Crop(100 / 1080.0, 200 / 1920.0, 400 / 1080.0, 600 / 1920.0) // upright: 400x600 at 100,200
        assertEquals("crop=600:400:200:580", c.filter(1920, 1080, -90)); assertEquals("crop=600:400:200:580", c.filter(1920, 1080, 270))
        assertEquals("crop=600:400:1120:100", c.filter(1920, 1080, 90))
        assertEquals("crop=400:600:580:1120", c.filter(1080, 1920, 180))
        assertEquals("crop=400:600:100:200", c.filter(1080, 1920, 0))
    }

    @Test fun draggingSizesMovesAndStopsAtTheEdges() {
        fun drag(c: Crop?, l: Boolean, r: Boolean, t: Boolean, b: Boolean, dx: Int, dy: Int) = Crop.dragged(c ?: Crop.ALL, l, r, t, b, dx / 1080.0, dy / 1920.0, W, H)
        val free = drag(null, true, false, true, false, 301, 101)
        assertEquals("even, and the other corner stays", listOf(302, 102, 778, 1818), px(free))
        assertEquals("moved, but not over the edge", listOf(0, 102, 778, 1818), px(drag(free, false, false, false, false, -5000, 0)))
        assertEquals("never smaller than a fifth", listOf(864, 0, 216, 1920), px(drag(null, true, false, false, false, 5000, 0)))
        assertNull("all of it is no crop", drag(free, true, false, true, false, -5000, -5000))
        // 4:5 is 1350 high: near it, it is 4:5 exactly; the side that wasn't touched stays.
        assertEquals(listOf(0, 570, 1080, 1350), px(drag(null, false, false, true, false, 0, 600))); assertEquals("4:5", Crop.shape(1080, 1350))
        assertEquals(listOf(0, 0, 1080, 1080), px(drag(null, false, false, false, true, 0, -820))); assertEquals("16:9", Crop.shape(1080, 608)); assertNull(Crop.shape(1000, 1350))
        // Every drag there is stays inside, even and not too small.
        val rnd = java.util.Random(4); var c: Crop? = null
        repeat(5000) {
            c = drag(c, rnd.nextBoolean(), rnd.nextBoolean(), rnd.nextBoolean(), rnd.nextBoolean(), rnd.nextInt(1200) - 600, rnd.nextInt(1200) - 600)
            val (x, y, w, h) = px(c)
            assertTrue("$x $y $w $h", x >= 0 && y >= 0 && x + w <= W && y + h <= H && listOf(x, y, w, h).all { it % 2 == 0 } && w >= 200 && h >= 200 /* a shape may take a little more */)
        }
    }

    @Test fun aCropOfACropIsThePlaceInTheOriginal() {
        assertEquals(Crop(0.5, 0.25, 0.25, 0.25), Crop(0.5, 0.5, 0.5, 0.5).within(Crop(0.25, 0.0, 0.5, 0.5)))
        val c = Crop(0.1, 0.2, 0.3, 0.4)
        val o = Origin(Origin.EXPORT, "s", null, 142, 9, listOf(0..3), crop = c); assertEquals(o, Origin.decode(o.encode()))
        assertNull(Crop.of(org.json.JSONObject("""{"x":0.5,"y":0,"w":0.9,"h":1}""")))
    }

    @Test fun projectsKeepIt() {
        val c = Crop(0.1, 0.2, 0.3, 0.4); val clips = listOf(Clip(1, 3, 9))
        val s = SavedSession("p", 1, "u", "n", null, 20, 9, clips, nextId = 2, crop = c, jobs = listOf(SavedSession.Job("j", 1, null, clips, stages = listOf(SavedSession.Stage(SavedSession.EXPORT)), crop = c)))
        assertEquals(s, SavedSession.decode(s.encode())); assertEquals(c, s.result(LongArray(20) { it * 33_333L }).crop)
        assertFalse("nothing written without one", s.copy(crop = null, jobs = emptyList()).encode().contains("crop\""))
        val studio = Studio(LongArray(20) { it * 33_333L }); studio.remember(); studio.crop = c; assertTrue(studio.undo()); assertNull(studio.crop)
    }

    // ---- FFmpeg ----

    @Before fun setUp() { assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available); ExportTest.setUp(); Engine.instance = ExportTest.engine }
    private val engine get() = ExportTest.engine
    private val work = File(System.getProperty("java.io.tmpdir"), "crops-crop-test").apply { mkdirs() }
    private val crop = Crop(120 / 1080.0, 500 / 1920.0, 800 / 1080.0, 1000 / 1920.0)

    /** Luma SSIM of [file] as a player shows it, against source frames [frames] of [source] shown upright and cut by hand. */
    private fun ssim(file: String, source: String, frames: IntRange, c: Crop = crop, w: Int = W, h: Int = H): Double {
        val (x, y, cw, ch) = c.pixels(w, h)
        val said = String(engine.run("ffmpeg", listOf("-v", "error", "-i", file, "-i", source, "-lavfi",
            "[0:v]settb=1/30,setpts=N,format=yuv420p[a];[1:v]select=between(n\\,${frames.first}\\,${frames.last}),settb=1/30,setpts=N,crop=$cw:$ch:$x:$y,format=yuv420p[b];[a][b]ssim=stats_file=-:shortest=1", "-f", "null", "-")))
        val all = said.trim().lines().map { Regex("Y:([0-9.]+)").find(it)!!.groupValues[1].toDouble() }
        assertEquals("frames compared", frames.count(), all.size)
        return all.average()
    }

    @Test fun everyRotationKeepsTheRightPart() {
        for (turn in listOf(-90, 0, 90, 180)) {
            val src = File(work, "turn$turn.mp4")
            engine.run("ffmpeg", listOf("-y", "-v", "error", "-display_rotation:v:0", "$turn", "-i", DesktopEngine.video, "-t", "1.5", "-c", "copy", src.path))
            val whole = Export.probe { src.path }!!; val p = whole.cropped(crop); assertEquals(Math.floorMod(turn, 360), Math.floorMod(p.rotation, 360))
            val (w, h) = p.upright; val scratch = File(work, "s$turn").apply { deleteRecursively(); mkdirs() }
            val job = Studio(p.pts, listOf(Clip(1, 5, 14))).exportJob({ engine.once(src.path) }, p, false, scratch.path)
            job.texts.forEach { (f, t) -> File(f).writeText(t) }; job.commands.forEach { engine.make(it) }
            val q = ssim(job.result, src.path, 5..14, w = w, h = h); println("crop, turned $turn: SSIM %.4f".format(q)); assertTrue("$turn: $q", q > 0.96)
            assertEquals("its shape as seen", crop.pixels(w, h).drop(2), Export.probe { job.result }!!.upright.toList())
        }
    }

    @Test fun aPhotoIsCutToTheSamePixels() {
        val c = Crop(0.101, 0.203, 0.4, 0.3); val (x, y, w, h) = c.pixels(W, H, 1); val png = File(work, "photo.png")
        engine.make(Export.snapshotArgs(engine.once(DesktopEngine.video), ExportTest.probe.cropped(c), 63, png.path))
        fun pixels(vararg of: String) = engine.run("ffmpeg", listOf("-v", "error", *of, "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"))
        assertArrayEquals(pixels("-i", DesktopEngine.video, "-vf", "select=eq(n\\,63),scale=flags=accurate_rnd+full_chroma_int+full_chroma_inp,format=rgb24,crop=$w:$h:$x:$y"), pixels("-i", png.path))
    }

    @Test fun sizesFollowThePixels() {
        val p = ExportTest.probe; val half = p.cropped(Crop(0.0, 0.0, 1.0, 0.5))
        assertEquals(1.0, p.kept, 0.0); assertEquals(0.5, half.kept, 1e-9)
        assertTrue(Export.bytes(half, 10_000_000) < Export.bytes(p, 10_000_000)); assertTrue(Compress.preset("h264q").size(half, 10_000_000) < Compress.preset("h264q").size(p, 10_000_000))
        val uhd = Export.Probe(p.pts, 2160, "hevc_mediacodec", true, 0, "aac", width = 3840, height = 2160)
        assertEquals("a quarter of 4K is still 1080p", 1.0, uhd.cropped(Crop(0.25, 0.25, 0.5, 0.5)).kept, 1e-9)
    }

    // ---- on the screen ----

    /** The frame's corner under a finger, moved by [dx], [dy] pixels of the video. */
    private fun Phone.corner(dx: Int, dy: Int, right: Boolean = false, bottom: Boolean = false) {
        val v = a.cropper; val (l, t, r, b) = v.frame()!!; val s = (r - l) / v.size().first
        val x = if (right) r else l; val y = if (bottom) b else t
        finger(v, x, y, x + dx * s, y + dy * s)
    }

    @Test fun cropWithAFinger() = Phone.open {
        settle(); assertTrue(shown(R.id.crop)); assertFalse(a.cropper.isShown); assertEquals("Compress", text(R.id.save_title)); val clock = text(R.id.time)
        val picture = v<View>(R.id.player)
        fun untouched() = picture.scaleX == 1f && picture.translationX == 0f && picture.translationY == 0f && picture.clipBounds == null
        assertTrue("no crop, no cost", untouched())
        touches = 0
        tap(R.id.crop); pass(400); assertTrue(a.cropper.isShown); assertEquals("1080 × 1920", text(R.id.time)); assertEquals("9:16", text(R.id.time_sub)); shot("30_crop_open")
        val (l, t, r, b) = a.cropper.frame()!!
        assertTrue("clear of the pills", t >= v<View>(R.id.project).bottom && b <= a.cropper.height - 56 * d && l >= 26 * d - 1 && r <= a.cropper.width - 26 * d + 1)

        corner(0, 580); val c = a.studio.crop!!
        assertEquals("4:5, caught", listOf(0, 570, 1080, 1350), px(c)); assertEquals("DETENT", a.haptics.last); assertEquals("1080 × 1350", text(R.id.time)); assertEquals("4:5", text(R.id.time_sub)); shot("31_crop_4_5")
        tap(R.id.crop); pass(400); assertFalse(a.cropper.isShown); assertEquals("a crop took 3 touches", 3, touches); assertEquals("no …", 0, v<android.widget.TextView>(R.id.time).layout.getEllipsisCount(0)); assertEquals(clock, text(R.id.time))
        // The preview shows just that part, as large as fits.
        val box = picture.clipBounds!!; val k = picture.scaleX
        assertEquals(1350 / 1080f, box.height() / box.width().toFloat(), 0.01f)
        val left = picture.translationX + box.left * k; val top = picture.translationY + box.top * k; val pre = v<View>(R.id.preview)
        assertTrue("fills it: ${box.width() * k} x ${box.height() * k} in ${pre.width} x ${pre.height}", kotlin.math.abs(box.width() * k - pre.width) < 4 * k || kotlin.math.abs(box.height() * k - pre.height) < 4 * k)
        assertEquals("in the middle", pre.width / 2f, left + box.width() * k / 2, 3 * k); assertEquals(pre.height / 2f, top + box.height() * k / 2, 3 * k)
        assertEquals("Save", text(R.id.save_title)); assertEquals("4:5", text(R.id.save_sub)); shot("32_cropped")

        // Undo, and once more; the middle moves it; a tap on it plays, which folds it away.
        tap(R.id.undo); pass(400); assertNull(a.studio.crop); assertTrue(untouched()); assertEquals("Compress", text(R.id.save_title)); assertFalse(shown(R.id.undo))
        tap(R.id.crop); pass(400); corner(0, 580)
        a.cropper.let { v -> val (x0, y0, x1, y1) = v.frame()!!; finger(v, (x0 + x1) / 2, (y0 + y1) / 2, (x0 + x1) / 2, (y0 + y1) / 2 - 300 * (x1 - x0) / 1080) }
        val moved = a.studio.crop!!; assertTrue("${px(moved)}", px(moved)[1] in 266..274 && px(moved)[3] == 1350)
        tap(a.cropper); waitUntil { !a.cropper.isShown }; assertTrue(a.player.playWhenReady); a.player.pause(); idle()

        // Everything made of it: the original, a preset, a photo, a photo of what was saved, and the project.
        at(20)
        tap(a.shutter); waitUntil { !a.snapshotting }
        fun size(f: File) = String(ExportTest.engine.run("ffprobe", listOf("-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height", "-of", "csv=p=0", f.path))).trim().trimEnd(',')
        val photo = FakeMediaStore.files.getValue(a.lastSnapshot!!); assertEquals("1080,1350", size(photo))
        save("Everyday"); val small = saved(); assertEquals("1350,1080", size(small)); assertTrue(ssim(small.path, DesktopEngine.video, 0..141, moved) > 0.96)
        assertEquals("the sound as it was", "aac", ExportTest.probe(small.path, "stream=codec_name", "a:0").trim().substringAfter("="))
        cut(30, 41); save("Original"); val out = saved(); assertTrue(ssim(out.path, DesktopEngine.video, 30..41, moved) > 0.97)
        val p = Export.probe { out.path }!!; assertEquals(moved, p.origin!!.crop)
        val again = Snapshot.resolve("out", p, 3, { it }, { ExportTest.probe }); assertEquals(33, again.frame); assertEquals("a photo of it comes from the original, cut the same", moved, again.crop)
        flush(); val id = a.sessionId!!; assertEquals(moved, a.sessions.load(id)!!.crop); assertEquals(moved, a.sessions.load(id)!!.jobs.last().crop)
    }

    /** Without any cut, Original can't copy the camera's picture any more: it has to be made. */
    @Test fun aCropAloneIsWorthSaving() = Phone.open {
        settle(); tap(R.id.crop); pass(400); corner(-200, -300, right = true, bottom = true); val c = a.studio.crop!!
        save("Original"); val out = saved()
        assertTrue(ssim(out.path, DesktopEngine.video, 0..141, c) > 0.97); assertEquals(142, Export.probe { out.path }!!.pts.size)
        // Back lets go of the frame first, and another video starts without it.
        a.onBackPressedDispatcher.onBackPressed(); waitUntil { !a.cropper.isShown }; assertFalse(a.isFinishing); assertEquals(c, a.studio.crop)
        a.openArtifact(Library.Item(a.lastSaved!!, out.name, out.length(), 0, 0)); waitUntil { a.uri == a.lastSaved && a.probe != null }
        assertNull(a.studio.crop); assertNull(v<View>(R.id.player).clipBounds)
    }
}
