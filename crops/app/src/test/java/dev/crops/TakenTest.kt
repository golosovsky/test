package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.TimeZone

/**
 * The "when was this filmed" math for snapshots, exports and compressed videos. Every expected value is written out
 * by hand (not computed with the code under test), and the cross-checks use java.time independently.
 */
class TakenTest {

    private fun us(iso: String) = Taken.parse(iso)!!
    /** A probe whose frame [i] is at [ptsUs][i], filmed at [created]. */
    private fun probe(created: String?, vararg ptsUs: Long, offset: Int? = null) =
        Export.Probe(ptsUs, 1080, "hevc_mediacodec", true, creationUs = created?.let { Taken.parse(it) }, utcOffsetMinutes = offset)

    // ---- the user's example: filmed 1 Oct 1991, 20:00; snapshot 2 s in -> 20:00:02 ----

    @Test fun snapshotTwoSecondsIn() {
        val p = probe("1991-10-01T20:00:00.000000Z", 0, 1_000_000, 2_000_000)
        assertEquals("1991-10-01T20:00:02.000000Z", Taken.iso(Taken.ofFrame(p, 2)!!))
        assertEquals(Taken.Exif("1991:10:01 20:00:02", "000", "+00:00"), Taken.exif(Taken.ofFrame(p, 2)!!, 0))
    }

    @Test fun snapshotKeepsMilliseconds() {
        val p = probe("1991-10-01T20:00:00.000000Z", 0, 2_533_333)
        assertEquals("1991-10-01T20:00:02.533333Z", Taken.iso(Taken.ofFrame(p, 1)!!))
        assertEquals("533", Taken.exif(Taken.ofFrame(p, 1)!!, 0).subSec) // milliseconds are cut, never rounded up
        assertEquals("999", Taken.exif(us("2000-01-01T00:00:00.999999Z"), 0).subSec)
    }

    @Test fun frameZeroIsTheCreationTimeExactly() {
        val p = probe("2026-12-20T20:05:49.000000Z", 0, 33_333)
        assertEquals("2026-12-20T20:05:49.000000Z", Taken.iso(Taken.ofFrame(p, 0)!!))
    }

    @Test fun carriesAcrossEveryBoundary() {
        // second, minute, hour, day, month and year all roll over together
        assertEquals("2000-01-01T00:00:00.100000Z", Taken.iso(Taken.plus(us("1999-12-31T23:59:59.900000Z"), 200_000)))
        // leap day exists in 2024, not in 2023 or 1900; 2000 is a leap year
        assertEquals("2024-02-29T00:00:00.500000Z", Taken.iso(Taken.plus(us("2024-02-28T23:59:59.000000Z"), 1_500_000)))
        assertEquals("2023-03-01T00:00:00.500000Z", Taken.iso(Taken.plus(us("2023-02-28T23:59:59.000000Z"), 1_500_000)))
        assertEquals("1900-03-01T00:00:00.000000Z", Taken.iso(Taken.plus(us("1900-02-28T23:59:59.000000Z"), 1_000_000)))
        assertEquals("2000-02-29T00:00:00.000000Z", Taken.iso(Taken.plus(us("2000-02-28T23:59:59.000000Z"), 1_000_000)))
        // a two-hour video: 2 h 3 min 4.005 s in
        assertEquals("2026-12-20T22:08:53.005000Z", Taken.iso(Taken.plus(us("2026-12-20T20:05:49.000000Z"), (2 * 3600 + 3 * 60 + 4) * 1_000_000L + 5_000)))
    }

    @Test fun beforeNineteenSeventy() {
        // negative epoch times: floor, not truncation, so the fraction stays right
        assertEquals("1969-12-31T23:59:59.750000Z", Taken.iso(us("1969-12-31T23:59:59.750000Z")))
        assertEquals("1970-01-01T00:00:00.250000Z", Taken.iso(Taken.plus(us("1969-12-31T23:59:59.750000Z"), 500_000)))
        assertEquals(Taken.Exif("1969:12:31 23:59:59", "750", "+00:00"), Taken.exif(us("1969-12-31T23:59:59.750000Z"), 0))
    }

    @Test fun everyFrameMatchesJavaTime() {
        // An independent cross-check over a real-looking frame grid (30 fps, irregular phone timestamps).
        val start = LocalDateTime.of(1991, 10, 1, 20, 0).toInstant(ZoneOffset.UTC)
        val pts = LongArray(5000) { i -> i * 33_333L + (i % 7) * 11L }
        val p = Export.Probe(pts, 1080, "hevc_mediacodec", true, creationUs = start.epochSecond * 1_000_000)
        for (i in pts.indices) {
            val expected = start.plusNanos(pts[i] * 1000)
            assertEquals(expected.toString().let { if (it.contains('.')) it else it.replace("Z", ".000000Z") }.padFraction(), Taken.iso(Taken.ofFrame(p, i)!!))
        }
    }

