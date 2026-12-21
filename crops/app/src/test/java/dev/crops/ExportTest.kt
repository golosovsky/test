package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * Runs the app's own Export command lines through a desktop FFmpeg 9.1 (same version as the bundled
 * FFmpegKit) on a real Galaxy S25 FE camera clip, and identifies every output frame against the source.
 *
 *   FFMPEG_DIR=/path/to/ffmpeg-9.1/bin CROPS_TEST_VIDEO=/path/to/clip.mp4 ./gradlew testDebugUnitTest
 *
 * MediaCodec only exists on a phone, so encodes here use the app's software path (libx264). The cut
 * windows, rotation handling, scaling, audio and joining are identical for both paths.
 */
class ExportTest {

    companion object {
        lateinit var engine: DesktopEngine
        lateinit var probe: Export.Probe
        val work = File(System.getProperty("java.io.tmpdir"), "crops-test").apply { mkdirs() }
        private lateinit var source: List<ByteArray>
        val sourceFrames get() = source
        private const val W = 64
        private const val H = 36

        /** Every FFmpeg command line the tests ran (the app's own builders), one JSON array per line, for profiling. */
        @org.junit.AfterClass @JvmStatic fun saveCommands() {
            if (!::engine.isInitialized) return
            File("build/ffmpeg-commands.jsonl").writeText(engine.commands.joinToString("\n") { org.json.JSONArray(it).toString() })
        }

        @BeforeClass @JvmStatic fun setUp() {
            assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
            engine = DesktopEngine(DesktopEngine.ffDir)
            val v = DesktopEngine.video
            probe = Export.parseProbe(engine.ffprobe(Export.probeStreamsArgs(engine.once(v))), engine.ffprobe(Export.probeFramesArgs(engine.once(v))))!!
            source = gray(v)
            println("source: ${probe.pts.size} frames, %.3f fps, short side ${probe.shortSide}, ${probe.hwDecoder}, audio=${probe.hasAudio}".format(probe.fps))
        }

        /** Every frame exactly as stored (no duplication), display-rotated, shrunk to 64x36 grey. */
        fun gray(file: String, input: List<String> = emptyList(), crop: String = ""): List<ByteArray> =
            engine.run("ffmpeg", listOf("-v", "error") + input + listOf("-i", file,
                "-vf", "${crop}scale=$W:$H,format=gray", "-fps_mode", "passthrough", "-f", "rawvideo", "-"))
                .toList().chunked(W * H).map { it.toByteArray() }

        private fun sad(a: ByteArray, b: ByteArray): Double {
            var s = 0L
            for (i in a.indices) s += abs((a[i].toInt() and 0xff) - (b[i].toInt() and 0xff))
            return s.toDouble() / a.size
        }

        /** Which source frame each output frame is (nearest match), plus the worst best-vs-runner-up margin. */
        fun identify(file: String) = identify(gray(file), source)

        fun identify(frames: List<ByteArray>, among: List<ByteArray>): Pair<List<Int>, Double> {
            var margin = Double.MAX_VALUE
            val ids = frames.map { f ->
                val ranked = among.indices.sortedBy { sad(f, among[it]) }
                margin = minOf(margin, sad(f, among[ranked[1]]) - sad(f, among[ranked[0]]))
                ranked[0]
            }
            return ids to margin
        }

        fun probe(file: String, entries: String, stream: String) = String(engine.run("ffprobe", listOf(
            "-v", "error", "-select_streams", stream, "-show_entries", entries, "-of", "default=nw=1", file)))

        /** Video starts at 0 and frames are evenly spaced: no holes, freezes or duplicates. */
        fun assertNoGaps(file: String, frames: Int) {
            val times = String(engine.run("ffprobe", listOf("-v", "error", "-select_streams", "v:0", "-show_entries",
                "packet=pts_time", "-of", "csv=p=0", file))).lines().mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }.sorted()
            assertEquals("packets", frames, times.size)
            assertTrue("video starts at 0, got ${times.first()}", times.first() < 0.002)
            times.zipWithNext { x, y -> assertTrue("gap %.4f..%.4f".format(x, y), y - x in 0.030..0.037) }
        }

