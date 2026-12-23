package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * The Compress tab's presets, run as the app runs them (its own command lines) through a desktop FFmpeg on the
 * camera clip. Each software preset must keep every frame in order, the rotation flag, the phone's frame
 * timing and the original soundtrack, shrink the file, stay visually equal (SSIM against the source), and
 * report FFmpeg's own progress. The hardware preset only exists on the phone; its command line is checked.
 */
class CompressTest {
    companion object {
        lateinit var engine: DesktopEngine
        lateinit var probe: Export.Probe
        val work = File(System.getProperty("java.io.tmpdir"), "crops-compress-test").apply { mkdirs() }

        /** The presets' command lines as run, for tools/profile.py (one JSON array per line). */
        @org.junit.AfterClass @JvmStatic fun saveCommands() {
            if (!::engine.isInitialized) return
            File("build/ffmpeg-commands-compress.jsonl").writeText(engine.commands.filter { "-map_metadata" in it && "-display_rotation:v:0" !in it }
                .joinToString("\n") { org.json.JSONArray(it).toString() })
        }

        @BeforeClass @JvmStatic fun setUp() {
            assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
            ExportTest.setUp()
            engine = ExportTest.engine
            probe = ExportTest.probe
        }

        /** Mean SSIM (luma) of [file] against the source, frame N to frame N (timestamps put aside). */
        fun ssim(file: String): Double {
            val said = engine.run("ffmpeg", listOf("-v", "error", "-noautorotate", "-i", file, "-noautorotate", "-i", DesktopEngine.video, "-lavfi",
                "[0:v]setpts=N/(30*TB),format=yuv420p[a];[1:v]setpts=N/(30*TB)[b];[a][b]ssim=stats_file=-", "-f", "null", "-"))
            return String(said).trim().lines().map { Regex("Y:([0-9.]+)").find(it)!!.groupValues[1].toDouble() }.average()
        }
    }

    @Test fun softwarePresetsShrinkWithoutVisibleLoss() {
        val source = File(DesktopEngine.video).length()
        val results = Compress.PRESETS.filter { !it.hardwareEncoder }.parallelStream().map { preset ->
            val out = File(work, "${preset.id}.mp4")
            val stats = mutableListOf<Stats>()
            engine.make(Compress.args(engine.once(DesktopEngine.video), probe, preset, hwDecode = false, out = out.path)) { stats += it }

            // FFmpeg's own progress: its frame count (what the app's bar follows) only goes up and ends at the whole
            // video. Its output time does not always: FFmpeg 9.1 steps it back when audio is re-encoded.
            assertTrue("${preset.id}: FFmpeg reported progress ${stats.size} times", stats.size >= 2)
            stats.zipWithNext { a, b -> assertTrue("${preset.id}: progress goes forward: $a then $b", b.frame >= a.frame) }
            assertEquals("${preset.id}: last report counts every frame", probe.pts.size.toLong(), stats.last().frame)
            assertTrue("${preset.id}: last report at the end (${stats.last().timeMs} ms)", stats.last().timeMs >= 4_600)

            // Every frame, in order, at the phone's own times; rotation flag and soundtrack untouched.
            val (ids, _) = ExportTest.identify(out.path)
            assertEquals("${preset.id}: frames", probe.pts.indices.toList(), ids)
            ExportTest.assertNoGaps(out.path, probe.pts.size)
            val v = ExportTest.probe(out.path, "stream=codec_name,codec_tag_string,pix_fmt,width,height:stream_side_data=rotation", "v:0")
            val hevc = preset.hevc
            listOf("codec_name=${if (hevc) "hevc" else "h264"}", "width=1920", "height=1080", "rotation=-90",
                "pix_fmt=${if (hevc) "yuv420p10le" else "yuv420p"}").forEach { assertTrue("${preset.id}: $it in\n$v", v.contains(it)) }
            if (hevc) assertTrue("${preset.id}: hvc1 tag", v.contains("codec_tag_string=hvc1"))
            val a = ExportTest.probe(out.path, "stream=codec_name,bit_rate", "a:0")
            assertTrue("${preset.id}: audio copied ($a)", a.contains("codec_name=aac") && Regex("bit_rate=25\\d{4}").containsMatchIn(a))
            val head = out.readBytes().let { String(it, 0, minOf(it.size, 1 shl 20), Charsets.ISO_8859_1) }
            assertTrue("${preset.id}: moov first", head.indexOf("moov") in 0 until head.indexOf("mdat"))

            val pct = out.length() * 100.0 / source
            val q = ssim(out.path)
            "%-7s %5.1f%% of the original  SSIM-Y %.4f  %5.1f fps".format(preset.id, pct, q, stats.last().fps).also { line ->
                assertTrue("${preset.id}: smaller ($line)", pct < 70)
                assertTrue("${preset.id}: visually equal ($line)", q > 0.975)
            }
        }.toList()
        results.forEach(::println)
    }

