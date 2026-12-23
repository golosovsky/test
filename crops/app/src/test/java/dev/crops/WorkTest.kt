package dev.crops

import android.net.Uri
import android.os.Looper
import android.view.View
import android.provider.MediaStore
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
    private inner class Wrapped(val ff: DesktopEngine) : Engine by ff {
        /** The stage to spoil, and how. */
        var spoil: String? = null; var how: () -> Unit = {}
        val runs = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit): Boolean {
            if (args.none { "/work/" in it }) return ff.ffmpegStats(args, onStats) // the strip's pictures, a mix
            if (losing && "-ndk_codec" in args) { // a phone whose decoder swallows some frames and says nothing
                val i = args.indexOf("-ndk_codec")
                return ff.ffmpegStats(args.subList(0, i - 2) + args.subList(i + 2, args.size - 1) + listOf("-frames:v", "7", args.last()), onStats)
            }
            val stage = if (args.any { it == "0:v:0" } && args.any { it == "0:a:0" }) COMPRESS else EXPORT
            runs += stage
            if (spoil == stage) how()
            return ff.ffmpegStats(if (spoil == stage && Work.running != null && broken) listOf("-no_such_option", "1") + args else args, onStats)
        }
        override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit) = ffmpegStats(args) { onProgressMs(it.timeMs) }
        var broken = false
        var losing = false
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
    @After fun tearDown() { assertTrue("half files: ${FakeMediaStore.pending}", FakeMediaStore.pending.isEmpty()); Dates.assertAll() }
    private lateinit var source: Work.Source

    private val clips = listOf(Clip(2, 40, 44), Clip(1, 10, 19))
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
    /** The work is over, and written down: the project's file is written behind it, on its own thread. */
    private fun Phone.ended() { waitUntil { WorkService.title == null }; Sessions.io.submit {}.get() }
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

    /** The phone lost 4 of 521 frames of an H.264 file in its own decoder: nothing with frames missing is saved. */
    @Test fun framesLostInThePhonesDecoderAreNoticed() {
        engine.losing = true
        val j = run(SavedSession.Job("j", 1, "h264q", stages = listOf(SavedSession.Stage(COMPRESS))))
        assertEquals(listOf(SavedSession.State.SAVED), states(j)); assertEquals(source.probe.pts.indices.toList(), ExportTest.identify(file(j.stages[0]).path).first)
        assertTrue(ShadowLog.getLogsForTag(TAG).any { it.msg.contains("7 of ${source.probe.pts.size} frames came through MediaCodec") })
        val export = probe(file(run(job()).stages[0]))
        assertTrue("an export knows itself", export.export); assertTrue("its H.264 isn't given to that decoder", export.decoder.isEmpty())
        assertEquals("This file is YouTube-ready", Compress.preset("yt1080").refused(export, false)); assertNull(Compress.preset("yt1080").refused(source.probe, false))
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
        engine.ff.real = true
        assertTrue(Work.start(context, "p", job(COMPRESS).copy(preset = "hevc"), source))
        waitUntil { (Work.running?.stats?.frame ?: 0) > 0 }
        val t = System.nanoTime(); Work.cancel(); waitUntil { WorkService.title == null }
        val ms = (System.nanoTime() - t) / 1_000_000; println("cancelled in $ms ms")
        engine.ff.real = false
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

    /** From the app: Save offers the presets; the app killed in stage 2, and the export deleted, and the video gone. */
    @Test fun saveWithAPresetAndTryAgainAfterTheAppWasKilled() {
        ActivityScenario.launch<MainActivity>(android.content.Intent(android.content.Intent.ACTION_VIEW, source.uri, context, MainActivity::class.java)).use { app -> app.onActivity { a -> Phone.on(a) {
            waitUntil { a.probe != null }
            cut(10, 19)
            val id = a.sessionId!!
            save("Original") { assertEquals("from the thumb up, smaller and smaller", listOf("Original", "Fast", "Plays anywhere", "Small", "Smallest"), a.ways.ways.map { it.name }) }
            ended()
            assertEquals(listOf(EXPORT), store.load(id)!!.jobs.single().stages.map { it.what }); assertEquals("Save", text(R.id.save_title)); assertTrue(shown(R.id.job_share))
            a.save(Compress.preset("h264q")); ended()
            a.showMade(); assertEquals("both files are there", 3, a.tiles.rows.count { !it.photo }); a.closeSheet()

            // Killed while compressing.
            val done = store.load(id)!!.jobs.last()
            val cut = done.with(SavedSession.Stage(COMPRESS, SavedSession.State.RUNNING))
            Sessions.io.submit { store.began(id, cut); Sessions.live = null }.get()
            projects(); engine.runs.clear()
            assertEquals("Open now · Plays anywhere was cut short, export saved", a.rows.rows[0].details); settle(); shotSheet("25b_projects_try_again")
            a.rows.rows[0].retry!!(); ended()
            assertEquals(listOf(COMPRESS), engine.stages()); assertEquals(SavedSession.State.SAVED, store.load(id)!!.jobs.last().state(null))

            // The same, but the export was deleted since: both again.
            Sessions.io.submit { store.record(id, cut) }.get(); file(cut.stages[0]).delete()
            projects(); engine.runs.clear(); a.rows.rows[0].retry!!(); ended()
            assertEquals(listOf(EXPORT, COMPRESS), engine.stages()); assertEquals(SavedSession.State.SAVED, store.load(id)!!.jobs.last().state(null))
        } } }
    }

    /** The menu by finger, and the card when the second file fails. */
    @Test fun theMenuAndTheCard() {
        ActivityScenario.launch<MainActivity>(android.content.Intent(android.content.Intent.ACTION_VIEW, source.uri, context, MainActivity::class.java)).use { app -> app.onActivity { a -> Phone.on(a) {
            waitUntil { a.probe != null }; settle()
            val b = v<View>(R.id.save); val x = b.width / 2f; val y = b.height / 2f
            // Nothing cut: the presets alone, biggest first, for the whole video. A tap leaves the menu open.
            tap(b); pass(100); assertTrue(a.ways.isShown); assertEquals("faded in", 1f, a.ways.alpha); assertEquals(listOf("Fast", "Plays anywhere", "Small", "Smallest"), a.ways.ways.map { it.name }); shot("21_compress_menu")
            assertEquals(File(source.path!!).length() * 0.35, a.ways.ways[1].bytes!!.toDouble(), 2.0)
            tap(a.ways, 5f, 5f); assertFalse("a tap beside it closes it", a.ways.isShown); assertNull(Work.running)
            tap(b); a.onBackPressedDispatcher.onBackPressed(); assertFalse("so does Back", a.ways.isShown)

            // Up and back down again: nothing chosen, still open to tap in.
            cut(10, 19); val ticks = a.haptics.felt["CHOICE"] ?: 0
            finger(b, x, y, x, y - 100 * d, up = false); assertEquals(1, a.ways.hot); assertEquals("two choices felt", ticks + 2, a.haptics.felt["CHOICE"]); shot("20_save_menu")
            finger(b, x, y, x, y - 1); assertTrue(a.ways.isShown); assertEquals(-1, a.ways.hot); assertNull(Work.running)
            tap(b); a.ways.close()

            // The second file fails: the first one is saved, and Try Again makes only the other.
            engine.spoil = COMPRESS; engine.broken = true
            save("Plays anywhere"); pass(50); assertTrue(a.card.said(), a.card.said().startsWith("1  Export: ")); shot("22_two_stages")
            waitUntil { WorkService.title == null }; idle()
            val export = store.load(a.sessionId!!)!!.jobs.last().stages[0]
            val size = android.text.format.Formatter.formatShortFileSize(a, export.bytes!!)
            assertEquals("1  Export: Saved · $size; 2  Plays anywhere: Failed; ${a.getString(R.string.compress_failed_export_saved)}", a.card.said().substringBefore("; Close")); shot("23_failed")
            pass(JobCard.GONE_MS * 2); assertTrue("a failure stays until it is read", a.card.isShown)
            assertEquals("FAILED", a.haptics.last); engine.mend(); tap(R.id.job_retry); waitUntil { WorkService.title == null }; idle()
            assertEquals(listOf(COMPRESS), engine.stages()); assertTrue(a.card.said(), a.card.said().contains("2  Plays anywhere: Saved · ")); assertTrue(shown(R.id.job_share)); shot("24_both_saved")
            assertEquals(export, store.load(a.sessionId!!)!!.jobs.last().stages[0])
            tap(R.id.job_close); assertFalse(a.card.isShown)

            // Cancelled in the second stage: the export is kept, and it says so.
            engine.spoil = COMPRESS; engine.how = { Work.cancel() }
            save("Plays anywhere"); waitUntil { WorkService.title == null }; idle()
            assertEquals("Cancelled · export kept", text(R.id.note_text)); assertFalse(a.card.isShown)

            // No preset on: a way to Settings.
            PreferenceManager.getDefaultSharedPreferences(context).edit().putStringSet(Compress.KEY, emptySet()).commit()
            save("Original") { assertEquals(listOf("Original", "Pick presets"), a.ways.ways.map { it.name }) }; waitUntil { WorkService.title == null }
        } } }
    }

    @Test fun settingsKeepAtMostFourPresetsOn() {
        ActivityScenario.launch(SettingsActivity::class.java).use { app -> app.onActivity { a ->
            idle()
            val f = a.supportFragmentManager.fragments.first() as StorageFragment
            fun box(id: String) = f.findPreference<androidx.preference.CheckBoxPreference>("preset/$id")!!
            assertEquals(Compress.DEFAULT, Compress.PRESETS.map { it.id }.filter { box(it).isChecked }.toSet())
            box("yt1080").performClick(); assertFalse("a fifth is refused", box("yt1080").isChecked); assertEquals(Compress.DEFAULT, Compress.on(context).map { it.id }.toSet())
            box("hevc").performClick(); assertFalse(box("hevc").isChecked)
            box("yt1080").performClick(); assertTrue(box("yt1080").isChecked)
            assertEquals(Compress.DEFAULT - "hevc" + "yt1080", Compress.on(context).map { it.id }.toSet())
            assertEquals("Upload quality · 58% of the size", box("yt1080").summary)
        } }
    }
}
