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
        listOf(Clip(2, 10, 20), Clip(5, 0, 99)), listOf(2), 7, 6, 42, 3.25f, true,
        SavedSession.Edit(listOf(Studio.Block(5, 0..99, 0, 3_333_333, 12, seen = false), Studio.Block(2, 9..20, 1, 2, -3, heard = false)), true, 123_456_789_012, true))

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
        val again = JSONObject(s.encode())
        for (k in listOf("clips", "video", "pendingIn", "nextId", "frame")) assertEquals("written again, it says the same", "${f[k]}", "${again[k]}")
        assertEquals("${f.getJSONObject("studio")["rows"]}", "${again.getJSONObject("studio")["rows"]}")
        assumeTrue(DesktopEngine.available); ExportTest.setUp()
        val r = s.result(ExportTest.probe.pts)
        assertEquals("the timeline as it was, and the clip it didn't hold after it", s.studio!!.rows, r.blocks.take(2)); assertEquals(listOf(1, 2, 3), r.blocks.map { it.id })
        assertEquals(s.studio!!.rows.maxOf { r.end(it) }, r.start(r.block(3)))
    }
    private val old get() = File("../testdata/session-0.15.0.json")

    @Test fun theSameUpgradeInTheApp() {
        start()
        val dir = File(context.filesDir, "sessions").apply { mkdirs() }
        val o = JSONObject(old.readText()); o.getJSONObject("video").put("uri", Uri.fromFile(File(DesktopEngine.video)).toString())
        val s = SavedSession.decode(o.toString())!!
        File(dir, "${s.id}.json").writeText(o.toString())
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { app -> app.onActivity { a ->
            Phone.on(a) {
                projects(); waitUntil { a.rows.rows.isNotEmpty() }
                a.rows.rows.single().onClick!!(); waitUntil { a.studio.blocks.isNotEmpty() && a.mixed }
                assertEquals(s.studio!!.rows, a.studio.blocks.take(2)); assertEquals(s.clips.toSet(), a.studio.clips.map { c -> if (c.id == 2) c.copy(a = 90) else c }.toSet())
                assertEquals("a clip was begun, and still is", s.pendingIn, a.began); assertEquals(Shutter.State.LOCKED, a.shutter.state)
                flush(); assertEquals(s.studio!!.rows, a.sessions.load(s.id)!!.studio!!.rows.take(2))
            }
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
        val clips = (1..20).map { Clip(it, it * 10, it * 10 + 9) }
        val rows = clips.map { Studio.Block(it.id, it.frames, it.a * 33_333L, it.b * 33_333L, 1_000_000) }
        val big = full.copy(frames = 1000, clips = clips, picks = emptyList(), studio = full.studio!!.copy(rows = rows), jobs = List(4) { job.copy(id = "$it", clips = emptyList(), rows = rows) })
        for (i in 1..500) store.save(big.copy(id = "p$i", savedMs = i.toLong()))
        val ms = (1..5).map { val t = System.nanoTime(); assertEquals(500, store.list().size); (System.nanoTime() - t) / 1e6 }
        println("500 projects of ${File(dir, "p1.json").length()} bytes: ${ms.joinToString { "%.0f".format(it) }} ms")
        assertTrue("$ms", ms.min() < 1500)
    }

    @Test fun everyFieldComesBack() {
        assertEquals(full, SavedSession.decode(full.encode()))
        val least = full.copy(path = null, clips = emptyList(), picks = emptyList(), onResult = false, studio = null)
        assertEquals(least, SavedSession.decode(least.encode()))
    }

    @Test fun laterFieldsAreIgnoredMissingOnesHaveDefaultsAndNonsenseIsNoSession() {
        assertEquals(full, SavedSession.decode(JSONObject(full.encode()).put("titles", "from the future").toString()))
        val old = JSONObject(full.encode()).apply { listOf("zoom", "frame", "tab", "studio", "picks", "pendingIn").forEach(::remove) }
        SavedSession.decode(old.toString())!!.let { assertEquals(full.clips, it.clips); assertEquals(0, it.frame); assertNull(it.pendingIn); assertNull(it.studio) }
        assertNull("a format this app can't know", SavedSession.decode(JSONObject(full.encode()).put("crops_session", SavedSession.VERSION + 1).toString()))
        assertNull(SavedSession.decode("")); assertNull(SavedSession.decode("{}")); assertNull("cut short", SavedSession.decode(full.encode().dropLast(9)))
        assertNull("a clip past the end", SavedSession.decode(full.copy(clips = listOf(Clip(1, 5, 100))).encode()))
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

    private val context get() = Phone.context
    private fun start() = Phone.setUp()
    private fun video(path: String = DesktopEngine.video) = Phone.intent(path)
    private fun store() = Sessions(File(context.filesDir, "sessions"))

    /** Three clips, one placed by hand on top of the others, one muted, parked in the middle of the result. */
    private fun Phone.edit(): List<Studio.Block> {
        waitUntil { a.probe != null }
        cut(30, 59); cut(90, 119); cut(5, 9)
        val s = a.studio
        s.remember(); s.move(1, 700_000); s.toRow(1, 0); s.toggleAudio(2); a.result.layers = true
        a.edited("a few edits"); waitUntil { a.mixed }
        drag(a.result, a.result.run { (position - 900_000) * scale }.toFloat())
        assertTrue(a.onResult)
        return s.blocks
    }

    private fun Phone.assertBack(rows: List<Studio.Block>, at: Long) {
        waitUntil { a.studio.blocks.isNotEmpty() && a.mixed }
        assertEquals(rows, a.studio.blocks); assertTrue(a.studio.edited && a.result.layers)
        assertTrue("looking at the result again", a.onResult)
        assertEquals(at, a.result.position); assertEquals(a.studio.runIndexAt(at), a.resultPlayer!!.exo.currentMediaItemIndex)
        assertEquals("the next clip gets a new number", 4, a.studio.nextId)
    }

    @Test fun androidEndsTheAppAndTheEditIsStillThere() {
        start()
        var rows = emptyList<Studio.Block>(); var id: String? = null; var at = 0L; var zoom = 0f
        ActivityScenario.launch<MainActivity>(video()).use { app ->
            app.onActivity { a -> Phone.on(a) { rows = edit(); id = a.sessionId; at = a.result.position; a.zoomTo(4.4f); zoom = a.timeline.zoom } }
            app.recreate() // stopped, its state kept, destroyed, and made anew: what Android does to an app it ended
            app.onActivity { a -> Phone.on(a) { assertBack(rows, at); assertEquals(id, a.sessionId); assertEquals(zoom, a.timeline.zoom); assertEquals(1, a.sessions.list().size) } }
        }
    }

    @Test fun aProjectGoesOnJustAsItWasLeft() {
        start()
        var rows = emptyList<Studio.Block>(); var at = 0L
        val copy = File(context.cacheDir, "holiday.mp4").also { File(DesktopEngine.video).copyTo(it, true) }
        ActivityScenario.launch<MainActivity>(video(copy.path)).use { app ->
            app.onActivity { a -> Phone.on(a) { rows = edit(); at = a.result.position } }
            app.moveToState(Lifecycle.State.CREATED) // minimized, then swiped away: nothing but the file is left
            assertTrue(store().list().single().onResult)
        }
        // Another day: another video is opened first, and is a project of its own at once.
        ActivityScenario.launch<MainActivity>(video()).use { app -> app.onActivity { a -> Phone.on(a) {
            waitUntil { a.probe != null }
            flush(); assertEquals(listOf(a.sessionId, a.sessions.list().last().id), a.sessions.list().map { it.id })
            projects(); settle(); shotSheet("23_projects")
            assertEquals(2, a.rows.rows.size); assertEquals("Only looked at", a.rows.rows[0].said); assertTrue(a.rows.rows[0].open)
            val row = a.rows.rows[1]
            val holiday = a.sessions.list().first { it.name == "holiday.mp4" }
            assertEquals(a.whenMade(holiday.createdMs), row.title); assertEquals("3 clips, layers", row.said); assertNull(row.retry)
            a.closeSheet(); cut(40, 50)
            projects()
            assertEquals("the last used first", listOf(File(DesktopEngine.video), copy), a.rows.rows.map { File(it.videos.single().path!!) })
            a.rows.rows[1].onClick!!(); assertBack(rows, at)
            settle(); shot("24_project_restored")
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
            assertTrue(a.studio.clips.isEmpty()); flush(); assertTrue("a project of its own", a.sessionId != null && a.sessionId != gone.id)
            assertEquals(rows, a.sessions.load(gone.id)!!.studio!!.rows)
            // The right one does, and the project remembers where it is now.
            a.restoreSession(gone); idle()
            shadowOf(a).receiveResult(shadowOf(a).nextStartedActivityForResult.intent, android.app.Activity.RESULT_OK, Intent().setData(Uri.fromFile(File(DesktopEngine.video))))
            assertBack(rows, at)
            flush(); assertEquals(Uri.fromFile(File(DesktopEngine.video)).toString(), a.sessions.load(gone.id)!!.video)

            // Hold removes it, at once; Undo brings it back, still the open one.
            projects()
            val n = a.rows.rows.size; val id = a.sessionId
            fun undo() = a.sheet!!.findViewById<View>(com.google.android.material.R.id.snackbar_action)!!.performClick()
            a.rows.rows[0].onHold!!(); flush(); assertEquals(n - 1, a.rows.rows.size); assertNull(a.sessionId)
            idle(); undo(); flush(); assertEquals(n, a.rows.rows.size); assertEquals(id, a.sessionId)
            a.rows.rows[0].onHold!!(); flush(); a.closeSheet()
            }}
            app.moveToState(Lifecycle.State.CREATED); app.moveToState(Lifecycle.State.RESUMED)
            app.onActivity { a -> Phone.on(a) {
                flush(); assertTrue("removed stays removed", a.sessions.list().none { it.studio?.edited == true })
                a.studio.toggleAudio(1); a.edited("#1 muted")
                flush(); assertTrue("until the edit goes on", a.sessions.list().any { it.studio?.edited == true })
            } }
        }
    }

    @Test fun aVideoIsAProjectFromTheMomentItIsOpened() {
        start()
        var id: String? = null
        ActivityScenario.launch<MainActivity>(video()).use { app ->
            app.onActivity { a -> Phone.on(a) { waitUntil { a.probe != null }; flush(); id = a.sessions.list().single().id; assertEquals(id, a.sessionId); at(77) } }
            app.recreate()
            app.onActivity { a -> Phone.on(a) {
                waitUntil { a.sessionId != null && a.currentFrame() == 77 }; flush()
                assertEquals("the same one, where it was left", id, a.sessions.list().single().id)
                cut(20, 30); tapClip(1); tap(R.id.bin); assertTrue(a.studio.blocks.isEmpty()); flush()
                assertEquals("kept without its only clip", id, a.sessions.list().single().id)
            } }
        }
    }

    /** A project remembers what was made of it. What failed runs again as it was asked for then, though the edit has moved on. */
    @Test fun failedAndCutShortWorkRunsAgain() {
        ExportTest.setUp()
        val ff = DesktopEngine(DesktopEngine.ffDir); var broken = true
        Phone.setUp(object : Engine by ff {
            override fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit) = ff.ffmpegStats(if (broken) listOf("-no_such_option", "1") + args else args, onStats)
            override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit) = ffmpegStats(args) { onProgressMs(it.timeMs) }
        })
        var id = ""
        fun Phone.made(): SavedSession.Job { waitUntil { !a.exporting && a.compressing == null }; flush(); return a.sessions.load(id)!!.jobs.last() }
        fun file(j: SavedSession.Job) = FakeMediaStore.files.getValue(Uri.parse(j.at.file))
        ActivityScenario.launch<MainActivity>(video()).use { app -> app.onActivity { a -> Phone.on(a) {
            waitUntil { a.sessionId != null }; id = a.sessionId!!
            cut(40, 44); cut(10, 19)
            a.save(); assertNotNull("known while it runs", Sessions.live)
            val failed = made()
            assertEquals(SavedSession.State.FAILED, failed.state(null)); assertTrue(failed.at.error, failed.at.error!!.contains("no_such_option"))
            assertEquals("a copy of what was asked for", listOf(40..44, 10..19), failed.clips.map { it.frames })
            for (c in 1..2) { tapClip(c); tap(R.id.bin) }; cut(100, 101) // the edit moves on
            projects(); settle(); shotSheet("25_try_again")
            assertEquals("Export failed", a.rows.rows.single().said)
            broken = false
            a.rows.rows[0].retry!!(); val done = made()
            assertEquals("the same job", failed.id, done.id); assertEquals(SavedSession.State.SAVED, done.state(null))
            assertEquals((40..44).toList() + (10..19), ExportTest.identify(file(done).path).first)
            assertEquals(file(done).length(), done.at.bytes); assertEquals(file(done).name, done.at.name)
            projects(); assertEquals(1, a.rows.rows.size); assertEquals("1 clip · 1 file saved", a.rows.rows[0].said); a.closeSheet()
            a.save(Compress.preset("h264q")); assertEquals(SavedSession.State.SAVED, made().state(null)); assertEquals("h264q", made().preset)
            assertEquals(2, a.sessions.load(id)!!.jobs.size)
        } } }
        // The app is killed in the middle of an export: all that is left is what was written when it began.
        val cut = store().load(id)!!.jobs.first().let { it.copy(id = "cut", stages = listOf(SavedSession.Stage(SavedSession.EXPORT, SavedSession.State.RUNNING))) }
        Sessions.io.submit { store().began(id, cut); Sessions.live = null }.get()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { app -> app.onActivity { a -> Phone.on(a) {
            val said = { a.findViewById<android.widget.TextView>(com.google.android.material.R.id.snackbar_text) }
            waitUntil { said() != null }
            assertTrue(said().text.toString().contains("cut short")); assertNull("told once", store().cutShort())
            projects()
            assertEquals("Export was cut short", a.rows.rows.single().said)
            a.rows.rows[0].retry!!(); waitUntil { a.exporting } // opens the project first
            made().let { assertEquals("cut", it.id); assertEquals(SavedSession.State.SAVED, it.state(null)); assertEquals(15, ExportTest.identify(file(it).path).first.size) }
            assertEquals("the edit itself is as it was", listOf(100..101), a.studio.clips.map { it.frames })
        } } }
    }

    @Test fun aProjectThatCantBeReadIsShownAndKept() {
        start()
        val f = File(context.filesDir, "sessions").apply { mkdirs() }.resolve("bad.json").apply { writeText("{\"crops_session\": 1, \"id\": \"bad\"") }
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { app -> app.onActivity { a -> Phone.on(a) {
            projects()
            a.rows.rows.single().let { assertEquals(a.getString(R.string.project_unreadable), it.title); assertTrue(it.details, it.details.startsWith("bad.json")); assertNull(it.onClick) }
            assertTrue(f.exists())
        } } }
    }
}
