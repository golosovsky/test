package dev.crops

import android.net.Uri
import android.os.Looper
import android.provider.MediaStore
import androidx.preference.MultiSelectListPreference
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

/** Export, then compress: two files, two stages. Whatever stops one of them, what is saved stays and Try again does only the rest. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class WorkTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val store get() = Sessions.of(context)
    private val EXPORT = SavedSession.EXPORT; private val COMPRESS = SavedSession.COMPRESS

    /** Desktop FFmpeg, told to fail or to be cancelled at one of the stages. */
    private inner class Wrapped(private val ff: DesktopEngine) : Engine by ff {
        /** The stage to spoil, and how. */
        var spoil: String? = null; var how: () -> Unit = {}
        val runs = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit): Boolean {
            if (args.none { "/work/" in it }) return ff.ffmpegStats(args, onStats) // the strip's pictures, a mix
            val stage = if (args.any { it == "0:v:0" } && args.any { it == "0:a:0" }) COMPRESS else EXPORT
            runs += stage
            if (spoil == stage) how()
            return ff.ffmpegStats(if (spoil == stage && Work.running != null && broken) listOf("-no_such_option", "1") + args else args, onStats)
        }
        override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit) = ffmpegStats(args) { onProgressMs(it.timeMs) }
        var broken = false
        fun mend() { spoil = null; how = {}; broken = false; runs.clear() }
        fun stages() = runs.distinct()
    }
    private lateinit var engine: Wrapped

    @Before fun setUp() {
        assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
        ExportTest.setUp()
        engine = Wrapped(DesktopEngine(DesktopEngine.ffDir)); Engine.instance = engine
        ShadowLog.stream = System.out
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
        source = Work.Source(Uri.fromFile(File(DesktopEngine.video)), DesktopEngine.video, "clip", ExportTest.probe)
        store.save(SavedSession("p", 1, source.uri.toString(), "clip.mp4", source.path, source.probe.pts.size, source.probe.pts.last(), emptyList(), nextId = 1))
    }
    @After fun tearDown() { assertTrue("half files: ${FakeMediaStore.pending}", FakeMediaStore.pending.isEmpty()) }
    private lateinit var source: Work.Source

    private val clips = listOf(Session.Clip(2, 40, 44), Session.Clip(1, 10, 19))
    private val frames = (40..44) + (10..19)
    private fun job(vararg stages: String = arrayOf(EXPORT, COMPRESS)) = SavedSession.Job("j", 1, "h264q", if (EXPORT in stages) clips else emptyList(), stages = stages.map { SavedSession.Stage(it) })
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun waitUntil(cond: () -> Boolean) { val end = System.currentTimeMillis() + 60_000; while (!cond()) { check(System.currentTimeMillis() < end) { "timed out" }; idle(); Thread.sleep(10) }; idle() }
    /** Do [job] to its end; what the project then remembers of it. */
    private fun run(job: SavedSession.Job, from: Work.Source? = source): SavedSession.Job {
        assertTrue(Work.start(context, "p", job, from)); waitUntil { WorkService.title == null }
        assertNull(Sessions.live); Sessions.io.submit {}.get()
        waitUntil { File(context.cacheDir, "work").list().isNullOrEmpty() } // a cancelled FFmpeg may still be stopping
        return store.load("p")!!.jobs.last()
    }
    private fun states(j: SavedSession.Job) = j.stages.map { it.state }
    private fun file(s: SavedSession.Stage) = FakeMediaStore.files.getValue(Uri.parse(s.file))
    private fun probe(f: File) = Export.probe { f.path }!!

    @Test fun anExportThenASmallerFileOfIt() {
        val seen = mutableListOf<Pair<String, Int>>()
        Work.listener = { seen += it.stage.what to it.percent }
        val j = try { run(job()) } finally { Work.listener = null }
        assertEquals(listOf(SavedSession.State.SAVED, SavedSession.State.SAVED), states(j))
        val (big, small) = j.stages.map(::file)
        assertTrue(big.path, big.parent!!.endsWith("Download/crops")); assertTrue(small.path, small.path.endsWith("_h264q.mp4") && small.parent!!.endsWith("Download/crops/compressed"))
        assertTrue("named after the export", small.name.startsWith(big.nameWithoutExtension + "_compressed_"))
        for (f in listOf(big, small)) assertEquals(frames, ExportTest.identify(f.path).first)
        assertEquals(listOf(big.length(), small.length()), j.stages.map { it.bytes })
        // A photo of the small file must come from the camera's own: it names the original's frames, not the export's.
        val (b, s) = listOf(big, small).map(::probe)
        assertEquals(source.uri.toString(), s.origin!!.source); assertEquals(b.origin, s.origin); assertEquals(b.creationUs, s.creationUs); assertEquals(-90, s.rotation)
        assertEquals("progress per stage, in order", listOf(EXPORT, COMPRESS), seen.map { it.first }.distinct())
        for (stage in listOf(EXPORT, COMPRESS)) seen.filter { it.first == stage }.map { it.second }.dropLast(1).let { assertEquals(it.sorted(), it) }
    }

    @Test fun compressFailsTheExportStaysAndOnlyCompressRunsAgain() {
        engine.spoil = COMPRESS; engine.broken = true
        val failed = run(job())
        assertEquals(listOf(SavedSession.State.SAVED, SavedSession.State.FAILED), states(failed)); assertTrue(failed.at.error!!, failed.at.error!!.contains("no_such_option"))
        assertTrue(Work.state!!.message!!, Work.state!!.message!!.contains(context.getString(R.string.compress_failed_export_saved)))
        assertEquals(frames, ExportTest.identify(file(failed.stages[0]).path).first)
        engine.mend()
        val again = run(failed, from = null) // the original isn't needed any more
        assertEquals(listOf(SavedSession.State.SAVED, SavedSession.State.SAVED), states(again)); assertEquals(listOf(COMPRESS), engine.stages())
        assertEquals("the export is the same file", failed.stages[0], again.stages[0])
        assertEquals(frames, ExportTest.identify(file(again.stages[1]).path).first)
    }

    @Test fun exportFailsCompressNeverStarts() {
        engine.spoil = EXPORT; engine.broken = true
        val n = FakeMediaStore.files.size
        val failed = run(job())
        assertEquals(listOf(SavedSession.State.FAILED, SavedSession.State.WAITING), states(failed)); assertEquals(listOf(EXPORT), engine.stages())
        assertEquals("nothing saved", n, FakeMediaStore.files.size)
        engine.mend()
        assertEquals(listOf(SavedSession.State.SAVED, SavedSession.State.SAVED), states(run(failed))); assertEquals(listOf(EXPORT, COMPRESS), engine.stages())
    }

    @Test fun cancelStopsTheRunningStageAndKeepsWhatIsSaved() {
        engine.spoil = COMPRESS; engine.how = { Work.cancel() }
        val second = run(job())
        assertEquals(listOf(SavedSession.State.SAVED, SavedSession.State.CANCELLED), states(second)); assertTrue(file(second.stages[0]).length() > 0)
        engine.mend(); engine.spoil = EXPORT; engine.how = { Work.cancel() }
        val n = FakeMediaStore.files.size
        assertEquals(listOf(SavedSession.State.CANCELLED, SavedSession.State.WAITING), states(run(job()))); assertEquals("nothing saved", n, FakeMediaStore.files.size)
        assertEquals("and software isn't tried after a cancel", 1, engine.runs.size)
    }

    /** Cancel is over at once, though FFmpeg takes seconds to let go of x265. */
    @Test fun cancelStopsFfmpegItself() {
        assertTrue(Work.start(context, "p", job(COMPRESS).copy(preset = "hevc"), source))
        waitUntil { (Work.running?.stats?.frame ?: 0) > 0 }
        val t = System.nanoTime(); Work.cancel(); waitUntil { WorkService.title == null }
        val ms = (System.nanoTime() - t) / 1_000_000; println("cancelled in $ms ms")
        // The next one can start right away, while the old FFmpeg is still stopping. It takes nothing of it away.
        assertEquals(listOf(SavedSession.State.SAVED), states(run(job(COMPRESS).copy(id = "next"))))
        assertEquals(SavedSession.State.CANCELLED, store.load("p")!!.jobs.first().at.state); assertTrue("$ms ms", ms < 300)
    }

    @Test fun oneThingAtATimeAndTheWholeVideoHasOneStage() {
        assertTrue(Work.start(context, "p", job(COMPRESS), source))
        assertFalse(Work.start(context, "p", job().copy(id = "k"), source))
        waitUntil { WorkService.title == null }
        val j = store.load("p")!!.jobs.single()
        assertEquals(listOf(SavedSession.State.SAVED), states(j)); assertEquals(listOf(COMPRESS), engine.stages())
        val small = file(j.at); assertEquals(source.probe.pts.size, probe(small).pts.size); assertEquals(Origin.COMPRESS, probe(small).origin!!.kind)
    }

    /** From the app: hold Export for the presets; the app killed in stage 2, and the export deleted, and the video gone. */
    @Test fun holdExportForAPresetAndTryAgainAfterTheAppWasKilled() {
        ActivityScenario.launch<MainActivity>(android.content.Intent(android.content.Intent.ACTION_VIEW, source.uri, context, MainActivity::class.java)).use { app -> app.onActivity { a ->
            waitUntil { a.probe != null }
            for (f in listOf(10, 19)) { a.player.seekTo(Export.ms(a.probe!!.pts, f)); waitUntil { a.currentFrame() == f }; a.mark() }
            val id = a.sessionId!!; a.session.tap(1)
            assertTrue(a.findViewById<android.view.View>(R.id.export).performLongClick())
            val menu = a.saveMenu!!.menu
            assertEquals(listOf("Original") + Compress.on(a).map { "Original, then ${it.name}" }, (0 until menu.size()).map { menu.getItem(it).title.toString() }); assertEquals(5, menu.size())
            menu.performIdentifierAction(menu.getItem(0).itemId, 0) // ids are all 0: the first one, the original
            waitUntil { WorkService.title == null }
            assertEquals(listOf(EXPORT), store.load(id)!!.jobs.single().stages.map { it.what }); assertEquals(1, a.tabs.getBadge(R.id.tab_artifacts)!!.number)
            a.export(Compress.preset("h264q")); waitUntil { WorkService.title == null }
            assertEquals("both files are news", 3, a.tabs.getBadge(R.id.tab_artifacts)!!.number)
            assertEquals("Export", a.findViewById<android.widget.TextView>(R.id.export).text.toString())

            // Killed while compressing.
            val done = store.load(id)!!.jobs.last()
            val cut = done.with(SavedSession.Stage(COMPRESS, SavedSession.State.RUNNING))
            Sessions.io.submit { store.began(id, cut); Sessions.live = null }.get()
            fun projects() { a.findViewById<android.view.View>(R.id.tab_crops).performClick(); a.findViewById<android.view.View>(R.id.tab_sessions).performClick(); idle(); Sessions.io.submit {}.get(); idle() }
            projects(); engine.runs.clear()
            assertEquals("↻ Try again: compress, Plays anywhere", a.rows.rows[1].title); assertTrue(a.rows.rows[1].details.startsWith("Cut short"))
            a.rows.rows[1].onClick!!(); waitUntil { WorkService.title == null }
            assertEquals(listOf(COMPRESS), engine.stages()); assertEquals(SavedSession.State.SAVED, store.load(id)!!.jobs.last().state(null))

            // The same, but the export was deleted since: both again.
            Sessions.io.submit { store.record(id, cut) }.get(); file(cut.stages[0]).delete()
            projects(); engine.runs.clear(); a.rows.rows[1].onClick!!(); waitUntil { WorkService.title == null }
            assertEquals(listOf(EXPORT, COMPRESS), engine.stages()); assertEquals(SavedSession.State.SAVED, store.load(id)!!.jobs.last().state(null))
        } }
    }

    @Test fun settingsKeepAtMostFourPresetsOn() {
        ActivityScenario.launch(SettingsActivity::class.java).use { app -> app.onActivity { a ->
            idle()
            val p = (a.supportFragmentManager.fragments.first() as StorageFragment).findPreference<MultiSelectListPreference>(Compress.KEY)!!
            assertEquals(Compress.DEFAULT, p.values); assertEquals(Compress.PRESETS.size, p.entries.size)
            assertFalse("a fifth is refused", p.callChangeListener(Compress.DEFAULT + "yt1080"))
            assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("4"))
            assertTrue(p.callChangeListener(setOf("yt1080")))
        } }
        PreferenceManager.getDefaultSharedPreferences(context).edit().putStringSet(Compress.KEY, setOf("yt1080")).commit()
        assertEquals(listOf("yt1080"), Compress.on(context).map { it.id })
    }
}