    private fun String.padFraction(): String { // java.time prints the shortest fraction; ours always has 6 digits
        val dot = indexOf('.'); return substring(0, dot + 1) + substring(dot + 1, length - 1).padEnd(6, '0') + "Z"
    }

    // ---- exports and compressed videos ----

    @Test fun exportOfOneClipStartsAtItsFirstFrame() {
        val p = probe("1991-10-01T20:00:00.000000Z", 0, 1_000_000, 2_000_000, 3_000_000)
        assertEquals("1991-10-01T20:00:02.000000Z", Taken.iso(Taken.ofExport(p, listOf(2..3))!!))
    }

    @Test fun exportOfSeveralClipsKeepsTheOriginalTime() {
        val p = probe("1991-10-01T20:00:00.000000Z", 0, 1_000_000, 2_000_000, 3_000_000)
        assertEquals("1991-10-01T20:00:00.000000Z", Taken.iso(Taken.ofExport(p, listOf(2..3, 0..1))!!))
        assertEquals("1991-10-01T20:00:00.000000Z", Taken.iso(Taken.ofExport(p, listOf(1..1, 2..2))!!))
    }

    @Test fun noCreationTimeMeansNoneIsInvented() {
        val p = probe(null, 0, 1_000_000)
        assertNull(Taken.ofFrame(p, 1)); assertNull(Taken.ofExport(p, listOf(0..1))); assertNull(Taken.ofExport(p, listOf(0..0, 1..1)))
        assertNull(Taken.parse("")); assertNull(Taken.parse("not a date")); assertNull(Taken.parse(null))
        assertNull("MP4's zero date", Taken.parse("1904-01-01T00:00:00.000000Z"))
    }

    @Test fun negativeTimestampsCountAsTheStart() {
        val p = probe("2026-12-20T20:05:49.000000Z", -20_000, 13_333)
        assertEquals("2026-12-20T20:05:49.000000Z", Taken.iso(Taken.ofFrame(p, 0)!!))
    }

    // ---- local time for EXIF ----

    @Test fun samsungUtcOffsetTag() {
        assertEquals(60, Taken.utcOffsetMinutes("+0100"))
        assertEquals(-330, Taken.utcOffsetMinutes("-0530"))
        assertEquals(345, Taken.utcOffsetMinutes("+05:45"))
        assertEquals(0, Taken.utcOffsetMinutes("+0000"))
        assertNull(Taken.utcOffsetMinutes("0100")); assertNull(Taken.utcOffsetMinutes("+2500")); assertNull(Taken.utcOffsetMinutes(null))
    }

    @Test fun exifIsLocalTimeWithItsOffset() {
        // 20:05:49.5 UTC filmed at UTC+1 is 21:05:49.500 local
        assertEquals(Taken.Exif("2026:12:20 21:05:49", "500", "+01:00"), Taken.exif(us("2026-12-20T20:05:49.500000Z"), 60))
        // -05:30 crosses back into the previous day
        assertEquals(Taken.Exif("2026:12:31 18:30:00", "000", "-05:30"), Taken.exif(us("2027-01-01T00:00:00.000000Z"), -330))
        // +14:00 crosses forward into the next year
        assertEquals(Taken.Exif("2027:01:01 13:59:59", "999", "+14:00"), Taken.exif(us("2026-12-31T23:59:59.999000Z"), 14 * 60))
    }

    @Test fun offsetComesFromTheVideoElseThePhone() {
        val t = us("2026-07-01T12:00:00.000000Z")
        assertEquals(60, Taken.offsetFor(probe("2026-07-01T12:00:00Z", 0, offset = 60), t, TimeZone.getTimeZone("America/New_York")))
        // no tag: the phone's zone at that moment, summer time included
        assertEquals(-240, Taken.offsetFor(probe("2026-07-01T12:00:00Z", 0), t, TimeZone.getTimeZone("America/New_York")))
        assertEquals(-300, Taken.offsetFor(probe("2026-01-01T12:00:00Z", 0), us("2026-01-01T12:00:00Z"), TimeZone.getTimeZone("America/New_York")))
    }

    @Test fun parsesWhatFfprobePrints() {
        assertEquals(1_766_261_149_000_000L, us("2025-12-20T20:05:49.000000Z"))
        assertEquals(us("2025-12-20T20:05:49Z"), us("2025-12-20T20:05:49.000000Z"))
        assertEquals("2025-12-20T20:05:49.123456Z", Taken.iso(us("2025-12-20T20:05:49.123456Z")))
    }
}
