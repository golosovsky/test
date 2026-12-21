package dev.crops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/** The Studio timeline's rules, checked against brute force, and its audio mix through the real FFmpeg. */
class StudioTest {
    /** Irregular frame times, like the phone's. */
    private val pts = LongArray(300) { it * 33_333L + (it % 5) * 400 }
    private fun studio(vararg clips: IntRange) = Studio(pts, clips.mapIndexed { i, c -> Session.Clip(i + 1, c.first, c.last) })

    @Test fun clipsStartBackToBackInTheOrderGiven() {
        val s = studio(100..129, 0..9, 299..299)
        assertEquals(0L, s.start(s.blocks[0]))
        s.blocks.zipWithNext { a, b -> assertEquals(s.end(a), s.start(b)) }
        assertEquals(listOf(1, 2, 3), s.runs().map { it.block!!.id })
        assertEquals(pts[130] - pts[100] + pts[10] + Export.frameUs(pts), s.length)
    }

    @Test fun movingStopsWhenTheFirstEdgeReachesZeroAndKeepsSync() {
        val s = studio(100..129)
        s.trimAudio(1, pts[90], pts[110]); s.settle() // sound starts 10 frames before the picture
        s.move(1, 2_000_000)
        val gap = s.videoFrom(s.block(1)) - s.audioFrom(s.block(1))
        assertEquals(pts[100] - pts[90], gap)
        s.move(1, -99_000_000)
        assertEquals(0L, s.audioFrom(s.block(1)))
        assertEquals(gap, s.videoFrom(s.block(1)))
        s.trimVideo(1, 80, 129); s.settle() // now the picture is first
        s.move(1, -1)
        assertEquals(0L, s.videoFrom(s.block(1)))
    }

    @Test fun trimmingHasWallsAtTheSourcesEndsAndNeverEmptiesABar() {
        val s = studio(100..129)
        s.trimVideo(1, -5, 129); assertEquals(0..129, s.block(1).video)
        s.trimVideo(1, 0, 9999); assertEquals(0..299, s.block(1).video)
        s.trimVideo(1, 500, 299); assertEquals(299..299, s.block(1).video)
        s.trimVideo(1, 299, 10); assertEquals("the right edge stops at the left one", 299..299, s.block(1).video)
        val end = pts.last() + Export.frameUs(pts)
        s.trimAudio(1, -1, 99_000_000); s.block(1).let { assertEquals(0L to end, it.audioFrom to it.audioTo) }
        s.trimAudio(1, end + 5, end); s.block(1).let { assertEquals(Export.frameUs(pts), it.audioTo - it.audioFrom) }
    }

    @Test fun growingTheFirstClipLeftPushesEverythingRight() {
        val s = studio(100..129, 0..9)
        val second = s.start(s.block(2))
        s.trimVideo(1, 90, 129)
        assertTrue(s.start(s.block(1)) < 0)
        s.settle()
        assertEquals(0L, s.start(s.block(1)))
        assertEquals(second + pts[100] - pts[90], s.start(s.block(2)))
    }

    @Test fun draggingUpPutsAClipOnTop() {
        val s = studio(0..59, 100..129)
        s.move(2, -1_000_000)
        fun seen() = s.frameAt(s.videoFrom(s.block(2)))!!.first
        assertTrue("the top row covers it", seen() < 60)
        s.toRow(2, 0)
        assertEquals(100, seen())
        s.toRow(2, 99); assertEquals(listOf(1, 2), s.blocks.map { it.id })
    }

