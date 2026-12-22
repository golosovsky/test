package dev.crops

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.TextView
import androidx.core.view.drawToBitmap
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog
import java.io.File

/** Saved edits: the file format, and an edit surviving the app being closed. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-port-xxhdpi")
class SessionsTest {
    private val full = SavedSession("a", 5, "content://x/1", "v \"1\".mp4", "/sdcard/v.mp4", 100, 3_300_000,
        listOf(Session.Clip(2, 10, 20), Session.Clip(5, 0, 99)), listOf(5, 2), true, 7, 6, 42, 3.25f, true,
        SavedSession.Edit(listOf(Studio.Block(5, 0..99, 0, 3_333_333, 12, seen = false), Studio.Block(2, 9..20, 1, 2, -3, heard = false)), true, 123_456_789_012, 4.5f, true))

    private val job = SavedSession.Job("j1", 77, "hevc", full.clips, full.studio!!.rows, listOf(
        SavedSession.Stage(SavedSession.EXPORT, SavedSession.State.SAVED, "content://x/2", "out \"1\".mp4", 12_345),
        SavedSession.Stage(SavedSession.COMPRESS, SavedSession.State.FAILED, error = "line 1\nx265 [error]: \"no\"")))

    @Test fun jobsComeBackAndSayHowTheyStand() {
        val s = full.copy(jobs = listOf(job, SavedSession.Job("j2", 78, stages = listOf(SavedSession.Stage(SavedSession.EXPORT, SavedSession.State.RUNNING)))))
        assertEquals(s, SavedSession.decode(s.encode()))
        assertEquals("the first stage that isn't saved", SavedSession.State.FAILED, s.jobs[0].state(null))
        assertEquals("the app that ran it is gone", SavedSession.State.INTERRUPTED, s.jobs[1].state(null))
        assertEquals(SavedSession.State.RUNNING, s.jobs[1].state("j2"))
        assertTrue("0.15.0 opens it too: it ignores what it doesn't know", JSONObject(s.encode()).getInt("crops_session") == 1)
    }

    /** testdata/session-0.15.0.json was written by that version: three clips, a timeline with one clip's sound trimmed apart, a pending IN. */
    @Test fun anEditSavedBy0_15_0OpensUnchanged() {
        val s = SavedSession.decode(old.readText())!!
        val f = JSONObject(old.readText())
        assertEquals(listOf(30..59, 90..119, 5..9), s.clips.map { it.frames }); assertEquals(f.getInt("pendingIn"), s.pendingIn)
        val b = s.studio!!.rows.first { it.id == 1 }
        assertEquals(1_100_000L to 2_400_000L, b.audioFrom to b.audioTo); assertEquals(30..59, b.video)
        assertTrue(s.jobs.isEmpty())
        assertEquals("written again, it says the same", f.toString(), JSONObject(s.encode()).toString())
    }
    private val old get() = File("../testdata/session-0.15.0.json")

    @Test fun theSameUpgradeInTheApp() {
        start()
        val dir = File(context.filesDir, "sessions").apply { mkdirs() }
        val o = JSONObject(old.readText()); o.getJSONObject("video").put("uri", Uri.fromFile(File(DesktopEngine.video)).toString())
        val s = SavedSession.decode(o.toString())!!
        File(dir, "${s.id}.json").writeText(o.toString())
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { app -> app.onActivity { a ->
            a.findViewById<View>(R.id.tab_sessions).performClick(); waitUntil { a.rows.rows.isNotEmpty() }
            a.rows.rows.single().onClick!!(); waitUntil { a.studio != null && a.mixed }
            assertEquals(s.studio!!.rows, a.studio!!.blocks); assertEquals(s.clips, a.session.clips); assertEquals(s.pendingIn, a.session.pendingIn)
            flush(); assertEquals(s.studio!!.rows, a.sessions.load(s.id)!!.studio!!.rows)
        } }
    }

    @Test fun accessIsGivenUpForTheVideoNotUsedTheLongest() {
        val held = (1..5).map { "v$it" to it.toLong() }
        assertTrue(Access.surplus(held, emptyMap(), "v5", 5).isEmpty())
        assertEquals("no project first, then the oldest use; never the new one", listOf("v3", "v4"), Access.surplus(held, mapOf("v1" to 90, "v2" to 80, "v4" to 10), "v5", 3))
        assertEquals(listOf("v1"), Access.surplus(held, emptyMap(), "v5", 4))
    }

    /** The list reads every file: 500 projects of a hard-worked size (20 clips, 20 rows, 4 jobs). */
    @Test fun fiveHundredProjects() {
        val dir = File(context.filesDir, "many"); val store = Sessions(dir)
        val clips = (1..20).map { Session.Clip(it, it * 10, it * 10 + 9) }
        val rows = clips.map { Studio.Block(it.id, it.frames, it.a * 33_333L, it.b * 33_333L, 1_000_000) }
        val big = full.copy(frames = 1000, clips = clips, picks = emptyList(), studio = full.studio!!.copy(rows = rows), jobs = List(4) { job.copy(id = "$it", clips = emptyList(), rows = rows) })
        for (i in 1..500) store.save(big.copy(id = "p$i", savedMs = i.toLong()))
        val ms = (1..5).map { val t = System.nanoTime(); assertEquals(500, store.list().size); (System.nanoTime() - t) / 1e6 }
        println("500 projects of ${File(dir, "p1.json").length()} bytes: ${ms.joinToString { "%.0f".format(it) }} ms")
        assertTrue("$ms", ms.min() < 1500)
    }

    @Test fun everyFieldComesBack() {
        assertEquals(full, SavedSession.decode(full.encode()))
        val least = full.copy(path = null, clips = emptyList(), picks = emptyList(), multi = false, studio = null)
        assertEquals(least, SavedSession.decode(least.encode()))
    }

    @Test fun laterFieldsAreIgnoredMissingOnesHaveDefaultsAndNonsenseIsNoSession() {
        assertEquals(full, SavedSession.decode(JSONObject(full.encode()).put("titles", "from the future").toString()))
        val old = JSONObject(full.encode()).apply { listOf("zoom", "frame", "tab", "studio", "picks", "pendingIn").forEach(::remove) }
        SavedSession.decode(old.toString())!!.let { assertEquals(full.clips, it.clips); assertEquals(0, it.frame); assertNull(it.pendingIn); assertNull(it.studio) }
        assertNull("a format this app can't know", SavedSession.decode(JSONObject(full.encode()).put("crops_session", SavedSession.VERSION + 1).toString()))
        assertNull(SavedSession.decode("")); assertNull(SavedSession.decode("{}")); assertNull("cut short", SavedSession.decode(full.encode().dropLast(9)))
        assertNull("a clip past the end", SavedSession.decode(full.copy(clips = listOf(Session.Clip(1, 5, 100))).encode()))
    }

    @Test fun aBrokenFileHidesNoOther() {
        val dir = File(ApplicationProvider.getApplicationContext<android.content.Context>().filesDir, "s1")
        val store = Sessions(dir)
        store.save(full); store.save(full.copy(id = "b", savedMs = 9)); File(dir, "c.json").writeText("{oops")
        assertEquals(listOf("b", "a"), store.list().map { it.id })
        store.save(full.copy(savedMs = 10)); assertEquals(listOf("a", "b"), store.list().map { it.id })
        store.all().unreadable.single().let { assertEquals("c", it.id); assertTrue(it.why, it.why.isNotEmpty()) }
        assertEquals("and it is left as it is", "{oops", File(dir, "c.json").readText())
        store.remove("a"); assertEquals(listOf("b"), store.list().map { it.id }); assertNull(store.load("a"))
        store.undo("a"); assertEquals(listOf("a", "b"), store.list().map { it.id })
        // An edit saved while its job runs, and the job's end after it: neither loses the other.
        store.record("a", job); store.save(full.copy(savedMs = 11, frame = 3)); assertEquals(listOf(job), store.load("a")!!.jobs)
        store.record("a", job.copy(atMs = 78)); store.load("a")!!.let { assertEquals(3, it.frame); assertEquals(78L, it.jobs.single().atMs) }
        store.remove("a"); assertTrue("its project is gone: nothing comes back", !store.record("a", job)); assertNull(store.load("a"))
    }

    // ---- on the real activity ----

    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun start() {
        assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
        Engine.instance = DesktopEngine(DesktopEngine.ffDir)
        ShadowLog.stream = System.out
        Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
    }
    private fun video(path: String = DesktopEngine.video) = Intent(Intent.ACTION_VIEW, Uri.fromFile(File(path)), context, MainActivity::class.java)

    /** Three clips, two of them on the timeline with every kind of edit, parked in the middle. */
    private fun edit(a: MainActivity): List<Studio.Block> {
        waitUntil { a.probe != null }
        a.findViewById<View>(R.id.tab_studio).performClick()
        mark(a, 30, 59); mark(a, 90, 119); mark(a, 5, 9)
        a.session.longPress(2); a.session.tap(1)
        a.arrange(); waitUntil { a.mixed }
        val s = a.studio!!
        s.move(1, 700_000); s.toRow(1, 0); s.toggleAudio(2); s.trimVideo(2, 80, 119); s.settle()
        a.studioTimeline.onEdited("a few edits"); waitUntil { a.mixed }
        a.studioTimeline.show(900_000); a.studioPlayer!!.seekTo(900_000)
        return s.blocks
    }

    private fun assertBack(a: MainActivity, rows: List<Studio.Block>) {
        waitUntil { a.studio != null && a.mixed }
        assertEquals(rows, a.studio!!.blocks); assertTrue(a.studio!!.edited)
        assertEquals(listOf(30..59, 90..119, 5..9), a.session.clips.map { it.frames }); assertEquals(listOf(2, 1), a.session.selection)
        assertTrue("on the timeline again", a.tab == R.id.tab_studio && a.arranging)
        assertEquals(900_000L, a.studioTimeline.position); assertEquals(a.studio!!.runIndexAt(900_000), a.studioPlayer!!.exo.currentMediaItemIndex)
        assertEquals("the next clip gets a new number", 4, a.session.nextId)
    }

    @Test fun androidEndsTheAppAndTheEditIsStillThere() {
        start()
        var rows = emptyList<Studio.Block>(); var id: String? = null; var zoom = 0f
        ActivityScenario.launch<MainActivity>(video()).use { app ->
            app.onActivity { a -> rows = edit(a); id = a.sessionId; zoom = a.studioZoom }
            app.recreate() // stopped, its state kept, destroyed, and made anew: what Android does to an app it ended
            app.onActivity { a -> assertBack(a, rows); assertEquals(id, a.sessionId); assertEquals(zoom, a.studioZoom); assertEquals(1, a.sessions.list().size) }
        }
    }

    @Test fun aSessionGoesOnFromItsTab() {
        start()
        var rows = emptyList<Studio.Block>()
        val copy = File(context.cacheDir, "holiday.mp4").also { File(DesktopEngine.video).copyTo(it, true) }
        ActivityScenario.launch<MainActivity>(video(copy.path)).use { app ->
            app.onActivity { rows = edit(it) }
            app.moveToState(Lifecycle.State.CREATED) // minimized, then swiped away: nothing but the file is left
            assertTrue(Sessions(File(context.filesDir, "sessions")).list().single().studio!!.open)
        }
        // Another day: another video is opened first, and is a project of its own at once.
        ActivityScenario.launch<MainActivity>(video()).use { app -> app.onActivity { a ->
            waitUntil { a.probe != null }
            flush(); assertEquals(listOf(a.sessionId, a.sessions.list().last().id), a.sessions.list().map { it.id })
            projects(a); settle(); shot(a, "23_sessions")
            assertEquals(2, a.rows.rows.size); assertTrue(a.rows.rows[0].details, a.rows.rows[0].details.startsWith("Nothing cut · "))
            val row = a.rows.rows[1]
            assertEquals("holiday.mp4", row.title); assertTrue(row.details, row.details.startsWith("3 clips · Studio timeline · "))
            a.findViewById<View>(R.id.tab_crops).performClick(); mark(a, 40, 50)
            projects(a)
            assertEquals("the last used first", listOf(File(DesktopEngine.video).name, "holiday.mp4"), a.rows.rows.map { it.title })
            a.rows.rows[1].onClick!!(); assertBack(a, rows)
            settle(); shot(a, "24_session_restored")
            assertEquals("the edit left behind is kept too", listOf(40..50), a.sessions.list().first { it.name != "holiday.mp4" }.clips.map { it.frames })

            // Its video is gone: Crops asks for it. Another video doesn't get the edit.
            val gone = a.sessions.list().first { it.name == "holiday.mp4" }
            a.openArtifact(Library.Item(Uri.fromFile(File(DesktopEngine.video)), "x.mp4", 0, 0, 0)); waitUntil { a.probe != null }
            copy.delete(); shadowOf(a).run { while (nextStartedActivityForResult != null) Unit }
            a.restoreSession(gone); idle()
            val asked = shadowOf(a).nextStartedActivityForResult
            assertNotNull("the picker", asked)
            val other = File(File(DesktopEngine.video).parentFile, "20261221_102538.mp4")
            shadowOf(a).receiveResult(asked.intent, android.app.Activity.RESULT_OK, Intent().setData(Uri.fromFile(other)))
            waitUntil { a.probe != null }
            assertTrue(a.session.clips.isEmpty()); flush(); assertTrue("a project of its own", a.sessionId != null && a.sessionId != gone.id)
            assertEquals(rows, a.sessions.load(gone.id)!!.studio!!.rows)
            // The right one does, and the session remembers where it is now.
            a.restoreSession(gone); idle()
            shadowOf(a).receiveResult(shadowOf(a).nextStartedActivityForResult.intent, android.app.Activity.RESULT_OK, Intent().setData(Uri.fromFile(File(DesktopEngine.video))))
            assertBack(a, rows)
            flush(); assertEquals(Uri.fromFile(File(DesktopEngine.video)).toString(), a.sessions.load(gone.id)!!.video)

            // Hold removes it, at once; Undo brings it back, still the open one.
            projects(a)
            val n = a.rows.rows.size; val id = a.sessionId
            fun undo() = a.window.decorView.findViewById<View>(com.google.android.material.R.id.snackbar_action)!!.performClick()
            a.rows.rows[0].onHold!!(); flush(); assertEquals(n - 1, a.rows.rows.size); assertNull(a.sessionId)
            idle(); undo(); flush(); assertEquals(n, a.rows.rows.size); assertEquals(id, a.sessionId)
            a.rows.rows[0].onHold!!(); flush()
            }
            app.moveToState(Lifecycle.State.CREATED); app.moveToState(Lifecycle.State.RESUMED)
            app.onActivity { a ->
                flush(); assertTrue("removed stays removed", a.sessions.list().none { it.studio != null })
                a.studio!!.toggleAudio(1); a.studioTimeline.onEdited("#1 on")
                flush(); assertTrue("until the edit goes on", a.sessions.list().any { it.studio != null })
            }
        }
    }

    @Test fun aVideoIsAProjectFromTheMomentItIsOpened() {
        start()
        var id: String? = null
        ActivityScenario.launch<MainActivity>(video()).use { app ->
            app.onActivity { a -> waitUntil { a.probe != null }; flush(); id = a.sessions.list().single().id; assertEquals(id, a.sessionId)
                a.player.seekTo(Export.ms(a.probe!!.pts, 77)); waitUntil { a.currentFrame() == 77 } }
            app.recreate()
            app.onActivity { a ->
                waitUntil { a.sessionId != null && a.currentFrame() == 77 }; flush()
                assertEquals("the same one, where it was left", id, a.sessions.list().single().id)
                a.mark(); a.mark(); a.session.remove(1); a.findViewById<View>(R.id.tab_studio).performClick(); flush()
                assertEquals("kept without its only clip", id, a.sessions.list().single().id)
            }
        }
    }

    /** A project remembers what was made of it. What failed runs again as it was asked for then, though the edit has moved on. */
    @Test fun failedAndCutShortWorkRunsAgain() {
        start(); ExportTest.setUp()
        val ff = DesktopEngine(DesktopEngine.ffDir); var broken = true
        Engine.instance = object : Engine by ff {
            override fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit) = ff.ffmpegStats(if (broken) listOf("-no_such_option", "1") + args else args, onStats)
            override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit) = ffmpegStats(args) { onProgressMs(it.timeMs) }
        }
        var id = ""
        fun made(a: MainActivity): SavedSession.Job { waitUntil { !a.exporting && a.compressing == null }; flush(); return a.sessions.load(id)!!.jobs.last() }
        fun file(j: SavedSession.Job) = FakeMediaStore.files.getValue(Uri.parse(j.at.file))
        ActivityScenario.launch<MainActivity>(video()).use { app -> app.onActivity { a ->
            waitUntil { a.probe != null }; id = a.sessionId!!
            mark(a, 10, 19); mark(a, 40, 44); a.session.longPress(2); a.session.tap(1)
            a.export(); assertNotNull("known while it runs", Sessions.live)
            val failed = made(a)
            assertEquals(SavedSession.State.FAILED, failed.state(null)); assertTrue(failed.at.error, failed.at.error!!.contains("no_such_option"))
            assertEquals("a copy of what was asked for", listOf(40..44, 10..19), failed.clips.map { it.frames })
            a.session.remove(1); a.session.remove(2); mark(a, 100, 101) // the edit moves on
            projects(a); settle(); shot(a, "25_try_again")
            assertEquals("↻ Try again: export of 2 clips, joined", a.rows.rows[1].title); assertTrue(a.rows.rows[1].details, a.rows.rows[1].details.startsWith("Failed · "))
            broken = false
            a.rows.rows[1].onClick!!(); val done = made(a)
            assertEquals("the same job", failed.id, done.id); assertEquals(SavedSession.State.SAVED, done.state(null))
            assertEquals((40..44).toList() + (10..19), ExportTest.identify(file(done).path).first)
            assertEquals(file(done).length(), done.at.bytes); assertEquals(file(done).name, done.at.name)
            projects(a); assertEquals(1, a.rows.rows.size); assertTrue(a.rows.rows[0].details, a.rows.rows[0].details.startsWith("1 clip · 1 saved · "))
            a.compress(Compress.preset("h264q")); assertEquals(SavedSession.State.SAVED, made(a).state(null)); assertEquals("h264q", made(a).preset)
            assertEquals(2, a.sessions.load(id)!!.jobs.size)
        } }
        // The app is killed in the middle of an export: all that is left is what was written when it began.
        val store = Sessions(File(context.filesDir, "sessions"))
        val cut = store.load(id)!!.jobs.first().let { it.copy(id = "cut", stages = listOf(SavedSession.Stage(SavedSession.EXPORT, SavedSession.State.RUNNING))) }
        Sessions.io.submit { store.began(id, cut); Sessions.live = null }.get()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { app -> app.onActivity { a ->
            waitUntil { a.tabs.getBadge(R.id.tab_sessions) != null }
            assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("cut short")); assertNull("told once", store.cutShort())
            projects(a)
            assertTrue(a.rows.rows[1].details, a.rows.rows[1].details.startsWith("Cut short · "))
            a.rows.rows[1].onClick!!(); waitUntil { a.exporting } // opens the project first
            made(a).let { assertEquals("cut", it.id); assertEquals(SavedSession.State.SAVED, it.state(null)); assertEquals(15, ExportTest.identify(file(it).path).first.size) }
            assertEquals("the edit itself is as it was", listOf(100..101), a.session.clips.map { it.frames })
        } }
    }

    @Test fun aProjectThatCantBeReadIsShownAndKept() {
        start()
        val f = File(context.filesDir, "sessions").apply { mkdirs() }.resolve("bad.json").apply { writeText("{\"crops_session\": 1, \"id\": \"bad\"") }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { app -> app.onActivity { a ->
            projects(a)
            a.rows.rows.single().let { assertEquals(a.getString(R.string.project_unreadable), it.title); assertTrue(it.details, it.details.startsWith("bad.json")); assertNull(it.onClick) }
            assertTrue(f.exists())
        } }
    }

    /** Everything written so far is in its file, and what waited for it on the screen is done. */
    private fun flush() { idle(); Sessions.io.submit {}.get(); idle() }
    private fun projects(a: MainActivity) { a.findViewById<View>(R.id.tab_crops).performClick(); a.findViewById<View>(R.id.tab_sessions).performClick(); flush() }
    private fun mark(a: MainActivity, from: Int, to: Int) {
        for (f in listOf(from, to)) { a.player.seekTo(Export.ms(a.probe!!.pts, f)); waitUntil { a.currentFrame() == f }; a.mark() }
    }
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun settle() = repeat(15) { idle(); Thread.sleep(20) }
    private fun waitUntil(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!cond()) { check(System.currentTimeMillis() < end) { "timed out" }; idle(); Thread.sleep(20) }
        idle()
    }
    private fun shot(a: MainActivity, name: String) =
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { a.window.decorView.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
}
