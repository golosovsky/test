package dev.crops

import android.content.ClipboardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LogCopyTest {
    /** A log too long for the clipboard loses Android's chatter, not the app's own first lines. */
    @Test fun aLongLogKeepsTheAppsLines() {
        val c = ApplicationProvider.getApplicationContext<Context>()
        fun clip() = c.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        val noise = "12-21 22:06:12.258 16716 16883 W Codec2Client: query -- param skipped: index = 1610614821.\n"
        val ours = listOf("12-21 22:06:01.000 16716 16716 I crops   : launch", "12-21 22:06:02.000 16716 16738 E MediaCodec: it broke",
            "12-21 22:06:03.000 16716 16716 D EventLogger: seek", "12-21 22:06:04.000 16716 16716 D StudioEvents: videoEnabled")
        val text = ours.joinToString("") { it + "\n" + noise.repeat(2_000) }
        assertTrue(Library.copy(c, "log", text) > 0)
        assertEquals(ours, clip().lines().drop(1))
        assertEquals("a short log is copied whole", 0, Library.copy(c, "log", ours[0] + "\n" + noise))
        assertEquals(ours[0] + "\n" + noise, clip())
        // Too long even so: the first lines say what the phone is, the last what just happened.
        val many = (1..10_000).map { "12-21 22:06:04.000 16716 16716 I crops   : pause: strip $it ms, f1 by the clock, f2 on screen" }
        Library.copy(c, "log", (ours + many).joinToString("\n"))
        clip().lines().let { l -> assertEquals(ours[0], l[1]); assertEquals(many.last(), l.last()); assertTrue("${clip().length}", clip().length < Library.CLIP_MAX + 200)
            assertTrue("whole lines only", l.drop(1).all { it == "[…]" || it in ours || it in many }) }
    }

    /** Every line of the app begins with its topic, "pause: …": one grep finds all there is about it (tools/log.sh). The topics are listed in the README. */
    @Test fun everyLineBeginsWithItsTopic() {
        val told = Regex("- `([a-z]+):`").findAll(File("../README.md").readText().substringAfter("\n## Logs").substringBefore("\n## ")).map { it.groupValues[1] }.toSet()
        val used = sortedSetOf<String>()
        for (f in File("src/main/java/dev/crops").listFiles()!!) f.readLines().forEachIndexed { i, line ->
            val calls = Regex("""Log\.[iwe]\(TAG, """).findAll(line).count()
            if (calls == 0 || "Log.i(TAG, \"\$what: \$" in line || "Log.i(TAG, \"\$what: \${(" in line) return@forEachIndexed // topic given by the caller: Device.say, timed
            val topics = Regex("""Log\.[iwe]\(TAG, [^"]*"([a-z]+): """).findAll(line).map { it.groupValues[1] }.toList()
            assertEquals("${f.name}:${i + 1} has no topic: $line", calls, topics.size); used += topics
        }
        assertEquals("the README lists them", used, told.intersect(used)); println("topics: $used")
    }

    @Test fun ffmpegIsToldInWholeLines() {
        val said = mutableListOf<String>(); val l = FfmpegLines { said += it }
        listOf("  Duration: ", "00:03:12.45", ", start: ", "0.000000", "\n", "\n", "frame=   25 fps=0.0 q=-0.0 size=1KiB\r", "frame=   60 fps=0.0 Lsize=     510KiB\nbench: utime=0.131s stime=0.193s rtime=0.256s\nbench: max", "rss=503732KiB\n", "end").forEach(l::add)
        assertEquals(listOf("  Duration: 00:03:12.45, start: 0.000000", "frame=   60 fps=0.0 Lsize=     510KiB", "bench: utime=0.131s stime=0.193s rtime=0.256s", "bench: maxrss=503732KiB"), said)
        assertEquals(", cpu 0.13 + 0.19 s, 492 MB", FfmpegLines.cost(said.joinToString("\n"))); assertEquals("", FfmpegLines.cost("no such file"))
    }
}
