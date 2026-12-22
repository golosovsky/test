package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Artifacts on the real camera clip with the desktop FFmpeg, through the app's own command lines: the creation time
 * and origin each one carries, and snapshots that are the exact frame, lossless, full size and upright.
 */
class ArtifactTest {
    private val engine get() = ExportTest.engine
    private val probe get() = ExportTest.probe
    private val dir = File(ExportTest.work, "artifacts").apply { mkdirs() }

    @Before fun setUp() {
        assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
        ExportTest.setUp()
    }

    private fun tags(file: String) = Export.parseProbe(engine.ffprobe(Export.probeStreamsArgs(file)), engine.ffprobe(Export.probeFramesArgs(file)))!!
    private fun creationIso(file: String) = String(engine.run("ffprobe", listOf("-v", "error", "-show_entries", "format_tags=creation_time", "-of", "default=nw=1:nk=1", file))).trim()
    /** MP4 keeps whole seconds: what a container can hold of [us]. */
    private fun seconds(us: Long) = Taken.iso(Math.floorDiv(us, 1_000_000L) * 1_000_000L)

    private fun export(clips: List<IntRange>, name: String): File {
        val scratch = File(dir, "scratch-$name").apply { deleteRecursively(); mkdirs() }
        val meta = Export.metadataArgs(Taken.ofExport(probe, clips), Origin.of(Origin.EXPORT, "file://${DesktopEngine.video}", DesktopEngine.video, probe, clips))
        val job = ExportTest.studio(probe, clips).exportJob({ engine.once(DesktopEngine.video) }, probe, hardware = false, scratchDir = scratch.path, meta = meta)
        job.texts.forEach { (path, text) -> File(path).writeText(text) }
        job.commands.forEach { assertTrue(engine.ffmpeg(it) {}) }
        return File(dir, "$name.mp4").also { File(job.result).copyTo(it, overwrite = true) }
    }

    @Test fun sourceHasACreationTime() {
        assertEquals("2026-12-20T20:05:49.000000Z", Taken.iso(probe.creationUs!!))
        assertEquals(60, probe.utcOffsetMinutes)
        assertEquals(null, probe.origin)
        assertTrue("written by the phone's camera (com.android.version): stamped when recording stopped", probe.androidRecorder)
    }

    @Test fun oneClipExportIsDatedAtItsFirstFrameAndKnowsItsOrigin() {
        val clip = 75..90 // starts 2.5 s in
        val out = export(listOf(clip), "one")
        // The camera stamps the stop: recording started one duration (142 frames, 4.733 s) earlier, at 20:05:44.267.
        val expected = probe.creationUs!! - (probe.pts.last() - probe.pts.first() + Export.frameUs(probe.pts)) + probe.pts[clip.first]
        println("one clip from ${probe.pts[clip.first]} us: creation ${creationIso(out.path)} (exact ${Taken.iso(expected)})")
        assertEquals(seconds(expected), creationIso(out.path)) // the rotation fix-up copy keeps it too
        val o = tags(out.path).origin!!
        assertEquals(listOf(clip), o.clips); assertEquals(probe.pts.size, o.frames); assertEquals(probe.pts.last(), o.lastUs)
        assertEquals(DesktopEngine.video, o.path)
        assertTrue(o.matches(probe))
    }

    @Test fun joinedExportKeepsTheOriginalTime() {
        val out = export(listOf(100..110, 10..20), "joined")
        assertEquals(Taken.iso(probe.creationUs!!), creationIso(out.path))
        assertEquals(listOf(100..110, 10..20), tags(out.path).origin!!.clips)
    }

    @Test fun compressedKeepsTheOriginalTimeAndKnowsItsOrigin() {
        val out = File(dir, "compressed.mp4")
        val meta = Export.metadataArgs(probe.creationUs, Origin.of(Origin.COMPRESS, "file://${DesktopEngine.video}", DesktopEngine.video, probe, listOf(0..probe.pts.lastIndex)))
        assertTrue(engine.ffmpeg(Compress.args(engine.once(DesktopEngine.video), probe, Compress.preset("h264q"), hwDecode = false, out = out.path, meta = meta)) {})
        assertEquals(Taken.iso(probe.creationUs!!), creationIso(out.path))
        val p = tags(out.path)
        assertEquals(probe.pts.size, p.pts.size)
        assertEquals(probe.pts.size, p.origin!!.total)
    }

    /** The frame through an independent route: decode the whole clip, keep frame [n] by number, same pixel conversion. */
    private fun reference(n: Int, file: String = DesktopEngine.video): ByteArray = engine.run("ffmpeg", listOf("-v", "error", "-i", file,
        "-vf", "select=eq(n\\,$n),scale=flags=accurate_rnd+full_chroma_int+full_chroma_inp,format=rgb24", "-frames:v", "1", "-f", "rawvideo", "-"))

    private fun pixels(png: String) = engine.run("ffmpeg", listOf("-v", "error", "-i", png, "-f", "rawvideo", "-pix_fmt", "rgb24", "-"))
    private fun md5(b: ByteArray) = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun snapshotIsTheExactFrameLosslessFullSizeUpright() {
        for (f in listOf(0, 1, 47, 75, probe.pts.lastIndex)) {
            val png = File(dir, "snap$f.png")
            val t0 = System.nanoTime()
            assertTrue(engine.ffmpeg(Export.snapshotArgs(engine.once(DesktopEngine.video), probe, f, png.path)) {})
            val ms = (System.nanoTime() - t0) / 1_000_000
            val info = String(engine.run("ffprobe", listOf("-v", "error", "-show_entries", "stream=codec_name,width,height,pix_fmt", "-of", "csv=p=0", png.path))).trim()
            println("snapshot f$f: $info, ${png.length()} bytes, $ms ms")
            assertEquals("png,1080,1920,rgb24", info) // portrait, as the camera's rotation flag says; the full 1080p frame
            assertEquals("frame $f, bit for bit", md5(reference(f)), md5(pixels(png.path)))
        }
    }

    @Test fun snapshotOfAnExportComesFromTheOriginal() {
        val clips = listOf(100..110, 10..20)
        val out = export(clips, "for-snapshot")
        val exportProbe = tags(out.path)
        val sources = mapOf("file://${DesktopEngine.video}" to probe)
        val pick = Snapshot.resolve("export", exportProbe, 15, { it }, { sources[it] })
        assertEquals(14, pick.frame) // artifact frame 15 = 5th frame of the second clip: f14
        assertEquals("file://${DesktopEngine.video}", pick.uri)
        val png = File(dir, "from-original.png")
        assertTrue(engine.ffmpeg(Export.snapshotArgs(engine.once(DesktopEngine.video), pick.probe, pick.frame, png.path)) {})
        assertEquals(md5(reference(14)), md5(pixels(png.path)))
        // The fallback, from the export itself, is the same moment (after one more generation of encoding).
        val fallback = File(dir, "from-export.png")
        assertTrue(engine.ffmpeg(Export.snapshotArgs(engine.once(out.path), exportProbe, 15, fallback.path)) {})
        assertEquals(md5(reference(15, out.path)), md5(pixels(fallback.path)))
        // Identified from the export's own decoded frames: an RGB PNG turned back to gray is too close to call between
        // neighbours (f13/f14 differ by ~1 grey level here).
        assertEquals("the export's frame 15 is the original's frame 14", 14, ExportTest.identify(ExportTest.gray(out.path), ExportTest.gray(DesktopEngine.video)).first[15])
    }
}
