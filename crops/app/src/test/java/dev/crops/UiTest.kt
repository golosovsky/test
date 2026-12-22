package dev.crops

import android.net.Uri
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

/**
 * The real activity on a Robolectric Android 16 runtime, sized like a Galaxy S25 FE, driven by a finger ([Phone]). FFmpeg is
 * the desktop 9.1 binary (same command lines), and the strip's exact thumbnails come from it through the same in-memory
 * pipe code as on the phone. Here: the strip, the shutter, trimming, saving, photos, what was made, Settings. Every frame of
 * the saved files is checked. Screenshots of each step go to app/build/screens/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class UiTest {
    @Before fun setUp() { assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available); ExportTest.setUp() }

    @Test fun stripLaneRulerAndRing() = Phone.open {
        assertEquals("events by default", LANE_EVENTS, a.laneStyle())
        waitUntil { a.loudness != null } // the audio lane under the thumbnails: FFmpeg's EBU R128 meter
        settle(); shot("01_opened")
        assertLanePinned(a)
        // Settings, Audio lane: the other looks draw the peaks, loaded on first use.
        fun lane(style: String) { androidx.preference.PreferenceManager.getDefaultSharedPreferences(a).edit().putString(LANE_KEY, style).commit(); a.applyLaneStyle() }
        lane(LANE_AREA); settle(); assertLanePinned(a)
        lane(LANE_BARS); waitUntil { a.wave != null }; settle(); assertLanePinned(a)
        lane(LANE_LINE); settle(); assertLanePinned(a)
        lane(LANE_BARS); settle() // bars for the rest: the look that used to jiggle
        assertAllTilesExact(a); assertEquals(0, a.currentFrame())
        // The ruler: whole seconds at 1 s per tile, spaced so labels never crowd.
        a.strip.drawToBitmap()
        assertTrue("ruler ${a.ruler.drawn}", a.ruler.drawn.size >= 2 && a.ruler.drawn.all { Regex("\\d:\\d\\d").matches(it) } && "0:00" in a.ruler.drawn)
        assertEquals(File(DesktopEngine.video).nameWithoutExtension, text(R.id.project_name))
        assertEquals("0:00.000", text(R.id.time)); assertEquals("f0", text(R.id.time_sub))
        assertEquals("nothing cut: the whole video is what Save is about", a.probe!!.pts.last() + Export.frameUs(a.probe!!.pts), a.result.length)
        assertEquals("Compress", text(R.id.save_title)); assertEquals(android.text.format.Formatter.formatShortFileSize(a, File(DesktopEngine.video).length()), text(R.id.save_sub))

        // Turn the ring four detents (finger right to left): 1 s per tile down to single frames.
        turnWheel(+4)
        assertTrue("at ${a.timeline.levelLabel()}", a.timeline.perFrame)
        assertEquals(a.timeline.level, a.wheel.level)
        assertEquals("a click per detent", 4, a.wheel.felt["DETENT"])
        assertTrue("ridge ticks between detents: ${a.wheel.felt}", (a.wheel.felt["RIDGE"] ?: 0) >= 8)
        a.strip.drawToBitmap()
        assertTrue("frame ruler ${a.ruler.drawn}", a.ruler.drawn.isNotEmpty() && a.ruler.drawn.all { Regex("\\d:\\d\\d\\.\\d{3}").matches(it) })
        turnWheel(+3) // already at the finest: the ring stops (and thuds), the zoom stays
        assertTrue(a.timeline.perFrame); assertEquals("STOP", a.wheel.lastFeel)
        settle(); assertAllTilesExact(a); shot("02_frame_zoom"); assertLanePinned(a)

        // Scratch forward ~30 frames by dragging the strip left, like Gallery.
        drag(a.strip, -30f * a.resources.getDimensionPixelSize(R.dimen.tile_width))
        assertEquals("playhead and player agree", a.currentFrame(), a.frameUnderPlayhead())
        assertTrue("dragged ~30 frames, at ${a.currentFrame()}", a.currentFrame() in 27..31)
        assertEquals("f${a.currentFrame()}", text(R.id.time_sub))

        // Zoom moves continuously: a fraction of a notch changes the scale a little, around the same frame.
        a.zoomTo(Timeline.DEFAULT_LEVEL.toFloat()); settle(); a.strip.measureAndLayout()
        fun edge() = a.strip.let { r -> r.getChildAt(0).let { v -> v.left - r.getChildAdapterPosition(v) * v.width } }
        val here = a.currentFrame(); val t0 = System.nanoTime(); var steps = 0; var origin = edge()
        for (k in 1..40) {
            a.zoomTo(Timeline.DEFAULT_LEVEL + k / 100f); a.strip.measureAndLayout(); steps++
            assertEquals(here, a.frameUnderPlayhead()!!, 1) // stays under the white line
            assertTrue("a small step, not a jump: $origin to ${edge()}", origin - edge() in -4..40); origin = edge()
        }
        println("zoom: %.2f ms per step".format((System.nanoTime() - t0) / 1e6 / steps))
        // One ring turns both: a second is as long on the result as on the strip.
        assertEquals(56 * d * a.timeline.tileScale / Timeline.tileUs(a.timeline.level.toFloat(), Export.frameUs(a.probe!!.pts)), a.result.scale, a.result.scale * 0.02)
    }

    /** Hold for a clip, slide to lock, the way back, trim, bin, undo: each with one finger. */
    @Test fun theShutterCutsAndGripsTrim() = Phone.open {
        val s = a.shutter
        assertEquals("Tap for a photo · hold for a clip", text(R.id.hint)); assertTrue(!shown(R.id.undo) && !shown(R.id.layers) && !shown(R.id.bin))
        // Held: it begins at the frame that was there at the press, plays, and ends where it is let go.
        at(20)
        finger(s, 60f, 60f, hold = 300) {
            waitUntil(step = 10) { a.currentFrame() > 30 }
            assertEquals(20, a.began); assertEquals(Shutter.State.HELD, s.state); assertTrue(a.player.isPlaying)
            assertEquals("Release to cut", text(R.id.hint)); assertTrue(shown(R.id.lock))
            idle(); shot("03_held")
        }
        assertEquals("one clip, begun where the finger came down", 20, a.studio.clips.single().a); assertTrue(a.studio.clips.single().b > 20)
        assertNull(a.began); assertTrue(!a.player.isPlaying); assertEquals("CUT", a.haptics.last)
        assertTrue(shown(R.id.undo)); tap(R.id.undo); assertTrue(a.studio.blocks.isEmpty() && !shown(R.id.undo))
        assertEquals("Compress", text(R.id.save_title))

        // Slid up: locked, the video stops, and the strip goes to the end by hand; the clip grows on both.
        at(30); finger(s, 60f, 60f, 60f, 60f - 60 * d, hold = 300)
        assertEquals(Shutter.State.LOCKED, s.state); assertTrue(!a.player.isPlaying); assertEquals("Scrub to the end, then tap", text(R.id.hint)); assertTrue(!v<View>(R.id.save).isEnabled)
        at(59); a.result.show(a.result.length); settle(); shot("04_locked")
        assertEquals(ms(59) - ms(30), a.result.growing!! / 1000, 1)
        tap(s); assertEquals(30..59, a.studio.clips.single().frames); assertEquals("Save", text(R.id.save_title)); assertEquals("1.0 s", text(R.id.save_sub))
        // The other way round is the same clip; too short is none; Back drops one that was begun.
        assertEquals(2, cut(119, 90))
        at(5); finger(s, 60f, 60f, 60f, 60f - 60 * d, hold = 300); at(5); tap(s)
        assertEquals(2, a.studio.blocks.size); assertEquals("Too short for a clip", text(R.id.note_text))
        at(5); finger(s, 60f, 60f, 60f, 60f - 60 * d, hold = 300); a.onBackPressedDispatcher.onBackPressed(); idle()
        assertNull(a.began); assertEquals(Shutter.State.READY, s.state); assertEquals(2, a.studio.blocks.size)
        assertEquals("2 clips · 2.0 s", text(R.id.save_sub))

        // A tap on its mark picks a clip: grips, bin, and Save is about it alone. Back lets go of it.
        at(45); tap(a.strip); assertEquals(1, a.picked); assertEquals("Save #1", text(R.id.save_title)); assertTrue(shown(R.id.bin) && !shown(R.id.made))
        settle(); shot("05_picked")
        val px = a.resources.getDimensionPixelSize(R.dimen.tile_width) * a.timeline.tileScale
        fun x(f: Int) = (a.strip.width / 2f + ((a.timeline.positionOf(f).let { it.first + it.second.toDouble() }) - a.timeline.positionOf(a.currentFrame()).let { it.first + it.second.toDouble() }) * px).toFloat()
        val y = a.strip.height / 2f
        finger(a.strip, x(60), y, x(70), y) {
            assertTrue("the preview shows its last frame", a.currentFrame() in 68..70); assertEquals("f${a.currentFrame()}", text(R.id.time_sub))
            assertEquals(45, a.frameUnderPlayhead()!!, 1) // the strip stays
        }
        val longer = a.studio.block(1)
        assertTrue("$longer", longer.video.first == 30 && longer.video.last in 68..70); assertTrue("picture and sound", a.studio.whole(longer))
        assertEquals("the next one follows", a.studio.end(longer), a.studio.start(a.studio.block(2))); assertEquals("back where it was", 45, a.currentFrame())
        finger(a.strip, x(30), y, x(46), y); assertEquals("a start catches on the white line", 45, a.studio.block(1).video.first)
        assertTrue("DETENT" in a.haptics.felt)
        val n = a.studio.blocks
        finger(a.strip, x(45), y, x(45) + 2, y); assertEquals("a touch is no trim", n, a.studio.blocks)
        tap(R.id.undo); tap(R.id.undo); assertEquals(30..59, a.studio.block(1).video); assertNull(a.picked)
        // Held at the side, the strip rolls on under the grip.
        a.pick(1); a.zoomTo(Timeline.LEVELS.lastIndex - 1f); at(55); settle()
        finger(a.strip, a.strip.run { x(60) }, y, a.strip.width - 8f, y, wait = 1200)
        assertTrue("rolled to ${a.studio.block(1).video}", a.studio.block(1).video.last > 75)
        tap(R.id.undo); a.pick(2); tap(R.id.bin); assertEquals(listOf(1), a.studio.blocks.map { it.id }); assertEquals("GONE", a.haptics.last)
        a.pick(1); a.onBackPressedDispatcher.onBackPressed(); idle(); assertNull(a.picked); assertTrue(!a.isFinishing)
        assertTrue("the log tells how long the video took to start", ShadowLog.getLogsForTag(TAG).any { Regex("shutter: playing \\d+ ms after the clip began, .*").matches(it.msg) })
    }

    /** What the design is about: how often a finger comes down for each job (README's table; Save's menu still costs a tap of its own). */
    @Test fun touchesPerJob() = Phone.open {
        fun job(name: String, most: Int, what: () -> Unit) { touches = 0; what(); println("$name: $touches touches"); assertTrue("$name took $touches", touches <= most) }
        at(10)
        job("a photo", 1) { tap(a.shutter); waitUntil { !a.snapshotting }; assertTrue(a.lastSnapshot != null) }
        job("compress the whole video", 2) { save("Plays anywhere"); saved(SavedSession.COMPRESS) }
        job("cut one, save it", 3) { held(); save("Original"); saved() }
        at(100); job("one more, joined", 3) { held(); save("Original"); saved() }
        val before = a.studio.blocks.map { it.id }
        job("swap them, save both files", 3) {
            val (x, y) = spot(1); val r = a.result
            finger(r, x, y, x + ((a.studio.length + 200_000) * r.scale).toFloat(), y, hold = 300)
            assertEquals(before.reversed(), a.studio.blocks.map { it.id }); save("Original, then Plays anywhere"); saved(SavedSession.COMPRESS)
        }
    }

    @Test fun savePhotosWhatWasMadeAndSettings() {
        Phone.open {
            val (one, two) = (20..34) to (80..99)
            cut(two.first, two.last); cut(one.first, one.last) // joined in the order they were cut
            save("Original"); assertTrue(a.exporting); assertEquals("Saving", text(R.id.save_title)); shot("06_saving")
            val out = saved(); settle(); shot("07_saved")
            assertTrue(out.path, Regex(".*/Download/crops/${File(DesktopEngine.video).nameWithoutExtension}_\\d{8}-\\d{6}_c1-c2\\.mp4").matches(out.path))
            assertEquals(two.toList() + one, ExportTest.identify(out.path).first); ExportTest.assertNoGaps(out.path, one.count() + two.count())
            assertTrue(text(R.id.note_text), text(R.id.note_text).contains("Download/crops/")); assertTrue(shown(R.id.note_share)); assertEquals("SAVED", a.haptics.last)

            // The picked clip is saved alone; the same twice is two files; the first one keeps its bytes.
            val firstBytes = out.readBytes().contentHashCode()
            tapClip(2); assertEquals(2, a.picked); save("Original"); val again = saved()
            assertTrue("new file ${again.name}", again != out); assertEquals(one.toList(), ExportTest.identify(again.path).first)
            assertEquals(firstBytes, out.readBytes().contentHashCode())
            val log = ShadowLog.getLogsForTag(TAG).joinToString("\n") { it.msg }
            listOf("Crops ", "startup: first frame drawn", "open ", "streams:", "probe: 142 frames", "work: trying MediaCodec", "work: trying software", "work: export SAVED")
                .forEach { assertTrue("log has '$it'", log.contains(it)) }

            // Hold the name: full path and ffprobe's details of the source video.
            v<View>(R.id.project).performLongClick(); waitUntil { a.lastInfo != null }
            listOf(DesktopEngine.video, "hevc (Main)", "1920×1080", "rotation -90°").forEach { assertTrue(it, a.lastInfo!!.contains(it)) }
            settle(); org.robolectric.shadows.ShadowDialog.getLatestDialog()!!.let { shot("07b_info", it.window!!.decorView); it.dismiss() }

            // A photo of the frame on screen, on the strip and on the result: a lossless PNG dated when that moment was filmed.
            a.pick(null); at(47); tap(a.shutter); waitUntil { !a.snapshotting }
            val snap = FakeMediaStore.files.getValue(a.lastSnapshot ?: error("photo failed"))
            assertTrue(snap.path, Regex(".*/Download/crops/snapshots/${File(DesktopEngine.video).nameWithoutExtension}_snapshot_\\d{8}-\\d{6}_f47\\.png").matches(snap.path))
            assertSnapshot(snap, ExportTest.probe, 47); assertEquals("Photo saved", text(R.id.note_text))
            a.focus(true); a.result.show(a.studio.start(a.studio.block(2)) + 1000); tap(a.shutter); waitUntil { !a.snapshotting }
            assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), ExportTest.probe, one.first)

            // Everything made waits behind the button at the left.
            tap(R.id.made); settle(); shotSheet("08_made")
            val titles = a.rows.rows.map { it.title }
            assertEquals("newest first", listOf(a.getString(R.string.crops_section, 2), again.name, out.name, a.getString(R.string.snapshots_section, 2)), titles.take(4))
            assertTrue("real sizes, not MediaStore's 0 before its scan", a.rows.rows[1].details.contains(android.text.format.Formatter.formatShortFileSize(a, again.length())))
            assertEquals("the open video stays highlighted", Uri.fromFile(File(DesktopEngine.video)), a.rows.active)
            a.closeSheet()

            // Compress the whole video: start x265, cancel with the same button; then x264 to the end.
            repeat(2) { a.pick(a.studio.blocks[0].id); tap(R.id.bin) }; assertEquals("Compress", text(R.id.save_title))
            save("Small"); waitUntil { (Work.running?.stats?.frame ?: 0) > 0 } // FFmpeg's statistics, not an estimate
            pass(600); Thread.sleep(550); assertEquals("Tap to cancel", text(R.id.save_sub)); shot("08b_compressing")
            tap(R.id.save); waitUntil { Work.running == null }
            assertEquals("cancelled: nothing saved", 0, FakeMediaStore.files.values.count { it.parent!!.endsWith("Download/crops/compressed") })
            waitUntil { WorkService.title == null }; save("Plays anywhere")
            val small = saved(SavedSession.COMPRESS)
            assertTrue(small.path, Regex(".*/Download/crops/compressed/${File(DesktopEngine.video).nameWithoutExtension}_compressed_\\d{8}-\\d{6}_h264q\\.mp4").matches(small.path))
            assertEquals(ExportTest.probe.pts.indices.toList(), ExportTest.identify(small.path).first)
            assertTrue("smaller: ${small.length()} bytes", small.length() < File(DesktopEngine.video).length() * 0.7)
            text(R.id.note_text).let { assertTrue(it, Regex("Saved ${Regex.escape(small.name)}: .+ → .+ \\(\\d+%\\) in .+").matches(it) && !it.contains("?")) }
            assertEquals("same creation time as the original", ExportTest.probe.creationUs, Export.parseProbe(ExportTest.engine.ffprobe(Export.probeStreamsArgs(small.path)), "0\n")?.creationUs)
            assertEquals(ExportTest.probe.creationUs!! / 1000, FakeMediaStore.taken[small])
            val clog = ShadowLog.getLogsForTag(TAG).joinToString("\n") { it.msg }
            listOf("compress hevc (Small)", "work: trying MediaCodec", "work: cancelled", "work: compress CANCELLED", "work: compress SAVED").forEach { assertTrue("log has '$it'", clog.contains(it)) }

            // Open it: the whole app now works on the compressed video, and a photo there comes from the original, frame for frame.
            fun made(f: File) { tap(R.id.made); a.rows.rows.first { it.title == f.name }.onClick!!(); waitUntil { a.probe != null && a.sessionId != null }; assertEquals(f, FakeMediaStore.files.getValue(a.uri!!)) }
            made(small)
            assertEquals(a.uri, a.player.currentMediaItem!!.localConfiguration!!.uri); assertEquals(small.nameWithoutExtension, text(R.id.project_name))
            assertEquals("a fresh start", 0, a.studio.clips.size); assertEquals(Origin.COMPRESS, a.probe!!.origin!!.kind)
            settle(); assertAllTilesExact(a); at(63)
            tap(a.shutter); waitUntil { !a.snapshotting }
            assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), ExportTest.probe, 63); assertEquals("Photo saved from the original", text(R.id.note_text))
            assertTrue(ShadowLog.getLogsForTag(TAG).any { it.msg.startsWith("snapshot saved") && it.msg.contains("of the original") })
            made(out)
            assertEquals(listOf(two, one), a.probe!!.origin!!.clips); at(0)
            tap(a.shutter); waitUntil { !a.snapshotting }; assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), ExportTest.probe, two.first)
            assertEquals("two joined: the original's date", ExportTest.probe.creationUs!! / 1000, FakeMediaStore.taken[out])
            turnWheel(-2); turnWheel(+6); assertTrue(a.timeline.perFrame); settle(); assertAllTilesExact(a); shot("08g_working_on_export")
            projects(); a.sheet!!.findViewById<View>(R.id.settings)!!.performClick(); assertEquals(SettingsActivity::class.java.name, org.robolectric.Shadows.shadowOf(a).nextStartedActivity.component!!.className)
        }
        settings()
    }

    /** Settings: the log, the lane, where the bytes are, the version. */
    private fun settings() {
        val exports = FakeMediaStore.files.values.filter { it.parent!!.endsWith("Download/crops") }
        ActivityScenario.launch(SettingsActivity::class.java).use { app -> app.onActivity { s ->
            fun idle() = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            fun waitUntil(cond: () -> Boolean) { val end = System.currentTimeMillis() + 30_000; while (!cond()) { check(System.currentTimeMillis() < end) { "timed out" }; idle(); Thread.sleep(20) } }
            val f = s.supportFragmentManager.findFragmentById(R.id.settings) as androidx.preference.PreferenceFragmentCompat
            fun pref(key: String) = f.findPreference<androidx.preference.Preference>(key)
            waitUntil { pref("downloads/Download/crops") != null }
            repeat(15) { idle(); Thread.sleep(20) }
            File("build/screens/10_settings.png").outputStream().use { s.window.decorView.drawToBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            fun summary(key: String) = pref(key)!!.summary.toString().also { println("$key: $it") }
            val size = android.text.format.Formatter.formatShortFileSize(s, exports.sumOf { it.length() })
            assertEquals("$size · 2 files · Exports", summary("downloads/Download/crops"))
            assertTrue(summary("memory/Thumbnails").matches(Regex("[1-9].* · [1-9]\\d* frames, up to 64 MB")))
            assertTrue(summary("phone/Free space").contains(" of ")); assertTrue(summary("folders/cache").contains("Android may clear it"))
            assertTrue("export scratch is gone", pref("folders/cache/export") == null)
            assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pref("app_info")!!.intent!!.action)
            f.findPreference<androidx.preference.ListPreference>(LANE_KEY)!!.let { p ->
                assertEquals(listOf("Events (above the background)", "Loudness area (EBU R128)", "Bars (peak level)", "Pencil line (peak level)"), p.entries.map { it.toString() })
            }
            assertEquals("Crops 0.18.0", pref("version")!!.title.toString()); assertTrue(pref("version")!!.intent!!.data.toString().endsWith("crops/CHANGELOG.md"))
            // The log: on the clipboard, and as a file.
            pref("log_copy")!!.performClick(); waitUntil { summary("log_copy").startsWith("Copied") }
            assertTrue(s.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.contains("probe: 142 frames"))
            pref("log_save")!!.performClick(); waitUntil { summary("log_save").startsWith("Saved") }
            FakeMediaStore.files.values.single { it.parent!!.endsWith("Download/crops/logs") }.let { assertTrue(it.name, Regex("crops_\\d{8}-\\d{6}\\.log").matches(it.name)); assertTrue(it.readText().contains("work: export SAVED")) }
        } }
    }

    private fun assertEquals(expected: Long, actual: Long, tolerance: Int) = assertTrue("expected $expected ±$tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)

    // ---- helpers ----

    /** A snapshot: lossless PNG of the exact frame, full size and upright, dated (EXIF and MediaStore) when it was filmed. */
    private fun assertSnapshot(png: File, p: Export.Probe, frame: Int) {
        val info = String(ExportTest.engine.run("ffprobe", listOf("-v", "error", "-show_entries", "stream=codec_name,width,height", "-of", "csv=p=0", png.path))).trim()
        assertEquals("png,1080,1920", info)
        // Bit for bit: the camera stood still, so neighbours look the same.
        fun pixels(vararg of: String) = ExportTest.engine.run("ffmpeg", listOf("-v", "error", *of, "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"))
        assertArrayEquals("frame $frame", pixels("-i", DesktopEngine.video, "-vf", "select=eq(n\\,$frame),scale=flags=accurate_rnd+full_chroma_int+full_chroma_inp,format=rgb24"), pixels("-i", png.path))
        // The camera stamps when recording stopped (20:05:49 UTC): it started one duration earlier, 20:05:44.267.
        val taken = p.creationUs!! - (p.pts.last() - p.pts.first() + Export.frameUs(p.pts)) + p.pts[frame]
        val exif = android.media.ExifInterface(png.path)
        val e = Taken.exif(taken, 60) // the camera's own UTC+1
        assertEquals(e.dateTime, exif.getAttribute(android.media.ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals(e.subSec, exif.getAttribute(android.media.ExifInterface.TAG_SUBSEC_TIME_ORIGINAL))
        assertEquals("+01:00", exif.getAttribute(android.media.ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
        assertEquals(taken / 1000, exif.dateTimeOriginal) // Android's own reading of it, back in UTC ms
        assertEquals(taken / 1000, FakeMediaStore.taken[png])
        println("snapshot ${png.name}: frame $frame, EXIF ${e.dateTime}.${e.subSec} ${e.offset}, ${png.length()} bytes")
    }

    /** Every tile on screen shows FFmpeg's exact frame for it, straight from memory. */
    private fun assertAllTilesExact(a: MainActivity) {
        for (i in 0 until a.strip.childCount) {
            val v = a.strip.getChildAt(i)
            val frame = a.timeline.firstFrame(a.strip.getChildAdapterPosition(v))
            val shown = (v.findViewById<android.widget.ImageView>(R.id.thumb).drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            assertTrue("tile for frame $frame shows its exact thumbnail (cached: ${a.thumbs!![frame] != null}, shown: $shown)",
                shown != null && shown === a.thumbs!![frame])
        }
    }

    private fun View.measureAndLayout() {
        measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        layout(left, top, right, bottom)
    }

    /** Turn the zoom wheel by [detents] with a finger: positive = finer (finger moves left). */
    private fun Phone.turnWheel(detents: Int) { // the ring stays where it is let go: add what Android's touch slop swallows
        val slop = 18 * d * Integer.signum(detents); val v = v<View>(R.id.zoom_wheel)
        finger(v, v.width / 2f, v.height / 2f, v.width / 2f - detents * a.resources.getDimensionPixelSize(R.dimen.wheel_step) - slop)
        pass(400) // the magnet, when it stopped next to a detent
    }

    /**
     * The audio lane is pinned to the video's time: scrolled a few pixels, every moment it draws keeps
     * its height (it only slides). Bars sampled at fixed screen columns failed this and jiggled.
     */
    private fun assertLanePinned(a: MainActivity) {
        a.strip.drawToBitmap()
        val before = a.lane.drawn.toMap()
        assertTrue("lane drawn (${before.size} points)", before.size > 20)
        for (dx in listOf(7, 13, -5)) {
            a.strip.scrollBy(dx, 0); a.strip.drawToBitmap()
            val after = a.lane.drawn.toMap()
            val common = before.keys.intersect(after.keys)
            assertTrue("scrolled $dx px: ${common.size} moments drawn both times", common.size > before.size / 2)
            common.forEach { ms -> assertTrue("y at $ms ms moved: ${before[ms]} -> ${after[ms]}", kotlin.math.abs(before.getValue(ms) - after.getValue(ms)) < 0.01f) }
        }
        a.strip.scrollBy(-15, 0)
        println("lane ${a.laneStyle()}: ${before.size} points pinned at ${a.timeline.levelLabel()} per tile")
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected ±$tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)
}