    @Test fun hardwarePresetCommandLine() {
        val line = Compress.args("saf:1.mp4", probe, Compress.preset("hevchw"), hwDecode = true, out = "/cache/compress/encoded.mp4").joinToString(" ")
        println(line)
        assertTrue(line, line.startsWith("-y -hide_banner -benchmark -v info -c:v hevc_mediacodec -ndk_codec 1 -noautorotate -i saf:1.mp4 -map 0:v:0 -map 0:a:0 -vf scale="))
        listOf(",format=nv12 -fps_mode passthrough", "-c:v hevc_mediacodec -ndk_codec 1 -profile:v main -bitrate_mode vbr -b:v 7000000 -g 30 -tag:v hvc1",
            "-c:a copy", "-map_metadata 0 -movflags +faststart /cache/compress/encoded.mp4").forEach { assertTrue(it, line.contains(it)) }
        val sw = Compress.args("saf:2.mp4", probe, Compress.preset("hevc26"), hwDecode = false, out = "o.mp4").joinToString(" ")
        assertTrue(sw, sw.contains("-noautorotate -i saf:2.mp4") && !sw.contains("mediacodec") && !sw.contains("nv12"))
    }

    /** The phone's x265 is 10-bit only and rejects "-profile:v main" (seen on the phone: "Invalid or incompatible profile set: main"). */
    @Test fun x265IsAlwaysTenBitLikeThePhonesBuild() {
        for (p in Compress.PRESETS) {
            val v = p.video(probe)
            if ("libx265" in v) assertTrue("${p.id}: $v", v.containsAll(listOf("main10", "yuv420p10le")) && "main" !in v && "yuv420p" !in v)
        }
    }

    /** Fast has a fixed bit rate: more than the video itself has would only make the file bigger. */
    @Test fun fastNeverAsksForMoreThanThereIs() {
        val small = Export.Probe(probe.pts, 1080, "h264_mediacodec", true, 0, "aac", bitRate = 1_500_000)
        assertTrue("1500000" in Compress.preset("hevchw").video(small)); assertTrue("7000000" in Compress.preset("hevchw").video(probe))
        assertTrue("${probe.bitRate}", probe.bitRate!! > 10_000_000)
    }

    @Test fun hdrKeepsTenBitAndSkipsEightBitPresets() {
        val hdr = Export.Probe(probe.pts, 1080, "hevc_mediacodec", true, -90, "aac", hdr = true)
        assertTrue(Compress.preset("hevc26").video(hdr).containsAll(listOf("main10", "yuv420p10le")))
        for (id in listOf("h264q", "h264s", "hevchw")) assertTrue(id, Compress.preset(id).unavailable(hdr) != null)
        for (p in Compress.PRESETS) assertNull(p.id, p.unavailable(probe))
        val other = Export.Probe(probe.pts, 1080, "h264_mediacodec", true, 0, "opus")
        assertTrue(Compress.args("x", other, Compress.preset("hevc26"), false, "o.mp4").joinToString(" ").contains("-c:a aac -b:a 192k"))
    }

    /** A chat app's video, sent on: a second encode saves nothing and shows. After a cut there has to be one. */
    @Test fun aSmallVideoIsNotCompressedAgain() {
        val small = Export.Probe(probe.pts, 720, "h264_mediacodec", true, 0, "aac", bitRate = 1_200_000)
        for (p in Compress.PRESETS.filter { it.id != "hevc26" }) { assertEquals(p.id, "Already this small", p.refused(small, whole = true)); assertNull(p.refused(small, whole = false)) }
        for (p in Compress.PRESETS) { assertNull(p.refused(probe, whole = true)); assertTrue(p.size(small, 10_000_000) <= (1_200_000 + 256_000) / 8 * 10) }
        for (p in Compress.PRESETS.filter { !it.hardwareEncoder }) assertTrue(p.id, p.video(small).joinToString(" ").contains("-maxrate 1200000 -bufsize 2400000"))
        // 4K comes out as 1080p, so as small as from 1080p, not a part of 4K's size.
        val uhd = Export.Probe(probe.pts, 2160, "hevc_mediacodec", true, 0, "aac", bitRate = 50_000_000)
        assertEquals(Compress.preset("h264q").size(probe, 10_000_000), Compress.preset("h264q").size(uhd, 10_000_000))
    }

    @Test fun projectsWithAPresetThatIsGoneStillWork() {
        assertEquals(listOf("hevc26", "hevc26", "h264q"), listOf("hevc", "dark10", "yt1080").map { Compress.preset(it).id })
    }

    /** The expected sizes in Save's menu, against what the encoder makes of a real clip. */
    @Test fun sizesAreAboutRight() {
        for (p in Compress.PRESETS.filter { !it.hardwareEncoder }) {
            val made = File(work, "size-${p.id}.mp4"); engine.make(Compress.args(engine.once(DesktopEngine.video), probe, p, hwDecode = false, out = made.path)) {}
            val told = p.size(probe, Taken.durationUs(probe.pts)); println("${p.id}: told $told, made ${made.length()}")
            assertTrue("${p.id}: told $told, made ${made.length()}", told in (made.length() * 0.6).toLong()..(made.length() * 1.6).toLong())
        }
    }

    @Test fun fileNames() {
        assertEquals("20261220_210543_compressed_20261221-101500_hevc26.mp4", Compress.fileName("20261220_210543", "20261221-101500", Compress.preset("hevc26")))
        assertEquals("ids are unique", Compress.PRESETS.size, Compress.PRESETS.map { it.id }.toSet().size)
    }
}
