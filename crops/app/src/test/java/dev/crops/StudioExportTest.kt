package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Studio's exported file, taken apart again: every frame is identified against the source (or is black) and must appear
 * at the moment the timeline says; the sound must be the preview's mix. Same command lines as the phone, software encoder.
 */
class StudioExportTest {
    private val engine get() = ExportTest.engine
    private val probe get() = ExportTest.probe
    private val pts get() = probe.pts

    @Before fun setUp() {
        assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
        ExportTest.setUp()
    }

    private fun studio(vararg clips: IntRange) = Studio(pts, clips.mapIndexed { i, c -> Session.Clip(i + 1, c.first, c.last) })

    private fun export(s: Studio, name: String, batch: Int = Studio.BATCH): File {
        val dir = File(ExportTest.work, "studio-$name").apply { deleteRecursively(); mkdirs() }
        val job = s.exportJob({ engine.once(DesktopEngine.video) }, probe, hardware = false, scratchDir = dir.path, batch = batch)
        job.texts.forEach { (path, text) -> File(path).writeText(text) }
        val t0 = System.currentTimeMillis()
        job.commands.forEach { engine.run("ffmpeg", it) }
        println("$name: ${s.shots().size} shots, ${job.commands.size} runs, ${s.length / 1000} ms of video in ${System.currentTimeMillis() - t0} ms")
        return File(job.result)
    }

    private fun times(file: File) = Export.parseFrames(engine.ffprobe(Export.probeFramesArgs(file.path)))

    /** Compare every frame of [file] with what the preview's own model shows at that moment. */
    private fun check(s: Studio, file: File) {
        val t = times(file); val frames = ExportTest.gray(file.path)
        assertEquals("a time per frame", t.size, frames.size)
        assertEquals("starts at 0", 0L, t.first())
        val black = frames.map { f -> f.all { (it.toInt() and 0xFF) < 24 } }
        val (ids, margin) = ExportTest.identify(frames.filterIndexed { i, _ -> !black[i] }, ExportTest.sourceFrames)
        val shown = ids.iterator()
        var worst = 0L
        for (i in t.indices) {
            val want = s.frameAt(t[i] + 500) // half the shortest thing that counts, clear of rounding
            assertEquals("black at ${t[i]} us?", want == null, black[i])
            if (want != null) {
                assertEquals("source frame at ${t[i]} us", want.first, shown.next())
                worst = maxOf(worst, abs(t[i] - want.second))
            }
        }
        // And nothing is missing: each frame the timeline shows for 1 ms or more has its own frame in the file.
        val expected = s.shots().flatMap { shot -> shot.frames?.map { maxOf(shot.from, shot.offset + pts[it]) }.orEmpty() }
        assertEquals("frames of clips", expected.size, black.count { !it })
        for (e in expected) worst = maxOf(worst, t.minOf { abs(it - e) })
        println("${t.size} frames (${black.count { it }} black), worst time error $worst us, match margin %.2f".format(margin))
        assertTrue("$worst us off", worst <= 25)
        assertTrue("no frame stays longer than the timeline's", t.toList().zipWithNext { a, b -> b - a }.max() <= 2 * Export.frameUs(pts))
        val length = ExportTest.probe(file.path, "stream=duration", "v:0").substringAfter('=').trim().toDouble()
        assertEquals("length", s.length / 1e6, length, 0.034)
        assertTrue("camera's rotation flag", ExportTest.probe(file.path, "stream_side_data=rotation", "v:0").contains("rotation=-90"))
    }