    @Test fun edgesCatchOnEachOtherTheStartAndTheWhiteLine() {
        val s = studio(0..59, 100..129); val near = 100_000L
        val end = s.end(s.block(1))
        s.move(2, 900_000)
        assertEquals("40 ms short of clip 1's end", end, s.place(2, s.block(2).offset - 860_000, 0, near))
        assertEquals(end, s.start(s.block(2)))
        assertEquals("its right edge catches the white line", 9_000_000L, s.place(2, 9_050_000 - (s.end(s.block(2)) - s.block(2).offset), 9_000_000, near))
        assertEquals(9_000_000L, s.end(s.block(2)))
        assertEquals("too far from anything", null, s.place(2, s.block(2).offset - 1_500_000, 0, near))
        s.place(2, -99_000_000, 0, near); assertEquals("the wall", 0L, s.start(s.block(2)))
    }

    @Test fun trimmingByHandLandsOnFramesAndCatches() {
        val s = studio(0..59, 100..129)
        val from = s.videoFrom(s.block(2))
        assertEquals(null, s.trim(2, Studio.Edge.VIDEO_OUT, s.videoTo(s.block(2)) + 340_000, 0, 10_000))
        assertEquals("ten frames more", 100..139, s.block(2).video)
        assertEquals("only that edge moved", from, s.videoFrom(s.block(2)))
        assertEquals(pts[130], s.block(2).audioTo)
        assertEquals("sound catches on its own picture", s.videoTo(s.block(2)), s.trim(2, Studio.Edge.AUDIO_OUT, s.videoTo(s.block(2)) - 30_000, 0, 50_000))
        assertEquals(s.videoTo(s.block(2)), s.audioTo(s.block(2)))
        s.trim(2, Studio.Edge.VIDEO_OUT, 99_000_000, 0, 10_000)
        assertEquals(299, s.block(2).video.last); assertTrue(s.atWall(s.block(2), Studio.Edge.VIDEO_OUT))
        s.trim(1, Studio.Edge.AUDIO_IN, -5_000_000, 0, 10_000); assertTrue(s.atWall(s.block(1), Studio.Edge.AUDIO_IN))
    }

    @Test fun hidingShowsWhatIsUnderAndMovesNothing() {
        val s = studio(0..59, 100..129); s.move(2, -1_000_000); s.toRow(2, 0)
        val length = s.length; val at = s.videoFrom(s.block(2))
        assertEquals(100, s.frameAt(at)!!.first)
        s.toggleVideo(2); assertTrue("clip 1 shows through", s.frameAt(at)!!.first < 60); assertEquals(length, s.length)
        s.toggleVideo(1); assertEquals(null, s.frameAt(at)); assertEquals(length, s.length)
        s.toggleAudio(1); assertEquals("one sound left", 1, s.mixArgs { "x" }.count { it == "-i" })
        s.toggleVideo(2); assertEquals(100, s.frameAt(at)!!.first)
    }

    @Test fun newPicksKeepTheEdits() {
        val s = studio(0..59, 100..129, 200..209); s.move(2, 3_000_000)
        val two = s.block(2); assertTrue(s.edited)
        s.sync(listOf(Session.Clip(2, 100, 129), Session.Clip(4, 5, 9), Session.Clip(3, 200, 209)))
        assertEquals(listOf(2, 3, 4), s.blocks.map { it.id }); assertEquals(two, s.block(2))
        assertEquals("the new one joins at the end", s.end(two), s.start(s.block(4)))
    }

    /** Random edits: at every moment, the runs show what "first row with video here" says, without holes. */
    @Test fun runsMatchBruteForceAfterRandomEdits() {
        val r = java.util.Random(7)
        repeat(300) {
            val s = studio(*Array(1 + r.nextInt(8)) { r.nextInt(280).let { a -> a..a + r.nextInt(20) } })
            repeat(12) {
                val id = 1 + r.nextInt(s.blocks.size)
                when (r.nextInt(5)) {
                    0 -> s.move(id, r.nextInt(6_000_000) - 3_000_000L)
                    1 -> s.toRow(id, r.nextInt(9))
                    2 -> s.trimVideo(id, r.nextInt(300), r.nextInt(300))
                    4 -> s.toggleVideo(id)
                    3 -> s.trimAudio(id, r.nextInt(9_000_000).toLong(), r.nextInt(9_000_000).toLong())
                }
                s.settle()
            }
            val runs = s.runs()
            assertEquals(0L, runs.first().from); assertEquals(s.length, runs.last().to)
            runs.zipWithNext { a, b -> assertEquals(a.to, b.from); assertTrue(a.block != b.block) }
            assertTrue(s.blocks.all { s.start(it) >= 0 })
            repeat(200) {
                val t = (r.nextDouble() * s.length).toLong()
                val top = s.blocks.firstOrNull { it.seen && t >= s.videoFrom(it) && t < s.videoTo(it) }
                assertEquals(top, runs[s.runIndexAt(t)].block)
                assertEquals(top?.let { b -> pts.indexOfLast { it <= t - b.offset } }, s.frameAt(t)?.first)
            }
        }
    }

