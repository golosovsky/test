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
    }
}