    private fun pcm(args: List<String>): ShortArray = engine.run("ffmpeg", args.map { if (it == Export.PIPE) "-" else it })
        .let { b -> ShortArray(b.size / 2).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) } }

    @Test fun overlapsGapsHiddenAndMutedClipsComeOutFrameByFrame() {
        val s = studio(30..60, 90..130, 0..25, 60..80, 100..110)
        s.trimAudio(1, pts[20], pts[75]); s.settle()       // sound longer than its picture on both sides
        s.move(2, -650_010)                                // under #1, coming out in the middle of a frame
        s.move(3, 900_000)                                 // black before it
        s.toRow(4, 0); s.move(4, 700_123)
        s.toggleVideo(5); s.toggleAudio(2)                 // hidden at the end: black, with sound
        val file = export(s, "edit")
        check(s, file)
        // The file's sound is the preview's mix (through AAC): same length, same place, nearly the same samples.
        val mix = pcm(s.mixArgs { engine.once(DesktopEngine.video) })
        val got = pcm(listOf("-v", "error", "-i", file.path, "-f", "s16le", "-ar", "48000", "-ac", "2", "-"))
        assertTrue("${got.size / 2} vs ${mix.size / 2} samples", abs(got.size - mix.size) / 2 <= 1024)
        fun error(shift: Int) = (4800 until minOf(got.size, mix.size) - 4800).sumOf { i -> val e = (got[i] - mix[i + 2 * shift]).toDouble(); e * e }
        val best = (-960..960 step 48).minBy { error(it) }
        val power = mix.sumOf { it.toDouble() * it }
        println("sound: best at shift $best samples, error/power %.4f".format(error(0) / power))
        assertEquals("in sync", 0, best)
        assertTrue(error(0) < power * 0.05)
    }

    @Test fun twentyClipsJoinWithoutASeam() {
        val s = studio(*Array(20) { (it * 37 % 135).let { f -> f..f + 6 } })
        check(s, export(s, "twenty"))
        assertEquals("batches of ${Studio.BATCH}, then the join", 6, s.exportJob({ "x" }, probe, false, "/c").commands.size)
    }

    @Test fun randomEditsComeOutAsPreviewed() {
        for (seed in 1..4) {
            val r = java.util.Random(seed.toLong())
            val s = studio(*Array(5) { r.nextInt(110).let { f -> f..f + 3 + r.nextInt(25) } })
            repeat(12) {
                val id = 1 + r.nextInt(5)
                when (r.nextInt(6)) {
                    0, 1 -> s.move(id, r.nextInt(1_200_000) - 700_000L)
                    2 -> s.toRow(id, r.nextInt(5))
                    3 -> { s.trimVideo(id, r.nextInt(70), 71 + r.nextInt(70)); s.settle() }
                    4 -> s.toggleVideo(id)
                    5 -> { s.trimAudio(id, r.nextInt(2_000_000).toLong(), 2_100_000L + r.nextInt(2_000_000)); s.settle() }
                }
            }
            check(s, export(s, "random$seed", batch = 1 + seed))
        }
    }

    @Test fun mutedEverywhereHasNoSoundTrack() {
        val s = studio(10..15).apply { toggleAudio(1) }
        assertEquals("", ExportTest.probe(export(s, "mute").path, "stream=codec_name", "a:0").trim())
    }

    /** Phone only: MediaCodec on both ends, a fresh input per shot and sound, everything written to the scratch folder. */
    @Test fun hardwareCommandLines() {
        val s = studio(0..9, 20..29, 40..49, 60..69, 80..89)
        var n = 0
        val job = s.exportJob({ "saf:${++n}.mp4" }, probe, hardware = true, scratchDir = "/cache/export")
        job.commands.forEach { println(it.joinToString(" ")) }
        assertEquals(3, job.commands.size); assertEquals("5 pictures and 5 sounds", 10, n)
        assertEquals(4, job.commands[0].count { it == "hevc_mediacodec" })
        for (c in job.commands.dropLast(1)) listOf("-profile:v high", "-bitrate_mode vbr", "-b:v 8000000", "-g 30", "format=nv12", "-ndk_codec 1 -noautorotate -ss ").forEach { assertTrue(it, it in c.joinToString(" ")) }
        job.commands.last().joinToString(" ").let { join -> listOf("-display_rotation:v:0 -90", "-c:v copy", "-c:a aac -b:a 384k -ar 48000 -ac 2").forEach { assertTrue(it, it in join) } }
        assertTrue(job.commands.dropLast(1).all { "h264_mediacodec" in it && it.last().startsWith("/cache/export/part") })
        assertEquals(listOf(0L, s.start(s.blocks[4]) / 1000, s.length / 1000), job.startsMs)
        assertEquals("/cache/export/final.mp4", job.commands.last().last())
        assertNull(job.texts.keys.firstOrNull { !it.startsWith("/cache/export/") })
    }
}
