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
    private fun studio(vararg clips: IntRange) = Studio(pts, clips.mapIndexed { i, c -> Clip(i + 1, c.first, c.last) })

    @Test fun clipsStartBackToBackInTheOrderGiven() {
        val s = studio(100..129, 0..9, 299..299)
        assertEquals(0L, s.start(s.blocks[0]))
        s.blocks.zipWithNext { a, b -> assertEquals(s.end(a), s.start(b)) }
        assertEquals(listOf(1, 2, 3), s.runs().map { it.block!!.id })
        assertEquals(pts[130] - pts[100] + pts[10] + Export.frameUs(pts), s.length)
    }

    @Test fun movingStopsWhenTheFirstEdgeReachesZeroAndKeepsSync() {
        fun loose(video: IntRange) = Studio(pts, listOf(Studio.Block(1, video, pts[90], pts[110], 0)), true) // trimmed apart, before 0.18.0
        val s = loose(100..129); s.move(1, 2_000_000)
        val gap = s.videoFrom(s.block(1)) - s.audioFrom(s.block(1))
        assertEquals(pts[100] - pts[90], gap)
        s.move(1, -99_000_000)
        assertEquals(0L, s.audioFrom(s.block(1)))
        assertEquals(gap, s.videoFrom(s.block(1)))
        val p = loose(80..129); p.move(1, -99_000_000) // now the picture is first
        assertEquals(0L, p.videoFrom(p.block(1)))
    }

    @Test fun trimmingStopsAtTheSourcesEndsAndNeverEmptiesAClip() {
        val s = studio(100..129)
        s.trim(1, true, -5); assertEquals(0..129, s.block(1).video)
        s.trim(1, false, 9999); assertEquals(0..299, s.block(1).video)
        s.trim(1, true, 500); assertEquals("it stops at the other end", 299..299, s.block(1).video)
        s.trim(1, false, 10); assertEquals(299..299, s.block(1).video)
        assertTrue("picture and sound are one", s.whole(s.block(1))); assertEquals(Export.frameUs(pts), s.length)
        val old = Studio(pts, listOf(Studio.Block(1, 100..129, pts[90], pts[110], 0)), true)
        old.trim(1, false, 119); assertEquals("a sound trimmed apart keeps its own start", pts[90], old.block(1).audioFrom)
    }

    /** One row: whatever is done, clips follow each other. Placed by hand, they stay where they are. */
    @Test fun clipsFollowEachOtherUntilOneIsPlacedByHand() {
        val s = studio(100..129, 0..9, 50..59)
        fun closed() { assertEquals(0L, s.start(s.blocks[0])); s.blocks.zipWithNext { a, b -> assertEquals(s.end(a), s.start(b)) }; assertTrue(!s.edited && s.plain) }
        s.trim(1, true, 90); closed(); s.trim(2, false, 5); closed()
        s.reorder(3, 0); closed(); assertEquals(listOf(3, 1, 2), s.blocks.map { it.id })
        s.remove(1); closed(); assertEquals(listOf(3, 2), s.blocks.map { it.id })
        s.move(2, 500_000); assertTrue(s.edited && !s.plain)
        val at = s.start(s.block(2)); s.trim(3, false, 51); assertEquals(at, s.start(s.block(2)))
        assertEquals("the new one goes on top, at the end", 4, s.add(9, 7)); assertEquals(4, s.blocks[0].id); assertEquals(7..9, s.blocks[0].video)
        s.trim(3, true, 0); assertTrue(s.start(s.block(3)) < 0); s.settle(); assertEquals(0L, s.start(s.block(3)))
        s.remove(4); s.remove(2); assertTrue("one clip alone has no place", !s.edited)
    }

    @Test fun undoGoesBackStepByStep() {
        val s = Studio(pts); assertTrue(!s.canUndo && !s.undo())
        val was = mutableListOf<List<Studio.Block>>()
        fun step(edit: () -> Unit) { was += s.blocks; edit() }
        step { s.add(10, 19) }; step { s.add(30, 39) }
        step { s.remember(); s.trim(1, true, 5); s.trim(1, true, 3) } // one drag, one step
        s.remember(); s.forget() // a drag nothing came of
        step { s.remember(); s.move(2, 900_000) }; step { s.toggleAudio(1) }; step { s.remove(2) }
        while (was.isNotEmpty()) { assertTrue(s.undo()); assertEquals(was.removeLast(), s.blocks) }
        assertTrue(!s.canUndo); assertEquals("numbers come back too", 1, s.nextId)
        repeat(60) { s.add(0, 1) }; var n = 0; while (s.undo()) n++; assertEquals(50, n)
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

    @Test fun hidingShowsWhatIsUnderAndMovesNothing() {
        val s = studio(0..59, 100..129); s.move(2, -1_000_000); s.toRow(2, 0)
        val length = s.length; val at = s.videoFrom(s.block(2))
        assertEquals(100, s.frameAt(at)!!.first)
        s.toggleVideo(2); assertTrue("clip 1 shows through", s.frameAt(at)!!.first < 60); assertEquals(length, s.length)
        s.toggleVideo(1); assertEquals(null, s.frameAt(at)); assertEquals(length, s.length)
        s.toggleAudio(1); assertEquals("one sound left", 1, s.mixArgs { "x" }.count { it == "-i" })
        s.toggleVideo(2); assertEquals(100, s.frameAt(at)!!.first)
    }

    /** 0.17.0 had clips beside the timeline; whatever it doesn't hold joins at the end. */
    @Test fun clipsTheRowsDontHoldJoinAtTheEnd() {
        val rows = studio(0..59, 100..129).also { it.move(2, 3_000_000) }.blocks
        val s = Studio(pts, rows, true, listOf(Clip(2, 100, 129), Clip(4, 5, 9), Clip(1, 0, 59)), 6)
        assertEquals(listOf(1, 2, 4), s.blocks.map { it.id }); assertEquals(rows, s.blocks.take(2))
        assertEquals(s.end(s.block(2)), s.start(s.block(4))); assertEquals(6, s.nextId)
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
                    2 -> s.trim(id, r.nextBoolean(), r.nextInt(300))
                    4 -> s.toggleVideo(id)
                    3 -> if (s.edited) s.toggleAudio(id) else s.reorder(id, r.nextInt(9))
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

    @Test fun aSongFollowsTheResultAndNeverMakesItLonger() {
        val s = studio(0..59, 100..129); val length = s.length; val near = 50_000L
        s.addMusic("/song.mp3", "Song", 60_000_000)
        assertEquals(length, s.length); assertTrue(!s.plain); assertEquals(0L to length, s.music!!.let { s.songFrom(it) to s.songTo(it) })
        s.placeMusic(-5_000_000, 0, near); assertEquals(-5_000_000L, s.music!!.offset); assertEquals(0L, s.songFrom(s.music!!))
        assertEquals("catches on the start", 0L, s.placeMusic(30_000, 700_000, near)); assertEquals(0L, s.music!!.offset)
        s.placeMusic(-500_000_000, 0, near); assertTrue("some of it is always heard", s.songTo(s.music!!) - s.songFrom(s.music!!) >= 200_000)
        s.placeMusic(-5_000_000, 0, near); s.trimMusic(true, 1_234_567, 0, near); assertEquals(1_234_567L, s.songFrom(s.music!!)); assertEquals(6_234_567L, s.music!!.from)
        s.trimMusic(false, 2_345_678, 0, near); assertEquals(2_345_678L, s.songTo(s.music!!))
        s.trimMusic(false, length + 9, 0, near); assertEquals(60_000_000L, s.music!!.to)
        s.add(10, 30); assertEquals("more clips uncover more of it", s.length, s.songTo(s.music!!))
        val was = s.music; s.setVolume(was!!.id, 500); assertEquals(Studio.LOUDEST, s.music!!.volume); s.removeMusic(); s.undo(); assertEquals(Studio.LOUDEST, s.music!!.volume)
        // Muted or silent it is no input; the video without sound of its own still has the song.
        assertEquals(4, s.soundCount(true)); assertEquals(1, s.soundCount(false)); s.setVolume(1, 0); assertEquals(3, s.soundCount(true)); s.toggleAudio(was.id); assertEquals(2, s.soundCount(true))
    }

    @Test fun aSongUnderNothingCut() {
        val s = Studio(pts); assertTrue(s.rows.isEmpty()); assertEquals(0L, s.length)
        s.addMusic("/song.mp3", "Song", 1_000_000); assertEquals(1, s.rows.size); assertEquals(0, s.frameAt(0)!!.first)
        s.toggleAudio(Studio.WHOLE); assertEquals(1, s.soundCount(true))
        val back = Studio(pts, s.rows, s.edited, emptyList(), s.nextId, s.music); assertEquals(s.rows, back.rows); assertEquals(s.length, back.length); assertTrue(back.blocks.isEmpty())
        s.undo(); s.undo(); assertTrue(s.rows.isEmpty())
        val id = s.apply { addMusic("/a", "a", 9) }.add(3, 9); assertEquals("clips take its place", listOf(id), s.rows.map { it.id }); assertTrue("numbers are never used twice", id != s.music!!.id)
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
        val s = Studio(p.pts, Studio(p.pts, listOf(Clip(1, 30, 89), Clip(2, 0, 20), Clip(3, last, last))).blocks.map { if (it.id == 1) it.copy(audioFrom = p.pts[20], audioTo = p.pts[80]) else it }, true)
        s.move(2, -700_000); s.move(3, 400_000) // #2 overlaps #1; #3 is one frame after a silence
        fun shorts(b: ByteArray) = ShortArray(b.size / 2).also { java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        val whole = shorts(e.run("ffmpeg", listOf("-v", "error", "-i", v, "-af", "aresample=48000:async=1:first_pts=0", "-ac", "2", "-f", "s16le", "-")))
        val want = IntArray((Studio.sample(s.length) * 2).toInt())
        for (b in s.blocks) {
            val src = Studio.sample(b.audioFrom).toInt(); val dst = Studio.sample(s.audioFrom(b)).toInt(); val n = Studio.sample(b.audioTo - b.audioFrom).toInt()
            for (k in 0 until n * 2) if (dst * 2 + k < want.size) want[dst * 2 + k] += whole.getOrElse(src * 2 + k) { 0 }.toInt()
        }
        val file = File.createTempFile("crops-studio-mix", ".pcm")
        assertTrue(e.stream(s.mixArgs { e.once(v) }) { Studio.saveMix(s.length, it, file) })
        val got = shorts(file.readBytes())
        assertEquals(want.size, got.size)
        var err = 0.0; var power = 0.0
        for (i in want.indices) { err += (want[i] - got[i]).toDouble().let { it * it }; power += want[i].toDouble().let { it * it } }
        println("mix: ${got.size / 2} samples, error/signal %.6f".format(err / power))
        assertTrue("sound is there", power > 0); assertTrue("error/signal ${err / power}", err / power < 0.01)
        file.delete()
    }
}
