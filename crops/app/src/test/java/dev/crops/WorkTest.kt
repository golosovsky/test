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

/** Cutting, joining and compressing are one run and one file, or nothing at all; Try again does the same again. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class WorkTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val store get() = Sessions.of(context)
    private val EXPORT = SavedSession.EXPORT; private val COMPRESS = SavedSession.COMPRESS

    /** Desktop FFmpeg, told to fail or to be cancelled. */
    private inner class Wrapped(val ff: DesktopEngine) : Engine by ff {
        /** What to spoil, and how. */
        var spoil: String? = null; var how: () -> Unit = {}
        val runs = java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit): Boolean {
            if (args.none { "/work/" in it }) return ff.ffmpegStats(args, onStats) // the strip's pictures, a mix
            if (losing && "-ndk_codec" in args) { // a phone whose decoder swallows some frames and says nothing
                val i = args.indexOf("-ndk_codec")
                return ff.ffmpegStats(args.subList(0, i - 2) + args.subList(i + 2, args.size - 1) + listOf("-frames:v", "7", args.last()), onStats)
            }
            val stage = if (args.any { it == "0:v:0" } && args.any { it == "0:a:0" }) COMPRESS else EXPORT // the whole video, or cut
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
    private fun job(what: String = EXPORT, preset: String? = "h264q") = SavedSession.Job("j", 1, preset, if (what == EXPORT) clips else emptyList(), stages = listOf(SavedSession.Stage(what)))
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun waitUntil(cond: () -> Boolean) { val end = System.currentTimeMillis() + 60_000; while (!cond()) { check(System.currentTimeMillis() < end) { "timed out" }; idle(); Thread.sleep(10) }; idle() }
    /** Do [job] to its end; what the project then remembers of it. */
    private fun run(job: SavedSession.Job, from: Work.Source = source): SavedSession.Job {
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

    @Test fun cutJoinedAndSmallInOneRun() {
        val seen = mutableListOf<Int>()
        Work.listener = { seen += it.percent }
        val j = try { run(job()) } finally { Work.listener = null }
        assertEquals(listOf(SavedSession.State.SAVED), states(j))
        val small = file(j.at); val big = file(run(job(preset = null)).at)
        assertTrue(small.path, small.path.endsWith("_h264q.mp4") && small.parent!!.endsWith("Download/crops/compressed")); assertTrue(big.path, big.parent!!.endsWith("Download/crops"))
        for (f in listOf(big, small)) { assertEquals(frames, ExportTest.identify(f.path).first); ExportTest.assertNoGaps(f.path, frames.size) }
        assertEquals(small.length(), j.at.bytes); assertTrue("${small.length()} of ${big.length()}", small.length() < big.length() * 0.8)
        // One encode, from the camera's own frames: its photos still find their way back.
        val (b, s) = listOf(big, small).map(::probe)
        assertEquals(source.uri.toString(), s.origin!!.source); assertEquals(b.origin, s.origin); assertEquals(b.creationUs, s.creationUs); assertEquals(-90, s.rotation)
        assertEquals("progress in order", seen.dropLast(1).sorted(), seen.dropLast(1))
    }

    /** B-frames save up to half the size; more clips than fit in one batch must still join on the exact tick. */
    @Test fun manyClipsWithEveryPresetJoinExactly() {
        val many = (0 until 6).map { Clip(it + 1, 5 + it * 20, 12 + it * 20) }; val want = many.flatMap { it.frames }
        fun packets(f: File, what: String) = engine.ffprobe(listOf("-v", "error", "-select_streams", "v:0", "-show_entries", "packet=$what", "-of", "csv=p=0", f.path)).lines().mapNotNull { it.trim().trimEnd(',').toLongOrNull() }
        val original = file(run(job(preset = null).copy(clips = many)).at)
        for (p in Compress.PRESETS.filter { !it.hardwareEncoder }) {
            val f = file(run(job(preset = p.id).copy(clips = many)).at)
            assertEquals(p.id, want, ExportTest.identify(f.path).first); assertEquals("${p.id}: the same times as the original's", packets(original, "pts").sorted(), packets(f, "pts").sorted())
            packets(f, "dts").let { d -> assertTrue("${p.id}: $d", d.zipWithNext().all { (a, b) -> a < b }) }
            assertTrue("${p.id} has B-frames", packets(f, "pts").let { it != it.sorted() })
            val v = ExportTest.probe(f.path, "stream=codec_tag_string,pix_fmt,height", "v:0")
            assertTrue(v, v.contains("height=1080") && v.contains(if (p.deep) "yuv420p10le" else "yuv420p") && (!p.hevc || v.contains("hvc1")))
        }
    }

    /** The phone lost 4 of 521 frames of an H.264 file in its own decoder: nothing with frames missing is saved. */
    @Test fun framesLostInThePhonesDecoderAreNoticed() {
        engine.losing = true
        val j = run(job(COMPRESS))
        assertEquals(listOf(SavedSession.State.SAVED), states(j)); assertEquals(source.probe.pts.indices.toList(), ExportTest.identify(file(j.stages[0]).path).first)
        assertTrue(ShadowLog.getLogsForTag(TAG).any { it.msg.contains("7 of ${source.probe.pts.size} frames came through MediaCodec") })
        val export = probe(file(run(job()).at))
        assertTrue("its H.264 isn't given to that decoder", export.decoder.isEmpty())
    }

    @Test fun failsSavesNothingAndRunsAgain() {
        engine.spoil = EXPORT; engine.broken = true
        val n = FakeMediaStore.files.size
        val failed = run(job())
        assertEquals(listOf(SavedSession.State.FAILED), states(failed)); assertTrue(failed.at.error!!, failed.at.error!!.contains("no_such_option"))
        assertTrue(Work.state!!.message!!, Work.state!!.message!!.contains(context.getString(R.string.compress_failed)))
        assertEquals("nothing saved", n, FakeMediaStore.files.size)
        engine.mend()
        assertEquals(listOf(SavedSession.State.SAVED), states(run(failed)))
    }

    @Test fun cancelStopsItAndSavesNothing() {
        engine.spoil = EXPORT; engine.how = { Work.cancel() }
        val n = FakeMediaStore.files.size
        assertEquals(listOf(SavedSession.State.CANCELLED), states(run(job()))); assertEquals("nothing saved", n, FakeMediaStore.files.size)
        assertEquals("and software isn't tried after a cancel", 1, engine.runs.size)
    }

    /** Cancel is over at once, though FFmpeg takes seconds to let go of x265. */
    @Test fun cancelStopsFfmpegItself() {
        engine.ff.real = true
        assertTrue(Work.start(context, "p", job(COMPRESS).copy(preset = "hevc26"), source))
        waitUntil { (Work.running?.stats?.frame ?: 0) > 0 }
        val t = System.nanoTime(); Work.cancel(); waitUntil { WorkService.title == null }
        val ms = (System.nanoTime() - t) / 1_000_000; println("cancelled in $ms ms")
        engine.ff.real = false
        // The next one can start right away, while the old FFmpeg is still stopping. It takes nothing of it away.
        assertEquals(listOf(SavedSession.State.SAVED), states(run(job(COMPRESS).copy(id = "next"))))
        assertEquals(SavedSession.State.CANCELLED, store.load("p")!!.jobs.first().at.state); assertTrue("$ms ms", ms < 300)
    }

    @Test fun oneThingAtATime() {
        assertTrue(Work.start(context, "p", job(COMPRESS), source))
        assertFalse(Work.start(context, "p", job().copy(id = "k"), source))
        waitUntil { WorkService.title == null }
        val j = store.load("p")!!.jobs.single()
        assertEquals(listOf(SavedSession.State.SAVED), states(j)); assertEquals(listOf(COMPRESS), engine.stages())
        val small = file(j.at); assertEquals(source.probe.pts.size, probe(small).pts.size); assertEquals(Origin.COMPRESS, probe(small).origin!!.kind)
    }

    /** From the app: Save offers the presets; the app killed while at it, also one from before 0.23, which cut and compressed in two stages. */
    @Test fun saveWithAPresetAndTryAgainAfterTheAppWasKilled() {
        ActivityScenario.launch<MainActivity>(android.content.Intent(android.content.Intent.ACTION_VIEW, source.uri, context, MainActivity::class.java)).use { app -> app.onActivity { a -> Phone.on(a) {
            waitUntil { a.probe != null }
            cut(10, 19)
            val id = a.sessionId!!
            save("Original") { assertEquals("from the thumb up, smaller and smaller", listOf("Original", "Everyday", "Light", "Archive"), a.ways.ways.map { it.name }) }
            ended()
            assertEquals(listOf(EXPORT), store.load(id)!!.jobs.single().stages.map { it.what }); assertEquals("Save", text(R.id.save_title)); assertTrue(shown(R.id.job_share))
            a.save(Compress.preset("h264q")); ended()
            a.showMade(); assertEquals("a file each", 2, a.tiles.rows.count { !it.photo }); a.closeSheet()

            // Killed while at it.
            val done = store.load(id)!!.jobs.last(); assertEquals(1, done.stages.size)
            for (stages in listOf(listOf(SavedSession.Stage(EXPORT, SavedSession.State.RUNNING)), listOf(done.at, SavedSession.Stage(COMPRESS, SavedSession.State.RUNNING)))) {
                Sessions.io.submit { store.began(id, done.copy(stages = stages)); Sessions.live = null }.get()
                projects(); engine.runs.clear()
                assertEquals("Open now · Everyday was cut short", a.rows.rows[0].details); settle(); shotSheet("25b_projects_try_again")
                a.rows.rows[0].retry!!(); ended()
                store.load(id)!!.jobs.last().let { assertEquals(listOf(EXPORT), it.stages.map { s -> s.what }); assertEquals(SavedSession.State.SAVED, it.state(null)); assertEquals((10..19).toList(), ExportTest.identify(file(it.at).path).first) }
            }
        } } }
    }

    /** The menu by finger, and the card when it fails. */
    @Test fun theMenuAndTheCard() {
        ActivityScenario.launch<MainActivity>(android.content.Intent(android.content.Intent.ACTION_VIEW, source.uri, context, MainActivity::class.java)).use { app -> app.onActivity { a -> Phone.on(a) {
            waitUntil { a.probe != null }; settle()
            val b = v<View>(R.id.save); val x = b.width / 2f; val y = b.height / 2f
            // Nothing cut: the presets alone, biggest first, for the whole video. A tap leaves the menu open.
            tap(b); pass(100); assertTrue(a.ways.isShown); assertEquals("faded in", 1f, a.ways.alpha); assertEquals(listOf("Everyday", "Light", "Archive"), a.ways.ways.map { it.name }); shot("21_compress_menu")
            assertTrue(a.ways.ways[0].bytes!! in 2_000_000..4_000_000)
            tap(a.ways, 5f, 5f); assertFalse("a tap beside it closes it", a.ways.isShown); assertNull(Work.running)
            tap(b); a.onBackPressedDispatcher.onBackPressed(); assertFalse("so does Back", a.ways.isShown)

            // Up and back down again: nothing chosen, still open to tap in.
            cut(10, 19); val ticks = a.haptics.felt["CHOICE"] ?: 0
            finger(b, x, y, x, y - 100 * d, up = false); assertEquals(1, a.ways.hot); assertEquals("two choices felt", ticks + 2, a.haptics.felt["CHOICE"]); shot("20_save_menu")
            finger(b, x, y, x, y - 1); assertTrue(a.ways.isShown); assertEquals(-1, a.ways.hot); assertNull(Work.running)
            tap(b); a.ways.close()

            // It fails: nothing is saved, and Try Again makes it.
            engine.spoil = EXPORT; engine.broken = true
            save("Everyday"); pass(50); assertTrue(a.card.said(), a.card.said().startsWith("Everyday: ")); shot("22_one_run")
            waitUntil { WorkService.title == null }; idle()
            assertEquals("Everyday: Failed; ${a.getString(R.string.compress_failed)}", a.card.said().substringBefore("; Close")); shot("23_failed")
            pass(JobCard.GONE_MS * 2); assertTrue("a failure stays until it is read", a.card.isShown)
            assertEquals("FAILED", a.haptics.last); engine.mend(); tap(R.id.job_retry); waitUntil { WorkService.title == null }; idle()
            assertTrue(a.card.said(), a.card.said().contains("Everyday: Saved · ")); assertTrue(shown(R.id.job_share))
            tap(R.id.job_close); assertFalse(a.card.isShown)

            engine.spoil = EXPORT; engine.how = { Work.cancel() }
            save("Everyday"); waitUntil { WorkService.title == null }; idle()
            assertEquals("Cancelled", text(R.id.note_text)); assertFalse(a.card.isShown); engine.mend()

            // Once it has run here, the menu says how long it takes.
            Compress.learn(a, Compress.preset("hevc26"), 600_000, 10_000)
            tap(b); assertTrue(a.ways.ways.last().about, Regex("Smallest · very slow · \\d+ sec").matches(a.ways.ways.last().about)); settle(); shot("20_save_menu"); a.ways.close()

            // No preset on: a way to Settings.
            PreferenceManager.getDefaultSharedPreferences(context).edit().putStringSet(Compress.KEY, emptySet()).commit()
            save("Original") { assertEquals(listOf("Original", "Pick presets"), a.ways.ways.map { it.name }) }; waitUntil { WorkService.title == null }
        } } }
    }

    @Test fun settingsPickThePresets() {
        ActivityScenario.launch(SettingsActivity::class.java).use { app -> app.onActivity { a ->
            idle()
            val f = a.supportFragmentManager.fragments.first() as StorageFragment
            fun box(id: String) = f.findPreference<androidx.preference.CheckBoxPreference>("preset/$id")!!
            assertEquals(Compress.DEFAULT, Compress.PRESETS.map { it.id }.filter { box(it).isChecked }.toSet())
            box("h264s").performClick(); assertFalse(box("h264s").isChecked)
            box("hevchw").performClick(); assertTrue(box("hevchw").isChecked)
            assertEquals(Compress.DEFAULT - "h264s" + "hevchw", Compress.on(context).map { it.id }.toSet())
            assertEquals("Looks the same · 35% of the size", box("h264q").summary)
        } }
    }
}
