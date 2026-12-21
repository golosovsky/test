package dev.crops

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * When a moment of a video was filmed: the video's own creation time plus how far into the video the moment is.
 * Android-free, so the math is unit-tested on the desktop (TakenTest).
 *
 * - Snapshot of frame f: creation + pts(f), to the microsecond (EXIF keeps milliseconds in SubSecTimeOriginal).
 * - Export of ONE clip a..b: creation + pts(a). Several clips joined: the original's creation time.
 * - Compressed video: the original's creation time.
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

    /** When frame [frame] of [probe] was filmed, or null if the video has no creation time. */
    fun ofFrame(probe: Export.Probe, frame: Int): Long? = probe.creationUs?.let { plus(it, probe.pts[frame]) }

    /** An export's creation time: one clip starts at its first frame; a join of several keeps the original's. */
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