    @Test fun coloursStartPurpleAndStayApart() {
        fun rgb(id: Int) = Studio.color(id).let { intArrayOf(it shr 16 and 255, it shr 8 and 255, it and 255) }
        rgb(1).let { (r, g, b) -> assertTrue("purple: $r $g $b", b > r && r > g) }
        for (i in 1..20) for (j in 1 until i) assertTrue("#$i and #$j", (0..2).sumOf { abs(rgb(i)[it] - rgb(j)[it]) } > 25)
        assertEquals(500, (1..500).map(Studio::color).toSet().size)
    }

    /** The mix against one computed here: each source range placed at its own sample, summed. */
    @Test fun mixIsEverySoundAtItsPlace() {
        assumeTrue(DesktopEngine.available)
        val e = DesktopEngine(DesktopEngine.ffDir); val v = DesktopEngine.video
        val p = Export.parseProbe(e.ffprobe(Export.probeStreamsArgs(v)), e.ffprobe(Export.probeFramesArgs(v)))!!
        val last = p.pts.lastIndex
        val s = Studio(p.pts, listOf(Session.Clip(1, 30, 89), Session.Clip(2, 0, 20), Session.Clip(3, last, last)))
        s.trimAudio(1, p.pts[20], p.pts[80]); s.settle()
        s.move(2, -700_000); s.move(3, 400_000) // #2 overlaps #1; #3 is one frame after a silence
        fun shorts(b: ByteArray) = ShortArray(b.size / 2).also { java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        val whole = shorts(e.run("ffmpeg", listOf("-v", "error", "-i", v, "-af", "aresample=48000:async=1:first_pts=0", "-ac", "2", "-f", "s16le", "-")))
        val want = IntArray((Studio.sample(s.length) * 2).toInt())
        for (b in s.blocks) {
            val src = Studio.sample(b.audioFrom).toInt(); val dst = Studio.sample(s.audioFrom(b)).toInt(); val n = Studio.sample(b.audioTo - b.audioFrom).toInt()
            for (k in 0 until n * 2) if (dst * 2 + k < want.size) want[dst * 2 + k] += whole.getOrElse(src * 2 + k) { 0 }.toInt()
        }
        val dir = File(System.getProperty("java.io.tmpdir"), "crops-studio-mix").apply { deleteRecursively(); mkdirs() }
        var files = emptyList<File>()
        assertTrue(e.stream(s.mixArgs { e.once(v) }) { files = Studio.splitMix(s.runs(), it, dir) })
        assertEquals(s.runs().size, files.size)
        val got = shorts(files.map { it.readBytes().drop(44).toByteArray() }.reduce { a, b -> a + b })
        assertEquals(want.size, got.size)
        var err = 0.0; var power = 0.0
        for (i in want.indices) { err += (want[i] - got[i]).toDouble().let { it * it }; power += want[i].toDouble().let { it * it } }
        println("mix: ${files.size} runs, ${got.size / 2} samples, error/signal %.6f".format(err / power))
        assertTrue("sound is there", power > 0); assertTrue("error/signal ${err / power}", err / power < 0.01)
        dir.deleteRecursively()
    }
}