        /** Run the app's export job (software path) and move its result to [out]. */
        fun encode(clips: List<IntRange>, out: File) {
            val scratch = File(work, "scratch_${out.nameWithoutExtension}").apply { deleteRecursively(); mkdirs() }
            val job = Export.exportJob({ engine.once(DesktopEngine.video) }, probe, clips, hardware = false, scratchDir = scratch.path)
            job.commands.forEach { engine.run("ffmpeg", it) }
            out.delete(); check(File(job.result).renameTo(out))
        }
    }

    @Test fun probeReadsTheCameraFile() {
        assertEquals(142, probe.pts.size)
        assertEquals(1080L, probe.shortSide)
        assertEquals("hevc_mediacodec", probe.hwDecoder)
        assertTrue(probe.hasAudio)
        assertTrue(abs(probe.fps - 30.0) < 0.05)
        assertEquals(-90, probe.rotation)
    }

    /** Single clips, IN and OUT inclusive: first frame, B-frames, keyframes, one-frame clips, the end. */
    @Test fun cutsAreFrameExact() {
        val last = probe.pts.lastIndex
        val cases = listOf(0..0, 1..2, 2..2, 30..30, 35..37, 36..36, 29..31, 37..73, 67..69, 99..101, 100..last, last..last, 0..last)
        // Independent FFmpeg runs: one thread each (the desktop engine's inputs are thread-safe).
        cases.parallelStream().forEach { c ->
            val out = File(work, "cut_${c.first}_${c.last}.mp4")
            encode(listOf(c), out)
            val (ids, margin) = identify(out.path)
            println("cut $c -> ${ids.size} frames ${ids.first()}..${ids.last()} (match margin %.2f)".format(margin))
            assertEquals("frames for clip $c", c.toList(), ids)
            assertNoGaps(out.path, c.count())
        }
    }

    /** Output matches the YouTube preset and keeps the camera's portrait rotation flag; audio matches video. */
    @Test fun outputIsYouTube1080pPreset() {
        val out = File(work, "preset.mp4")
        encode(listOf(20..109), out)
        val v = probe(out.path, "stream=codec_name,profile,width,height,pix_fmt:stream_side_data=rotation", "v:0")
        val a = probe(out.path, "stream=codec_name,profile,sample_rate,channels,bit_rate", "a:0")
        listOf("codec_name=h264", "profile=High", "width=1920", "height=1080", "pix_fmt=yuv420p", "rotation=-90")
            .forEach { assertTrue("video: $it in\n$v", v.contains(it)) }
        listOf("codec_name=aac", "profile=LC", "sample_rate=48000", "channels=2").forEach { assertTrue("audio: $it", a.contains(it)) }
        val kbps = Regex("bit_rate=(\\d+)").find(a)!!.groupValues[1].toInt() / 1000
        assertTrue("audio ~384 kbps, got $kbps", kbps in 330..400)
        val head = out.readBytes().let { String(it, 0, minOf(it.size, 1 shl 20), Charsets.ISO_8859_1) }
        assertTrue("moov before mdat (+faststart)", head.indexOf("moov") in 0 until head.indexOf("mdat"))
        val vd = probe(out.path, "stream=duration", "v:0").substringAfter('=').trim().toDouble()
        val ad = probe(out.path, "stream=duration", "a:0").substringAfter('=').trim().toDouble()
        println("video %.3f s, audio %.3f s".format(vd, ad))
        assertTrue("A/V lengths match", abs(vd - ad) < 0.05)
    }

    /** Multi-select export: clips in pick order (not timeline order), one run, seamless joins, rotation kept. */
    @Test fun joinKeepsPickOrderFramesSyncAndRotation() {
        val picks = listOf(90..110, 10..20, 50..50, 120..probe.pts.lastIndex)
        val out = File(work, "joined.mp4")
        encode(picks, out)
        val (ids, margin) = identify(out.path)
        val expected = picks.flatMap { it.toList() }
        println("joined ${ids.size} frames (expected ${expected.size}), margin %.2f".format(margin))
        assertEquals(expected, ids)
        assertNoGaps(out.path, expected.size)
        assertTrue(probe(out.path, "stream_side_data=rotation", "v:0").contains("rotation=-90"))
        val vd = probe(out.path, "stream=duration", "v:0").substringAfter('=').trim().toDouble()
        val ad = probe(out.path, "stream=duration", "a:0").substringAfter('=').trim().toDouble()
        println("joined video %.3f s, audio %.3f s".format(vd, ad))
        assertTrue("A/V lengths match", abs(vd - ad) < 0.05)
    }

    /**
     * Strip thumbnails come straight from FFmpeg through a pipe into memory: each window holds exactly
     * the frames asked for, in order, upright (rotation applied) and filling the tile.
     */
    @Test fun thumbnailsAreTheExactFramesStreamedToMemory() {
        val w = 84; val h = 144; val size = w * h * 2
        fun thumbs(r: IntRange): ByteArray {
            val bytes = java.io.ByteArrayOutputStream()
            val t0 = System.currentTimeMillis()
            assertTrue(engine.stream(Export.thumbArgs(engine.once(DesktopEngine.video), probe, r.first, r.last, w, h, hardware = false)) { it.copyTo(bytes) })
            println("thumbs $r: ${bytes.size() / size} frames in ${System.currentTimeMillis() - t0} ms")
            return bytes.toByteArray()
        }
        // One run over the whole clip: every frame, in order.
        val all = thumbs(0..probe.pts.lastIndex)
        assertEquals(probe.pts.size * size, all.size)
        // Any window (keyframe or not, start or end) holds exactly those frames: byte for byte the same.
        for (r in listOf(0..20, 35..70, 36..36, 99..101, 120..probe.pts.lastIndex))
            assertTrue("window $r", thumbs(r).contentEquals(all.copyOfRange(r.first * size, (r.last + 1) * size)))
        // And they are upright: much closer to the video as displayed than to it upside down.
        val raw = File(work, "thumbs.raw").apply { writeBytes(all) }
        val got = gray(raw.path, listOf("-f", "rawvideo", "-pix_fmt", "rgb565le", "-s", "${w}x$h"))
        val fill = "scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,"
        val upright = gray(DesktopEngine.video, crop = fill)
        val flipped = gray(DesktopEngine.video, crop = fill + "hflip,vflip,")
        val dUp = got.indices.sumOf { sad(got[it], upright[it]) } / got.size
        val dFlip = got.indices.sumOf { sad(got[it], flipped[it]) } / got.size
        println("thumbnail vs upright frame %.2f, vs upside down %.2f (mean abs diff, 0..255)".format(dUp, dFlip))
        assertTrue(dUp < 10 && dUp * 4 < dFlip) // residue: different scalers + 16-bit colour
        val hw = Export.thumbArgs("saf:9.mp4", probe, 10, 20, w, h, hardware = true).joinToString(" ")
        assertTrue(hw, hw.contains("-c:v hevc_mediacodec -ndk_codec 1 -skip_loop_filter all -noautorotate -ss "))
        assertTrue(hw, hw.contains("scale=$h:$w:force_original_aspect_ratio=increase:flags=fast_bilinear,transpose=clock,crop=$w:$h"))
        assertTrue(hw, hw.endsWith("-f rawvideo -pix_fmt rgb565le pipe:1"))
    }

    /** The strip's audio lane: FFmpeg's PCM through memory, aligned so 0 ms of audio is 0 ms of video. */
    @Test fun waveformCoversTheClipAlignedToVideo() {
        var w: Wave? = null
        val t0 = System.currentTimeMillis()
        assertTrue(engine.stream(Export.waveArgs(engine.once(DesktopEngine.video))) { w = Wave.read(it) })
        val wave = w!!
        println("wave: ${wave.lengthMs} ms in ${System.currentTimeMillis() - t0} ms; peaks 0-50 ms ${wave.peak(0.0, 50.0)}, 100 ms-end ${wave.peak(100.0, 4700.0)}")
        assertEquals(4717.0, wave.lengthMs.toDouble(), 40.0)
        assertEquals("camera audio starts 59 ms in: silence before it", 0, wave.peak(0.0, 50.0))
        assertTrue("sound after it", wave.peak(100.0, 4700.0) > 60)
    }

    /** The "area" lane: FFmpeg's EBU R128 momentary loudness every 100 ms through memory, lined up with the audio. */
    @Test fun loudnessFollowsTheAudio() {
        var l: Loudness? = null
        assertTrue(engine.stream(Export.loudnessArgs(engine.once(DesktopEngine.video))) { l = Loudness.parse(it.bufferedReader().readText()) })
        val loud = l!!
        var w: Wave? = null
        engine.stream(Export.waveArgs(engine.once(DesktopEngine.video))) { w = Wave.read(it) }
        val peakAt = (0 until w!!.lengthMs step 10).maxBy { w!!.peak(it.toDouble(), it + 10.0) }
        val loudAt = loud.ms[loud.lufs.indices.maxBy { loud.lufs[it] }]
        println("loudness: ${loud.ms.size} points, loudest ${loud.loudest} LUFS at $loudAt ms; loudest peak at $peakAt ms")
        assertEquals(47.0, loud.ms.size.toDouble(), 2.0)
        assertEquals("every 100 ms", 100.0, loud.ms[3] - loud.ms[2], 0.5)
        assertEquals("silent while the meter's window fills", Loudness.FLOOR, loud.lufs[0])
        assertTrue(loud.loudest > Loudness.FLOOR + 3)
        assertTrue("loudest moment lines up with the loudest peak", kotlin.math.abs(loudAt - peakAt) <= 400)
    }

    @Test fun infoListsPathlessFileDetails() {
        val rows = Export.info(engine.ffprobe(Export.infoArgs(engine.once(DesktopEngine.video)))).toMap()
        rows.forEach { (k, v) -> println("$k: $v") }
        val video = rows.entries.first { it.key.endsWith("video") }.value
        listOf("hevc (Main)", "1920×1080", "30.00 fps", "rotation -90°").forEach { assertTrue(video, video.contains(it)) }
        assertTrue(rows.entries.first { it.key.endsWith("audio") }.value.contains("48000 Hz"))
        assertTrue(rows.getValue("Duration").startsWith("0:04.7"))
    }

    /** Hardware path (phone only): MediaCodec decode + encode with the flags the app relies on. */
    @Test fun hardwareCommandLine() {
        var n = 0
        val job = Export.exportJob({ "saf:${++n}.mp4" }, probe, listOf(10..20, 40..45), hardware = true, scratchDir = "/cache/export")
        val cmds = job.commands
        val line = cmds[0].joinToString(" ")
        println(line); println(cmds[1].joinToString(" "))
        assertEquals("-y -hide_banner -benchmark -v info -display_rotation:v:0 -90 -i /cache/export/encoded.mp4 -map 0 -c copy -movflags +faststart /cache/export/final.mp4", cmds[1].joinToString(" "))
        assertEquals("/cache/export/final.mp4", job.result)
        assertTrue(line.startsWith("-y -hide_banner -benchmark -v info -c:v hevc_mediacodec -ndk_codec 1 -noautorotate -ss "))
        assertTrue("one fresh input per clip", line.contains("-i saf:1.mp4") && line.contains("-i saf:2.mp4"))
        listOf("-c:v h264_mediacodec", "-profile:v high", "-bitrate_mode vbr", "-b:v 8000000", "-g 30", "format=nv12",
            "concat=n=2:v=1:a=1", "-c:a aac -b:a 384k -ar 48000 -ac 2").forEach { assertTrue(it, line.contains(it)) }
    }

    /** FFmpeg writes only into the scratch folder, whatever the clips, path or rotation. */
    @Test fun ffmpegOnlyWritesToScratch() {
        for (rot in listOf(0, -90)) for (hw in listOf(true, false)) {
            val p = Export.Probe(probe.pts, 1080, "hevc_mediacodec", true, rot)
            val job = Export.exportJob({ "saf:x.mp4" }, p, listOf(0..5, 9..9, 3..7), hw, "/data/cache/export")
            assertTrue(job.result.startsWith("/data/cache/export/"))
            for (c in job.commands) {
                assertTrue("output ${c.last()}", c.last().startsWith("/data/cache/export/"))
                // every other path-like argument is an input
                c.dropLast(1).filter { it.startsWith("/") }.forEach { assertEquals("-i", c[c.indexOf(it) - 1]) }
            }
        }
    }
}
