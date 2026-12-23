package dev.crops

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File
import java.nio.ByteBuffer

/**
 * The owner's rule: every file Crops makes is dated when its video was filmed, never when it was cut, so that Google Photos and
 * Gallery put it where it belongs. One clip has the moment of its first frame, anything else the original's own date.
 *
 * Checked on every file that any UI or work test saves ([Phone.on], WorkTest), however it was made: a new way to save can't forget it.
 * The bytes are read here, not through FFmpeg or the app: an MP4 has up to three places per track for a date, and which one
 * another app reads isn't ours to choose.
 */
object Dates {
    private val ff by lazy { DesktopEngine(DesktopEngine.ffDir) }
    /** The reference videos, any of which a file may be made of. */
    private val sources by lazy { File(DesktopEngine.video).parentFile!!.listFiles { f -> f.extension == "mp4" }!!.associateWith { it.path.let { p -> Export.parseProbe(ff.ffprobe(Export.probeStreamsArgs(p)), ff.ffprobe(Export.probeFramesArgs(p)))!! } } }
    private fun start(p: Export.Probe) = p.creationUs!! - (p.pts.last() - p.pts.first() + Export.frameUs(p.pts))
    private val checked = HashSet<String>()

    fun assertAll() = FakeMediaStore.files.forEach { (uri, f) ->
        if (uri !in FakeMediaStore.pending && f.exists() && f.parentFile!!.name != "logs" && checked.add(f.path)) assertDated(uri, f)
    }

    private fun assertDated(uri: Uri, f: File) {
        val taken = FakeMediaStore.taken[f]; assertNotNull("${f.name}: Gallery isn't told when it was filmed", taken)
        // Its own video, if its name or its origin says which; of several, the first seen in it.
        val made = if (f.extension == "mp4") Export.parseProbe(ff.ffprobe(Export.probeStreamsArgs(f.path)), "0\n")!!.origin else null
        val named = sources.keys.firstOrNull { f.name.startsWith(it.nameWithoutExtension) || made?.source == Uri.fromFile(it).toString() }
        val p = sources.getValue(named ?: File(DesktopEngine.video)); val stamp = p.creationUs!!; val start = start(p)
        assertTrue("${f.name}: $taken is while it was filmed, ${start / 1000}..${stamp / 1000}", taken!! / 1000 in start / 1_000_000..stamp / 1_000_000)
        when (f.extension) {
            "mp4" -> {
                val dates = mp4Dates(f)
                assertEquals("${f.name}: a date for the file and two for each track", setOf("mvhd", "tkhd", "mdhd"), dates.map { it.first }.toSet())
                dates.forEach { (box, s) -> assertEquals("${f.name}: $box", taken / 1000, s) }
                val o = made
                if (o == null || sources.keys.any { o.source == Uri.fromFile(it).toString() }) {
                    val exact = if (o?.clips?.size == 1 && o.kind != Origin.COMPRESS) start + p.pts[o.clips[0].first] else stamp
                    assertEquals("${f.name}: of ${o?.kind} ${o?.clips}", exact / 1_000_000, taken / 1000) // MP4 keeps whole seconds, so a smaller copy has no more
                }
            }
            "png" -> {
                val e = android.media.ExifInterface(f.path); val t = Taken.exif(taken * 1000, 60) // the camera's own offset, +01:00
                for (tag in listOf(android.media.ExifInterface.TAG_DATETIME, android.media.ExifInterface.TAG_DATETIME_ORIGINAL, android.media.ExifInterface.TAG_DATETIME_DIGITIZED))
                    assertEquals("${f.name}: $tag", t.dateTime, e.getAttribute(tag))
                assertEquals(t.subSec, e.getAttribute(android.media.ExifInterface.TAG_SUBSEC_TIME_ORIGINAL)); assertEquals("+01:00", e.getAttribute(android.media.ExifInterface.TAG_OFFSET_TIME_ORIGINAL))
            }
            else -> error("${f.name}: a new kind of file; say here when it was filmed ($uri)")
        }
    }

    /** Creation and modification time of the movie, and of each track and its media, in seconds since 1970. */
    private fun mp4Dates(f: File): List<Pair<String, Long>> {
        val b = ByteBuffer.wrap(f.readBytes()); val out = mutableListOf<Pair<String, Long>>()
        fun walk(from: Int, to: Int) {
            var at = from
            while (at + 8 <= to) {
                var size = b.getInt(at).toLong() and 0xffffffffL; val type = String(b.array(), at + 4, 4, Charsets.ISO_8859_1); var head = 8
                if (size == 1L) { size = b.getLong(at + 8); head = 16 }
                check(size >= head) { "$f: box $type of $size bytes" }
                val body = at + head
                when (type) {
                    "moov", "trak", "mdia" -> walk(body, (at + size).toInt())
                    "mvhd", "tkhd", "mdhd" -> for (i in 0..1)
                        out += type to (if (b.get(body).toInt() == 1) b.getLong(body + 4 + 8 * i) else b.getInt(body + 4 + 4 * i).toLong() and 0xffffffffL) - 2_082_844_800L
                }
                at = (at + size).toInt()
            }
        }
        walk(0, b.capacity())
        return out
    }
}
