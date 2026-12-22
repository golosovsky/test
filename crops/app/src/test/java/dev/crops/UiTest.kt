package dev.crops

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The real activity on a Robolectric Android 16 runtime, sized like a Galaxy S25 FE. FFmpeg is the
 * desktop 9.1 binary (same command lines), and the strip's exact thumbnails come from it through the same
 * in-memory pipe code as on the phone. The test drags the
 * scrub strip with touch events, zooms, marks IN/OUT, multi-selects in pick order and exports, then
 * checks every frame of the exported file. Screenshots of each step go to app/build/screens/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class UiTest {

    private val screens = File("build/screens").apply { mkdirs() }

    @Before fun setUp() {
        assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
        ExportTest.setUp()
        Engine.instance = ExportTest.engine
        ShadowLog.stream = System.out // the app's Logcat lines appear in the test output
        MainActivity.liveLog = { ShadowLog.getLogs().joinToString("\n") { "${it.tag}: ${it.msg}" } } // no logcat binary on the JVM
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
    }

    /** Where the camera paused, one frame lasts a second: the IN mark there is still a line, in its clip's colour. */
    @Test fun theInMarkIsThinOnAFrameThatLastsASecond() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.fromFile(File(DesktopEngine.video)), ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        ActivityScenario.launch<MainActivity>(intent).onActivity { a ->
            waitUntil { a.probe != null }
            val p = a.probe!!
            a.probe = Export.Probe(LongArray(p.pts.size) { if (it <= 30) p.pts[it] else p.pts[it] + 1_020_000 }, p.shortSide, p.hwDecoder, p.hasAudio)
            a.timeline = Timeline(a.probe!!.pts); a.strip.adapter!!.notifyDataSetChanged()
            fun markAt(f: Int): Float {
                a.player.seekTo(Export.ms(a.probe!!.pts, f)); settle(a); a.mark()
                a.centerOn(f); settle(a); a.strip.drawToBitmap()
                assertEquals(f, a.session.pendingIn)
                return a.inDrawn!!.let { (l, r) ->
                    val b = a.strip.drawToBitmap()
                    assertEquals("the clip's own colour", Studio.color(a.session.nextId), b.getPixel(((l + r) / 2).toInt(), b.height / 3))
                    r - l
                }
            }
            val normal = markAt(10); a.mark()
            val held = markAt(30)
            shot(a, "05_in_on_held_frame")
            assertEquals("as thin as any other", normal, held, 0.01f)
            assertTrue("$held px", held <= 3 * a.resources.displayMetrics.density + 0.01f)
        }
    }

    @Test fun scrubMarkSelectExport() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.fromFile(File(DesktopEngine.video)),
            ApplicationProvider.getApplicationContext(), MainActivity::class.java)
        var settings: Intent? = null
        ActivityScenario.launch<MainActivity>(intent).onActivity { a ->
            waitUntil { a.probe != null }
            assertEquals("events by default", LANE_EVENTS, a.laneStyle())
            waitUntil { a.loudness != null } // the audio lane under the thumbnails: FFmpeg's EBU R128 meter
            settle(a); shot(a, "01_opened")
            assertLanePinned(a)

            // Settings › Timeline › Audio lane: the other looks draw the peaks, loaded on first use.
            fun lane(style: String) { androidx.preference.PreferenceManager.getDefaultSharedPreferences(a).edit().putString(LANE_KEY, style).commit(); a.applyLaneStyle() }
            lane(LANE_AREA)
            settle(a); shot(a, "01a_lane_area")
            assertLanePinned(a)
            lane(LANE_BARS)
            waitUntil { a.wave != null }
            settle(a); shot(a, "01b_lane_bars")
            assertLanePinned(a)
            lane(LANE_LINE)
            settle(a); shot(a, "01c_lane_line")
            assertLanePinned(a)
            lane(LANE_BARS); settle(a) // bars for the rest: the look that used to jiggle
            assertAllTilesExact(a)
            assertEquals(0, a.currentFrame())
            // The ruler: whole seconds at 1 s per tile, spaced so labels never crowd.
            a.strip.drawToBitmap()
            assertTrue("ruler ${a.ruler.drawn}", a.ruler.drawn.size >= 2 && a.ruler.drawn.all { Regex("\\d:\\d\\d").matches(it) } && "0:00" in a.ruler.drawn)
            assertEquals("🎬 " + java.io.File(DesktopEngine.video).name, a.findViewById<android.widget.TextView>(R.id.context_name).text.toString())
            assertEquals(DesktopEngine.video, a.findViewById<android.widget.TextView>(R.id.context_path).text.toString())

            // Turn the zoom wheel four detents (finger right to left): 1 s per tile down to single frames.
            turnWheel(a, +4)
            assertTrue("at ${a.timeline.levelLabel()}", a.timeline.perFrame)
            assertEquals(a.timeline.level, a.wheel.level)
            assertEquals("a click per detent", 4, a.wheel.felt["DETENT"])
            assertTrue("ridge ticks between detents: ${a.wheel.felt}", (a.wheel.felt["RIDGE"] ?: 0) >= 8)
            a.strip.drawToBitmap()
            assertTrue("frame ruler ${a.ruler.drawn}", a.ruler.drawn.isNotEmpty() && a.ruler.drawn.all { Regex("\\d:\\d\\d\\.\\d{3}").matches(it) })
            turnWheel(a, +3) // already at the finest: the ring stops (and thuds), the zoom stays
            assertTrue(a.timeline.perFrame); assertEquals("STOP", a.wheel.lastFeel)
            settle(a); assertAllTilesExact(a)
            settle(a); shot(a, "02_frame_zoom")
            assertLanePinned(a)

            // Scratch forward ~30 frames by dragging the strip left, like Gallery.
            val tile = a.resources.getDimensionPixelSize(R.dimen.tile_width)
            drag(a.strip, -30f * tile)
            val in1 = a.currentFrame()
            assertEquals("playhead and player agree", in1, a.frameUnderPlayhead())
            assertTrue("dragged ~30 frames, at $in1", in1 in 27..31)
            a.findViewById<View>(R.id.mark).performClick()
            settle(a); shot(a, "03_in_marked")

            // Scratch back and forth, ending ~15 frames later, then OUT.
            drag(a.strip, -20f * tile); drag(a.strip, +5f * tile)
            val out1 = a.currentFrame()
            assertEquals(in1 + 15, out1, 2)
            a.findViewById<View>(R.id.mark).performClick()
            assertEquals(Session.Clip(1, in1, out1), a.session.clips.single())
            settle(a); shot(a, "04_clip1")

            // Zoom out to 1 s per tile: clip #1 stays visible on the strip; make clip #2 around 3 s.
            turnWheel(a, -4)
            assertEquals(Timeline.DEFAULT_LEVEL, a.timeline.level)
            drag(a.strip, -1.6f * tile)
            val in2 = a.currentFrame()
            a.findViewById<View>(R.id.mark).performClick()
            drag(a.strip, -0.6f * tile)
            val out2 = a.currentFrame()
            a.findViewById<View>(R.id.mark).performClick()
            assertTrue("clip 2 after clip 1: $in2..$out2", in2 > out1 && out2 > in2)
            settle(a); shot(a, "05_two_clips_zoomed_out"); assertAllTilesExact(a)

            // Zoom moves continuously: a fraction of a notch changes the scale a little, around the same frame.
            fun edgeOf2() = a.strip.let { r -> r.getChildAt(0).let { v -> v.left - r.getChildAdapterPosition(v) * v.width } }
            val here = a.currentFrame(); val t0 = System.nanoTime(); var steps = 0; var origin = edgeOf2()
            for (k in 1..40) {
                a.zoomTo(Timeline.DEFAULT_LEVEL + k / 100f); a.strip.measureAndLayout(); steps++
                assertEquals(here, a.frameUnderPlayhead()!!, 1) // stays under the white line
                assertTrue("a small step, not a jump: $origin to ${edgeOf2()}", origin - edgeOf2() in -4..40); origin = edgeOf2()
            }
            println("zoom: %.2f ms per step".format((System.nanoTime() - t0) / 1e6 / steps))
            a.zoomTo(Timeline.DEFAULT_LEVEL.toFloat()); settle(a)

            // Long-press #2 (becomes ①), then tap #1 (②): export joins them in that order.
            val chips = a.findViewById<ChipGroup>(R.id.clips)
            (chips.getChildAt(1) as Chip).performLongClick()
            (chips.getChildAt(0) as Chip).performClick()
            assertEquals(listOf(2, 1), a.session.selection)
            assertTrue((chips.getChildAt(1) as Chip).text.startsWith("① #2"))
            assertTrue((chips.getChildAt(0) as Chip).text.startsWith("② #1"))
            val green = a.getColor(R.color.selected_container)
            for (i in 0..1) (chips.getChildAt(i) as Chip).let { assertEquals("selected chip is green", green, it.chipBackgroundColor!!.getColorForState(it.drawableState, 0)) }
            settle(a); shot(a, "06_multi_select")

            a.findViewById<View>(R.id.export).performClick()
            waitUntil(120_000) { !a.exporting }
            settle(a); shot(a, "07_exported")
            val out = FakeMediaStore.files.getValue(a.lastExport ?: error("export failed"))
            assertTrue(out.path, Regex(".*/Download/crops/${java.io.File(DesktopEngine.video).nameWithoutExtension}_\\d{8}-\\d{6}_c2-c1\\.mp4").matches(out.path))
            val (ids, _) = ExportTest.identify(out.path)
            assertEquals((in2..out2).toList() + (in1..out1).toList(), ids)
            ExportTest.assertNoGaps(out.path, ids.size)
            println("exported ${out.name}: frames $in2..$out2 then $in1..$out1 (${ids.size})")

            // Export the same selection again: a second, new file; the first one keeps its bytes.
            val firstBytes = out.readBytes().contentHashCode()
            a.findViewById<View>(R.id.export).performClick()
            waitUntil(120_000) { !a.exporting }
            val again = FakeMediaStore.files.getValue(a.lastExport ?: error("second export failed"))
            println("exported again: ${again.name}")
            assertTrue("new file ${again.name}", again != out && again.length() > 0)
            assertEquals(firstBytes, out.readBytes().contentHashCode())

            // The Logcat story a shared log would tell.
            val log = ShadowLog.getLogsForTag(TAG).joinToString("\n") { it.msg }
            listOf("Crops ", "startup: first frame drawn", "open ", "streams:", "probe: 142 frames", "export: trying MediaCodec", "export: trying libx264", "export saved")
                .forEach { assertTrue("log has '$it'", log.contains(it)) }

            // (i): full path and ffprobe's details of the source video.
            a.findViewById<View>(R.id.info).performClick()
            waitUntil { a.lastInfo != null }
            listOf(DesktopEngine.video, "hevc (Main)", "1920×1080", "rotation -90°").forEach { assertTrue(it, a.lastInfo!!.contains(it)) }
            settle()
            org.robolectric.shadows.ShadowDialog.getLatestDialog()!!.let { d ->
                File(screens, "07b_info.png").outputStream().use { d.window!!.decorView.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
                d.dismiss()
            }
            idle()

            // 📷 Snapshot of the frame under the playhead: a lossless PNG dated when that moment was filmed.
            val snapFrame = a.currentFrame()
            a.findViewById<View>(R.id.snapshot).performClick()
            waitUntil { !a.snapshotting }
            val snap = FakeMediaStore.files.getValue(a.lastSnapshot ?: error("snapshot failed"))
            assertTrue(snap.path, Regex(".*/Download/crops/snapshots/${java.io.File(DesktopEngine.video).nameWithoutExtension}_snapshot_\\d{8}-\\d{6}_f$snapFrame\\.png").matches(snap.path))
            assertSnapshot(snap, ExportTest.probe, snapFrame)

            // Everything made so far waits in Artifacts (badge on its tab): two crops and the snapshot.
            assertEquals(3, a.tabs.getBadge(R.id.tab_artifacts)!!.number)
            a.findViewById<View>(R.id.tab_artifacts).performClick(); idle()
            assertTrue(a.tabs.getBadge(R.id.tab_artifacts) == null)
            val rows = a.library.adapter as Library.Adapter
            assertEquals("three sections, newest first", listOf(a.getString(R.string.crops_section, 2), again.name, out.name,
                a.getString(R.string.compressed_section, 0), a.getString(R.string.no_compressed),
                a.getString(R.string.snapshots_section, 1), snap.name), rows.rows.map { it.title })
            assertTrue("real sizes, not MediaStore's 0 before its scan", rows.rows[1].details.contains(android.text.format.Formatter.formatShortFileSize(a, again.length())))
            val grid = a.library.layoutManager as androidx.recyclerview.widget.GridLayoutManager
            assertEquals("a snapshot is a big thumbnail, half the width", 1, grid.spanSizeLookup.getSpanSize(6))
            assertEquals(2, grid.spanSizeLookup.getSpanSize(1))
            assertEquals("the open video stays highlighted", Uri.fromFile(File(DesktopEngine.video)), rows.active)
            assertEquals("the player still shows the open video", Uri.fromFile(File(DesktopEngine.video)), a.player.currentMediaItem!!.localConfiguration!!.uri)
            settle(); shot(a, "08_artifacts")
            a.findViewById<View>(R.id.tab_crops).performClick(); idle()

            // Compress: presets for the open video; start x265, watch FFmpeg's own progress, cancel; then H.264 quick to the end.
            a.findViewById<View>(R.id.tab_compress).performClick(); idle()
            assertEquals(View.VISIBLE, a.compressList.visibility)
            fun card(id: String): CompressList.Card {
                val i = Compress.PRESETS.indexOfFirst { it.id == id }
                a.compressList.scrollToPosition(i); a.compressList.measure(View.MeasureSpec.makeMeasureSpec(a.compressList.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(a.compressList.height, View.MeasureSpec.EXACTLY))
                a.compressList.layout(a.compressList.left, a.compressList.top, a.compressList.right, a.compressList.bottom); idle()
                return a.compressList.findViewHolderForAdapterPosition(i)!! as CompressList.Card
            }
            assertTrue("the player keeps its space", a.findViewById<View>(R.id.player).height > a.compressList.height)
            card("hevc").itemView.performClick(); idle() // open: pros, cons, flags
            assertEquals(View.VISIBLE, card("hevc").flags.visibility)
            assertTrue(card("hevc").flags.text.contains("-c:v libx265 -preset fast -crf 24"))
            settle(); shot(a, "08b_compress")
            card("hevc").go.performClick()
            waitUntil { Regex("frame [1-9].* fps").containsMatchIn(a.presets.live.orEmpty()) } // FFmpeg's statistics, not an estimate
            println("compress progress: ${a.presets.live}")
            settle(); shot(a, "08c_compressing")
            assertEquals(a.getString(R.string.cancel), card("hevc").go.text.toString())
            assertTrue("other presets wait", !card("h264q").go.isEnabled)
            card("hevc").go.performClick()
            waitUntil(60_000) { a.compressing == null }
            assertEquals("cancelled: nothing saved", 0, FakeMediaStore.files.values.count { it.parent!!.endsWith("Download/crops/compressed") })
            card("h264q").go.performClick()
            waitUntil(120_000) { a.compressing == null }
            val small = FakeMediaStore.files.getValue(a.lastCompressed ?: error("compress failed"))
            assertTrue(small.path, Regex(".*/Download/crops/compressed/${java.io.File(DesktopEngine.video).nameWithoutExtension}_compressed_\\d{8}-\\d{6}_h264q\\.mp4").matches(small.path))
            assertEquals(ExportTest.probe.pts.indices.toList(), ExportTest.identify(small.path).first)
            assertTrue("smaller: ${small.length()} bytes", small.length() < File(DesktopEngine.video).length() * 0.7)
            val saved = a.findViewById<android.widget.TextView>(R.id.status).text.toString()
            assertTrue(saved, Regex("Saved ${Regex.escape(small.name)}: .+ → .+ \\(\\d+%\\) in .+").matches(saved) && !saved.contains("?"))
            assertEquals("header + the new file", listOf(a.getString(R.string.compressed_videos), small.name), a.presets.rows.map { it.title })
            assertEquals("same creation time as the original", ExportTest.probe.creationUs, Export.parseProbe(ExportTest.engine.ffprobe(Export.probeStreamsArgs(small.path)), "0\n")?.creationUs)
            assertEquals(ExportTest.probe.creationUs!! / 1000, FakeMediaStore.taken[small])
            a.compressList.scrollToPosition(0); idle()
            settle(); shot(a, "08d_compressed")
            val clog = ShadowLog.getLogsForTag(TAG).joinToString("\n") { it.msg }
            // Artifacts lists it too (badge until visited). Tap it: the whole app now works on the compressed video.
            assertEquals(1, a.tabs.getBadge(R.id.tab_artifacts)!!.number)
            a.findViewById<View>(R.id.tab_artifacts).performClick(); idle()
            assertEquals(listOf(a.getString(R.string.compressed_section, 1), small.name), rows.rows.drop(3).take(2).map { it.title })
            settle(); shot(a, "08e_artifacts_compressed")
            val smallUri = FakeMediaStore.files.entries.first { it.value == small }.key
            a.library.findViewHolderForAdapterPosition(4)!!.itemView.performClick()
            waitUntil { a.probe != null }
            assertEquals(R.id.tab_crops, a.tab); assertEquals(smallUri, a.uri)
            assertEquals(smallUri, a.player.currentMediaItem!!.localConfiguration!!.uri)
            assertEquals("🎬 ${small.name}", a.findViewById<android.widget.TextView>(R.id.context_name).text.toString())
            assertEquals(small.path, a.findViewById<android.widget.TextView>(R.id.context_path).text.toString())
            assertEquals("a fresh start: no marks", 0, a.session.clips.size)
            assertEquals(Origin.COMPRESS, a.probe!!.origin!!.kind)
            settle(a); shot(a, "08f_working_on_compressed")
            assertAllTilesExact(a)
            // A snapshot here comes from the original, frame for frame (the compressed video is 1:1).
            drag(a.strip, -2.3f * a.resources.getDimensionPixelSize(R.dimen.tile_width))
            val f2 = a.currentFrame()
            a.findViewById<View>(R.id.snapshot).performClick()
            waitUntil { !a.snapshotting }
            assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), ExportTest.probe, f2)
            assertTrue(ShadowLog.getLogsForTag(TAG).any { it.msg.startsWith("snapshot saved") && it.msg.contains("of the original") })

            // Now work on the first export (clips #2 then #1): its strip, and a snapshot that maps back to clip #2's frames.
            a.findViewById<View>(R.id.tab_artifacts).performClick(); idle()
            a.library.findViewHolderForAdapterPosition(2)!!.itemView.performClick()
            waitUntil { a.probe != null }
            assertEquals(ids.size, a.probe!!.pts.size)
            assertEquals(listOf(in2..out2, in1..out1), a.probe!!.origin!!.clips)
            a.findViewById<View>(R.id.snapshot).performClick() // at its frame 0 = the original's frame in2
            waitUntil { !a.snapshotting }
            assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), ExportTest.probe, in2)
            assertEquals("one clip: the export's own date is its first frame's; two joined: the original's", ExportTest.probe.creationUs!! / 1000, FakeMediaStore.taken[out])
            turnWheel(a, -2); turnWheel(a, +6) // zoom out and in on the artifact too
            assertTrue(a.timeline.perFrame)
            settle(a); assertAllTilesExact(a); shot(a, "08g_working_on_export")
            listOf("compress hevc (HEVC balanced)", "compress: trying MediaCodec decoding", "compress: cancel requested", "compress hevc CANCELLED", "compress h264q saved")
                .forEach { assertTrue("log has '$it'", clog.contains(it)) }

            // Logs: copy the live log, save it as a file, copy the file.
            a.findViewById<View>(R.id.tab_logs).performClick(); idle()
            val clipboard = a.getSystemService(android.content.ClipboardManager::class.java)
            fun clip() = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
            assertEquals(2, rows.itemCount) // live log + "save as a file"
            a.library.findViewHolderForAdapterPosition(0)!!.itemView.performClick()
            waitUntil { clip().contains("probe: 142 frames") }
            a.library.findViewHolderForAdapterPosition(1)!!.itemView.performClick()
            waitUntil { rows.itemCount == 3 }
            assertTrue(rows.rows[2].title, Regex("crops_\\d{8}-\\d{6}\\.log").matches(rows.rows[2].title))
            assertTrue("saved log shows its size: ${rows.rows[2].details}", !rows.rows[2].details.startsWith("0 B"))
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", ""))
            a.library.findViewHolderForAdapterPosition(2)!!.itemView.performClick()
            waitUntil { clip().contains("export saved") }
            settle(); shot(a, "09_logs")

            // Back to Crops: still the export, at the frame where we left it.
            val editorFrame = a.currentFrame()
            a.findViewById<View>(R.id.tab_crops).performClick(); idle()
            assertEquals(a.uri, a.player.currentMediaItem!!.localConfiguration!!.uri)
            assertEquals(editorFrame, a.currentFrame())

            a.findViewById<View>(R.id.settings).performClick()
            settings = shadowOf(a).nextStartedActivity
        }

        // Settings > Storage, opened from the gear button while the video is still open.
        val exports = FakeMediaStore.files.values.filter { it.parent!!.endsWith("Download/crops") }
        assertEquals(2, exports.size)
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(ApplicationProvider.getApplicationContext()).edit().remove(LANE_KEY).commit()
        ActivityScenario.launch<SettingsActivity>(settings!!).onActivity { s ->
            val f = s.supportFragmentManager.findFragmentById(R.id.settings) as androidx.preference.PreferenceFragmentCompat
            waitUntil { f.findPreference<androidx.preference.Preference>("downloads/Download/crops") != null }
            settle(); shot(s, "10_storage")
            fun summary(key: String) = f.findPreference<androidx.preference.Preference>(key)!!.summary.toString().also { println("$key: $it") }
            val size = android.text.format.Formatter.formatShortFileSize(s, exports.sumOf { it.length() })
            assertEquals("$size · 2 files · Exports", summary("downloads/Download/crops"))
            assertTrue(summary("downloads/Download/crops/logs").contains("1 file · Saved logs"))
            assertTrue(summary("memory/Thumbnails").matches(Regex("[1-9].* · [1-9]\\d* frames, up to 64 MB")))
            assertTrue(summary("phone/Free space").contains(" of "))
            assertTrue(summary("folders/cache").contains("Android may clear it"))
            assertTrue("export scratch is gone", f.findPreference<androidx.preference.Preference>("folders/cache/export") == null)
            assertTrue(f.findPreference<androidx.preference.Preference>("app_info")!!.intent!!.action == android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            f.findPreference<androidx.preference.ListPreference>(LANE_KEY)!!.let { p ->
                assertEquals(LANE_EVENTS, p.value); assertEquals("Events (above the background)", p.summary.toString())
                assertEquals(listOf("Events (above the background)", "Loudness area (EBU R128)", "Bars (peak level)", "Pencil line (peak level)"), p.entries.map { it.toString() })
            }
            assertEquals("Crops 0.15.0", f.findPreference<androidx.preference.Preference>("version")!!.title.toString())
            assertTrue(f.findPreference<androidx.preference.Preference>("version")!!.intent!!.data.toString().endsWith("crops/CHANGELOG.md"))
        }
    }

    // ---- helpers ----

    /** A snapshot: lossless PNG of the exact frame, full size and upright, dated (EXIF and MediaStore) when it was filmed. */
    private fun assertSnapshot(png: File, p: Export.Probe, frame: Int) {
        val info = String(ExportTest.engine.run("ffprobe", listOf("-v", "error", "-show_entries", "stream=codec_name,width,height", "-of", "csv=p=0", png.path))).trim()
        assertEquals("png,1080,1920", info)
        assertEquals("frame $frame", listOf(frame), ExportTest.identify(ExportTest.gray(png.path), ExportTest.gray(DesktopEngine.video)).first)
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
    private fun turnWheel(a: MainActivity, detents: Int) { // the ring stays where it is let go: add what Android's touch slop swallows
        val slop = 18 * a.resources.displayMetrics.density * Integer.signum(detents)
        drag(a.findViewById(R.id.zoom_wheel), -detents * a.resources.getDimensionPixelSize(R.dimen.wheel_step) - slop, clock = true)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400)) // the magnet, when it stopped next to a detent
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun waitUntil(timeoutMs: Long = 30_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            idle(); Thread.sleep(20)
        }
        idle()
    }

    /** Let async work (FFmpeg thumbnails, player) land before a screenshot. */
    private fun settle(a: MainActivity? = null) {
        repeat(15) { idle(); Thread.sleep(20) }
        if (a != null) waitUntil(60_000) { a.thumbs?.busy != true }
    }

    /** A slow finger drag (no fling): negative dx = finger moves left = later frames. */
    private fun drag(v: View, dx: Float, clock: Boolean = false) {
        val y = v.height / 2f; val x0 = v.width / 2f
        val down = SystemClock.uptimeMillis(); var t = down
        v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_DOWN, x0, y, 0))
        val steps = 40
        for (i in 1..steps) {
            t += 200
            v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_MOVE, x0 + dx * i / steps, y, 0))
            if (clock) shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) else idle() // the wheel's haptics pace themselves by the clock
        }
        t += 1000
        v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_MOVE, x0 + dx, y, 0))
        v.dispatchTouchEvent(MotionEvent.obtain(down, t, MotionEvent.ACTION_UP, x0 + dx, y, 0))
        idle()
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
        a.strip.scrollBy(-15, 0); idle()
        println("lane ${a.laneStyle()}: ${before.size} points pinned at ${a.timeline.levelLabel()} per tile")
    }

    private fun shot(a: android.app.Activity, name: String) {
        File(screens, "$name.png").outputStream().use { a.window.decorView.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun assertEquals(expected: Int, actual: Int, tolerance: Int) =
        assertTrue("expected $expected ±$tolerance, got $actual", kotlin.math.abs(expected - actual) <= tolerance)
}
