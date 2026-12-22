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
        store.delete("a"); assertEquals(listOf("b"), store.list().map { it.id }); assertNull(store.load("a"))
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
        // Another day: another video is opened first, and gets a session of its own only once something is marked.
        ActivityScenario.launch<MainActivity>(video()).use { app -> app.onActivity { a ->
            waitUntil { a.probe != null }
            assertNull(a.sessionId); assertEquals(1, a.sessions.list().size)
            a.findViewById<View>(R.id.tab_sessions).performClick(); settle(); shot(a, "23_sessions")
            val row = a.rows.rows.single()
            assertEquals("holiday.mp4", row.title); assertTrue(row.details, row.details.startsWith("3 clips · Studio timeline · "))
            a.findViewById<View>(R.id.tab_crops).performClick(); mark(a, 40, 50)
            a.findViewById<View>(R.id.tab_sessions).performClick(); idle()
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
            assertTrue(a.session.clips.isEmpty()); assertNull(a.sessionId); assertEquals(rows, a.sessions.load(gone.id)!!.studio!!.rows)
            // The right one does, and the session remembers where it is now.
            a.restoreSession(gone); idle()
            shadowOf(a).receiveResult(shadowOf(a).nextStartedActivityForResult.intent, android.app.Activity.RESULT_OK, Intent().setData(Uri.fromFile(File(DesktopEngine.video))))
            assertBack(a, rows)
            a.showSessions(); assertEquals(Uri.fromFile(File(DesktopEngine.video)).toString(), a.sessions.load(gone.id)!!.video)

            // Hold, Remove.
            val n = a.rows.rows.size
            a.findViewById<View>(R.id.tab_sessions).performClick(); idle()
            a.rows.rows.first { it.title == File(DesktopEngine.video).name }.onHold!!(); idle()
            (org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.appcompat.app.AlertDialog).getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); idle()
            assertEquals(n - 1, a.rows.rows.size)
            }
            app.moveToState(Lifecycle.State.CREATED); app.moveToState(Lifecycle.State.RESUMED)
            app.onActivity { a ->
                assertTrue("removed stays removed", a.sessions.list().none { it.studio != null })
                a.studio!!.toggleAudio(1); a.studioTimeline.onEdited("#1 on")
                a.showSessions(); assertTrue("until the edit goes on", a.sessions.list().any { it.studio != null })
            }
        }
    }

    @Test fun nothingMarkedIsNothingSaved() {
        start()
        ActivityScenario.launch<MainActivity>(video()).use { app ->
            app.onActivity { a -> waitUntil { a.probe != null } }
            app.moveToState(Lifecycle.State.CREATED); app.moveToState(Lifecycle.State.RESUMED)
            app.onActivity { a ->
                assertTrue(a.sessions.list().isEmpty())
                a.mark(); a.showSessions(); assertEquals("an IN alone is already kept", a.currentFrame(), a.sessions.list().single().pendingIn)
                a.mark(); a.session.remove(1); a.findViewById<View>(R.id.tab_studio).performClick(); a.showSessions()
                assertTrue("its only clip removed", a.sessions.list().isEmpty())
            }
        }
    }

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
