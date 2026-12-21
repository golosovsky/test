package dev.crops

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * When a moment of a video was filmed: when filming started plus how far into the video the moment is.
 * Android-free, so the math is unit-tested on the desktop (TakenTest).
 *
 * When filming started: Android's MP4 writer (files tagged com.android.version, every phone camera video) stamps
 * creation_time when the recording STOPS and the file is written, so the start is creation_time − duration. The
 * S25 FE's clips show it: 20261220_210543.mp4 (named at 21:05:43 local) has creation_time 21:05:49 local and lasts
 * 4.73 s. Other files (and Crops' own one-clip exports) carry the start itself.
 *
 * - Snapshot of frame f: start + pts(f), to the microsecond (EXIF keeps milliseconds in SubSecTimeOriginal).
 * - Export of ONE clip a..b: start + pts(a). Several clips joined: the original's creation_time, unchanged.
 * - Compressed video: the original's creation_time, unchanged.
 * - Any artifact: its origin record carries the original's start and each clip's start, so its frames keep their
 *   true times even when the original is gone.
 *
 * pts(f) is the time the app shows for frame f (the player's position), so "2 s into the video" is exactly the
 * 0:02.000 on screen. MP4 stores creation time in whole seconds (the mvhd box), so a video's milliseconds are
 * cut by the container; a snapshot's are kept.
 */
object Taken {

    /** ffprobe's creation_time ("2026-12-20T20:05:49.000000Z") as microseconds since 1970 UTC; null if absent or unreadable. */
    fun parse(iso: String?): Long? {
        val s = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val t = runCatching { Instant.parse(s) }.getOrNull() ?: return null
        if (t.epochSecond == -2_082_844_800L) return null // 1904-01-01: MP4's "no date" (an all-zero mvhd)
        return Math.addExact(Math.multiplyExact(t.epochSecond, 1_000_000L), t.nano / 1000L)
    }

    /** Samsung's "com.samsung.android.utc_offset" ("+0100", "-0530", "+01:00") as minutes east of UTC. */
    fun utcOffsetMinutes(tag: String?): Int? {
        val m = Regex("""^([+-])(\d{2}):?(\d{2})$""").matchEntire(tag?.trim() ?: return null) ?: return null
        val minutes = m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()
        if (minutes > 18 * 60) return null
        return if (m.groupValues[1] == "-") -minutes else minutes
    }

    /** creation + offset, both in µs. A negative offset (a timestamp before the first frame) counts as 0. */
    fun plus(creationUs: Long, offsetUs: Long) = Math.addExact(creationUs, offsetUs.coerceAtLeast(0))

    /** Recording length as the container counts it: first frame to the end of the last one. */
    fun durationUs(pts: LongArray) = if (pts.isEmpty()) 0L else pts.last() - pts.first() + Export.frameUs(pts)

    /** When filming of [probe] started (see above), or null if the video has no creation time. */
    fun start(probe: Export.Probe): Long? {
        val o = probe.origin
        if (o?.kind == Origin.COMPRESS && o.takenUs != null) return o.takenUs // its stamp is the original's, unchanged
        val c = probe.creationUs ?: return null
        return if (probe.androidRecorder) c - durationUs(probe.pts) else c
    }

    /** When frame [frame] of [probe] was filmed, or null if unknown. An artifact answers from its origin record. */
    fun ofFrame(probe: Export.Probe, frame: Int): Long? {
        val o = probe.origin
        if (o?.takenUs != null && o.clipStartsUs.size == o.clips.size && o.total == probe.pts.size) {
            var first = 0 // the artifact's first frame of each clip
            o.clips.forEachIndexed { k, c ->
                val n = c.last - c.first + 1
                if (frame < first + n) return Math.addExact(o.takenUs, o.clipStartsUs[k] + (probe.pts[frame] - probe.pts[first]).coerceAtLeast(0))
                first += n
            }
        }
        return start(probe)?.let { plus(it, probe.pts[frame]) }
    }

    /** An export's creation time: one clip, when its first frame was filmed; a join of several keeps the original's. */
    fun ofExport(probe: Export.Probe, clips: List<IntRange>): Long? =
        if (clips.size == 1) ofFrame(probe, clips[0].first) else probe.creationUs

    /** For FFmpeg's -metadata creation_time: UTC with microseconds, "2026-12-20T20:05:51.533333Z". */
    fun iso(us: Long): String = ISO.format(instant(us))

    /** EXIF's three fields for a local time: "yyyy:MM:dd HH:mm:ss", milliseconds "SSS" and the offset "+01:00". */
    data class Exif(val dateTime: String, val subSec: String, val offset: String)

    /** [us] as EXIF local time at [offsetMinutes] east of UTC (the camera's own offset when the video has one). */
    fun exif(us: Long, offsetMinutes: Int): Exif {
        val local = instant(us).atOffset(ZoneOffset.ofTotalSeconds(offsetMinutes * 60))
        val off = Math.abs(offsetMinutes)
        return Exif(EXIF.format(local), "%03d".format(Locale.US, local.nano / 1_000_000),
            "%s%02d:%02d".format(Locale.US, if (offsetMinutes < 0) "-" else "+", off / 60, off % 60))
    }

    /** The offset to write: the video's own (Samsung records it), else the phone's time zone at that moment. */
    fun offsetFor(probe: Export.Probe, us: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()) =
        probe.utcOffsetMinutes ?: (zone.getOffset(Math.floorDiv(us, 1000L)) / 60_000)

    private fun instant(us: Long): Instant = Instant.ofEpochSecond(Math.floorDiv(us, 1_000_000L), Math.floorMod(us, 1_000_000L) * 1000L)

    private val ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'", Locale.US).withZone(ZoneOffset.UTC)
    private val EXIF = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.US)
}
