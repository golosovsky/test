package dev.crops

import android.net.Uri
import android.view.View
import androidx.core.view.drawToBitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

/** Compressing from the real activity, by finger, and Settings: the log, the lane, where the bytes are, the version. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class CompressUiTest {
    @Before fun setUp() { assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available); ExportTest.setUp() }

    private val engine = DesktopEngine(DesktopEngine.ffDir)

    @Test fun compressCancelAndOpen() = Phone.open(engine = engine) {
        // Compress the whole video: start x265, cancel with the same button; then x264 to the end.
        assertEquals("Compress", text(R.id.save_title))
        engine.real = true; save("Small"); waitUntil { (Work.running?.stats?.frame ?: 0) > 0 } // FFmpeg's statistics, not an estimate
        pass(600); Thread.sleep(550); assertEquals("Tap to cancel", text(R.id.save_sub)); shot("08b_compressing")
        assertTrue(a.card.said(), Regex("Small: \\d+%").matches(a.card.said()))
        tap(R.id.save); waitUntil { Work.running == null }; assertEquals("nothing", a.card.said()); assertEquals("Cancelled", text(R.id.note_text))
        assertEquals("cancelled: nothing saved", 0, FakeMediaStore.files.values.count { it.parent!!.endsWith("Download/crops/compressed") })
        waitUntil { WorkService.title == null }; engine.real = false; save("Plays anywhere")
        val small = saved(SavedSession.COMPRESS)
        assertTrue(small.path, Regex(".*/Download/crops/compressed/${File(DesktopEngine.video).nameWithoutExtension}_compressed_\\d{8}-\\d{6}_h264q\\.mp4").matches(small.path))
        assertEquals(ExportTest.probe.pts.indices.toList(), ExportTest.identify(small.path).first)
        assertTrue("smaller: ${small.length()} bytes", small.length() < File(DesktopEngine.video).length() * 0.7)
        assertEquals("Plays anywhere: Saved · ${android.text.format.Formatter.formatShortFileSize(a, small.length())}", a.card.said())
        pass(JobCard.GONE_MS + 100); assertTrue("goes by itself", !shown(R.id.job))
        assertEquals("same creation time as the original", ExportTest.probe.creationUs, Export.parseProbe(ExportTest.engine.ffprobe(Export.probeStreamsArgs(small.path)), "0\n")?.creationUs)
        assertEquals(ExportTest.probe.creationUs!! / 1000, FakeMediaStore.taken[small])
        val clog = ShadowLog.getLogsForTag(TAG).joinToString("\n") { it.msg }
        listOf("compress: hevc (Small)", "work: trying MediaCodec", "work: cancelled", "work: compress CANCELLED", "work: compress SAVED").forEach { assertTrue("log has '$it'", clog.contains(it)) }

        // Open it: the whole app now works on the compressed video, and a photo there comes from the original, frame for frame.
        open(small)
        assertEquals(a.uri, a.player.currentMediaItem!!.localConfiguration!!.uri); assertEquals(small.nameWithoutExtension, text(R.id.project_name))
        assertEquals("a fresh start", 0, a.studio.clips.size); assertEquals(Origin.COMPRESS, a.probe!!.origin!!.kind)
        settle(); assertAllTilesExact(); at(63)
        tap(a.shutter); waitUntil { !a.snapshotting }
        assertSnapshot(FakeMediaStore.files.getValue(a.lastSnapshot!!), 63); assertEquals("Photo saved from the original", text(R.id.note_text))
        assertTrue(ShadowLog.getLogsForTag(TAG).any { it.msg.startsWith("snapshot: saved") && it.msg.contains("of the original") })
    }

    @Test fun settings() {
        Phone.open { settle(); held(); save("Original"); saved() }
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
            assertEquals("$size · 1 file · Exports", summary("downloads/Download/crops"))
            assertTrue(summary("memory/Thumbnails").matches(Regex("[1-9].* · [1-9]\\d* frames, up to 64 MB")))
            assertTrue(summary("phone/Free space").contains(" of ")); assertTrue(summary("folders/cache").contains("Android may clear it"))
            assertTrue("export scratch is gone", pref("folders/cache/export") == null)
            assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pref("app_info")!!.intent!!.action)
            f.findPreference<androidx.preference.ListPreference>(LANE_KEY)!!.let { p ->
                assertEquals(listOf("Events (above the background)", "Loudness area (EBU R128)", "Bars (peak level)", "Pencil line (peak level)"), p.entries.map { it.toString() })
            }
            assertEquals("Crops 0.21.1", pref("version")!!.title.toString()); assertTrue(pref("version")!!.intent!!.data.toString().endsWith("crops/CHANGELOG.md"))
            // The log: on the clipboard, and as a file.
            pref("log_copy")!!.performClick(); waitUntil { summary("log_copy").startsWith("Copied") }
            assertTrue(s.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.contains("probe: 142 frames"))
            pref("log_save")!!.performClick(); waitUntil { summary("log_save").startsWith("Saved") }
            FakeMediaStore.files.values.single { it.parent!!.endsWith("Download/crops/logs") }.let { assertTrue(it.name, Regex("crops_\\d{8}-\\d{6}\\.log").matches(it.name)); assertTrue(it.readText().contains("work: export SAVED")) }
        } }
    }

    /** Open what was made as [f]: the whole app works on it. */
    private fun Phone.open(f: File) { tap(R.id.made); a.tiles.pick(a.tiles.rows.first { it.file.name == f.name }.file.uri); a.sheet!!.findViewById<View>(R.id.sheet_quiet)!!.performClick(); waitUntil { a.probe != null && a.sessionId != null }; assertEquals(f, FakeMediaStore.files.getValue(a.uri!!)) }
}
