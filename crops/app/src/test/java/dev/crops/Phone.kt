package dev.crops

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.view.drawToBitmap
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowLog
import java.io.File
import java.time.Duration

/**
 * The real activity in a hand: everything the UI tests do goes through a finger, and [touches] counts how often it came
 * down, which is what the design promises (README's table). Time is Android's own, moved on by [pass].
 */
class Phone(val a: MainActivity) {
    var touches = 0
    val d = a.resources.displayMetrics.density

    fun <T : View> v(id: Int): T = a.findViewById(id)
    fun text(id: Int) = v<TextView>(id).text.toString()
    fun shown(id: Int) = v<View>(id).isShown

    /** One frame passes. The screen refreshes with Android's clock ([on]), so a clock that stands still draws nothing. */
    fun idle() = pass(16)
    fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    fun settle() { repeat(15) { idle(); Thread.sleep(20) }; waitUntil(60_000) { a.thumbs?.busy != true } }

    /** [step]: also move Android's clock by this many ms per check, for playback. */
    fun waitUntil(timeoutMs: Long = 30_000, step: Long = 0, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            if (step > 0) { pass(step); Thread.sleep(step) } else { idle(); Thread.sleep(10) }
        }
        idle()
    }

    /** A finger on [v]: down at [x0], [y0], [hold] ms still, then to [x1], [y1], [wait] ms there, and up. [during] sees the screen just before. */
    fun finger(v: View, x0: Float, y0: Float, x1: Float = x0, y1: Float = y0, hold: Long = 0, wait: Long = 0, up: Boolean = true, during: () -> Unit = {}) {
        assertTrue("$v can be touched", v.isShown)
        touches++
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, x: Float, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, x0, y0)
        if (hold > 0) pass(hold)
        if (x1 != x0 || y1 != y0) {
            for (i in 1..40) { pass(16); send(MotionEvent.ACTION_MOVE, x0 + (x1 - x0) * i / 40, y0 + (y1 - y0) * i / 40) }
            repeat(8) { pass(16); send(MotionEvent.ACTION_MOVE, x1, y1) } // at rest: no fling
        }
        if (wait > 0) pass(wait)
        during()
        if (up) send(MotionEvent.ACTION_UP, x1, y1)
        pass(32)
    }

    /** A clip as long as the shutter is held: at least [frames]. */
    fun held(frames: Int = 6) = a.shutter.let { s -> finger(s, s.width / 2f, s.height / 2f, hold = 300) { val from = a.began!!; waitUntil(step = 10) { a.currentFrame() > from + frames } } }
    fun tap(v: View, x: Float = v.width / 2f, y: Float = v.height / 2f) { finger(v, x, y); pass(100) }
    fun tap(id: Int) = tap(v<View>(id))
    /** Drag [v] from its middle, slowly. What Android's touch slop swallows is added, for views that wait for it. */
    fun drag(v: View, dx: Float, dy: Float = 0f) { finger(v, v.width / 2f, v.height / 2f, v.width / 2f + dx, v.height / 2f + dy); idle() }

    /** The strip in view, with its white line on frame [f], without a finger. */
    fun at(f: Int) { a.focus(false); a.player.seekTo(Export.ms(a.probe!!.pts, f)); waitUntil { a.currentFrame() == f && a.frameUnderPlayhead() == f } }
    fun ms(f: Int) = Export.ms(a.probe!!.pts, f)

    /** A clip with the shutter: hold at frame [from], slide up to lock, go to [to], tap. */
    fun cut(from: Int, to: Int): Int {
        at(from)
        val s = a.shutter
        finger(s, s.width / 2f, s.height / 2f, y1 = s.height / 2f - 60 * d, hold = 300)
        assertEquals(Shutter.State.LOCKED, s.state); assertEquals(from, a.began)
        at(to); tap(s)
        assertEquals(minOf(from, to)..maxOf(from, to), a.studio.clips.maxBy { it.id }.frames)
        return a.studio.clips.maxOf { it.id }
    }

    /** Where clip [id] is on the result: a point in its row's middle, [us] after its start. */
    fun spot(id: Int, us: Long = 100_000) = a.studio.run { a.result.xOf(start(block(id)) + us) } to rowY(id)
    fun rowY(id: Int) = a.result.run { rowOnScreen(if (layers) a.studio.blocks.indexOfFirst { it.id == id } else 0).let { (t, b) -> (t + b) / 2 } }
    fun tapClip(id: Int, us: Long = 100_000) = spot(id, us).let { (x, y) -> tap(a.result, x, y) }

    /** Save, in one touch: press the button, slide up to [name], let go. [seen] sees the menu with that choice lit. */
    fun save(name: String, seen: () -> Unit = {}) {
        val b = v<View>(R.id.save); val y = b.height / 2f
        finger(b, b.width / 2f, y, hold = 50, up = false)
        val i = a.ways.ways.indexOfFirst { it.name == name }; assertTrue("$name in ${a.ways.ways.map { it.name }}", i >= 0)
        val to = y - (SaveMenu.START_DP + SaveMenu.STEP_DP * (i + 0.5f)) * d
        touches-- // still the same finger
        slide(b, b.width / 2f, y, to) { assertEquals(i, a.ways.hot); seen() }
    }
    private fun slide(v: View, x: Float, from: Float, to: Float, during: () -> Unit) {
        touches++
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        for (i in 1..12) { pass(16); send(MotionEvent.ACTION_MOVE, from + (to - from) * i / 12) }
        during()
        send(MotionEvent.ACTION_UP, to); pass(32)
    }
    fun saved(): File {
        waitUntil(120_000) { Work.running == null && WorkService.title == null }
        return FakeMediaStore.files.getValue(a.lastSaved ?: error("failed: ${a.card.said()}"))
    }

    /** What the card says, line by line. */
    fun JobCard.said() = if (!isShown) "nothing" else listOf(R.id.stage_name, R.id.stage_state).let { ids ->
        (0 until childCount).map { getChildAt(it) }.filter { it.isShown }.mapNotNull { row -> ids.mapNotNull { row.findViewById<TextView>(it)?.text }.joinToString(": ").ifEmpty { (row as? TextView)?.text?.toString() } }.joinToString("; ")
    }

    /** Everything written so far is in its file, and what waited for it on the screen is done. */
    fun flush() { idle(); Sessions.io.submit {}.get(); idle() }
    /** The list of projects: the start screen if that is there, else the sheet. */
    fun projects() { if (!a.starting) { a.closeSheet(); tap(R.id.project) }; flush() }
    /** What a project's row says of it, below when it was made. */
    val ProjectRow.said get() = details.lines().let { (made, what) -> assertTrue(made, made.startsWith("Made ")); what }

    fun shot(name: String, root: View = a.window.decorView) =
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { root.drawToBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    /** The open sheet, by itself: a screenshot shows one window. */
    fun shotSheet(name: String) = shot(name, a.sheet!!.window!!.decorView)

    /** A snapshot: lossless PNG of the exact frame, full size and upright, dated (EXIF and MediaStore) when it was filmed. */
    fun assertSnapshot(png: File, frame: Int) {
        val p = ExportTest.probe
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
    fun assertAllTilesExact() {
        for (i in 0 until a.strip.childCount) {
            val v = a.strip.getChildAt(i)
            val frame = a.timeline.firstFrame(a.strip.getChildAdapterPosition(v))
            val shown = (v.findViewById<android.widget.ImageView>(R.id.thumb).drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            assertTrue("tile for frame $frame shows its exact thumbnail (cached: ${a.thumbs!![frame] != null}, shown: $shown)",
                shown != null && shown === a.thumbs!![frame])
        }
    }

    /** Turn the zoom wheel by [detents] with a finger: positive = finer (finger moves left). */
    fun turnWheel(detents: Int) { // the ring stays where it is let go: add what Android's touch slop swallows
        val slop = 18 * d * Integer.signum(detents); val v = v<View>(R.id.zoom_wheel)
        finger(v, v.width / 2f, v.height / 2f, v.width / 2f - detents * a.resources.getDimensionPixelSize(R.dimen.wheel_step) - slop)
        pass(400) // the magnet, when it stopped next to a detent
    }

    companion object {
        val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()
        fun setUp(engine: Engine = DesktopEngine(DesktopEngine.ffDir)) {
            assumeTrue("set FFMPEG_DIR and CROPS_TEST_VIDEO to run", DesktopEngine.available)
            Engine.instance = engine
            ShadowLog.stream = System.out // the app's Logcat lines appear in the test output
            Library.liveLog = { ShadowLog.getLogs().joinToString("\n") { "${it.tag}: ${it.msg}" } } // no logcat binary on the JVM
            Robolectric.setupContentProvider(FakeMediaStore::class.java, MediaStore.AUTHORITY)
        }
        /**
         * [test] with a finger on [a], at 60 frames a second of Android's clock. Without that, each frame asked for moves the clock
         * on, and scrolling at the edge never ends; but only so can a window open, so it is that way before and after.
         */
        fun on(a: MainActivity, test: Phone.() -> Unit) {
            frames(true, 16)
            val phone = Phone(a)
            try { phone.test(); Dates.assertAll() } finally { frames(false, 1); phone.pass(64) } // a frame still under way arrives; it would block the next window
        }
        private fun frames(clocked: Boolean, ms: Long) { ShadowChoreographer.setPaused(clocked); ShadowChoreographer.setFrameDelay(Duration.ofMillis(ms)) }
        fun intent(path: String = DesktopEngine.video) = Intent(Intent.ACTION_VIEW, Uri.fromFile(File(path)), context, MainActivity::class.java)

        /** The app with the reference clip open, ready for a finger. */
        fun open(path: String = DesktopEngine.video, engine: Engine = DesktopEngine(DesktopEngine.ffDir), test: Phone.() -> Unit) {
            setUp(engine)
            ActivityScenario.launch<MainActivity>(intent(path)).use { app -> app.onActivity { a -> on(a) { waitUntil { a.probe != null && a.sessionId != null }; test() } } }
        }
    }
}
