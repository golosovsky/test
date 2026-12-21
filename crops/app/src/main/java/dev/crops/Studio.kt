package dev.crops

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Android-free model of the Studio timeline: a new video made of crops of one source video. Each crop is a [Block], a
 * video bar and an audio bar in one row; [blocks] lists the rows, top first. Where videos overlap the top row is seen;
 * audio is always mixed. Times are µs. [pts] are the source's frame times ([Export.Probe.pts]).
 */
class Studio(val pts: LongArray, clips: List<Session.Clip>) {

    /**
     * Source frames [video] and source audio [audioFrom]..<[audioTo], placed so that the source's time 0 falls on
     * timeline time [offset]. Picture and sound share that one offset, so they can't go out of sync: moving a block
     * only changes [offset], trimming only changes the ranges.
     */
    data class Block(val id: Int, val video: IntRange, val audioFrom: Long, val audioTo: Long, val offset: Long)

    /** A stretch of the finished picture: [block]'s frames, or black when null. */
    data class Run(val block: Block?, val from: Long, val to: Long)

    var blocks: List<Block>
        private set
    private var runCache: List<Run>? = null

    init { // back to back, in the order given
        var at = 0L
        blocks = clips.map { c ->
            val from = pts[c.a]; val to = endOf(c.b)
            Block(c.id, c.frames, from, to, at - from).also { at += to - from }
        }
    }

    /** When source frame [f] stops showing: at the next frame, or one frame time after the last. */
    private fun endOf(f: Int) = if (f + 1 < pts.size) pts[f + 1] else pts.last() + Export.frameUs(pts)
    private val sourceEnd get() = endOf(pts.lastIndex)

    fun videoFrom(b: Block) = b.offset + pts[b.video.first]
    fun videoTo(b: Block) = b.offset + endOf(b.video.last)
    fun audioFrom(b: Block) = b.offset + b.audioFrom
    fun audioTo(b: Block) = b.offset + b.audioTo
    /** The earliest and latest moment of either bar. */
    fun start(b: Block) = minOf(videoFrom(b), audioFrom(b))
    fun end(b: Block) = maxOf(videoTo(b), audioTo(b))
    val length get() = blocks.maxOfOrNull(::end) ?: 0L

    fun block(id: Int) = blocks.first { it.id == id }

    private fun replace(b: Block) { blocks = blocks.map { if (it.id == b.id) b else it }; runCache = null }

    // ---- edits --------------------------------------------------------------------------------------

    /** Move a block along the timeline by [by]; it stops when its first edge (picture or sound) reaches 0. */
    fun move(id: Int, by: Long) { val b = block(id); replace(b.copy(offset = b.offset + maxOf(by, -start(b)))) }

    /** Drag a block up or down to [row]; higher rows cover lower ones. */
    fun toRow(id: Int, row: Int) {
        val b = block(id)
        blocks = (blocks - b).toMutableList().apply { add(row.coerceIn(0, size), b) }
        runCache = null
    }

    /**
     * Show source frames [first]..[last] instead: walls at the source's ends, always at least one frame. The picture may
     * reach before time 0 until [settle].
     */
    fun trimVideo(id: Int, first: Int, last: Int) {
        val b = block(id)
        val f = first.coerceIn(0, pts.lastIndex); val l = last.coerceIn(0, pts.lastIndex)
        replace(b.copy(video = if (f != b.video.first) minOf(f, l)..l else f..maxOf(f, l))) // the edge that moved stops at the other
    }

    /** Play source audio [from]..<[to] instead, with the same walls; never shorter than a frame. */
    fun trimAudio(id: Int, from: Long, to: Long) {
        val b = block(id); val least = Export.frameUs(pts)
        val f = from.coerceIn(0, sourceEnd - least); val t = to.coerceIn(least, sourceEnd)
        replace(if (f != b.audioFrom) b.copy(audioFrom = minOf(f, t - least), audioTo = t) else b.copy(audioTo = maxOf(t, f + least)))
    }

    /** After a trim: if anything now starts before 0, everything shifts right to make room. */
    fun settle() {
        val early = blocks.minOfOrNull(::start) ?: return
        if (early < 0) { blocks = blocks.map { it.copy(offset = it.offset - early) }; runCache = null }
    }

    // ---- what is seen ---------------------------------------------------------------------------------

    /**
     * The picture as one plain sequence of cuts covering 0..[length]: at every moment the top row that has video there,
     * else black. Preview and export are both made from it.
     */
    fun runs(): List<Run> = runCache ?: run {
        val edges = (listOf(0L, length) + blocks.flatMap { listOf(videoFrom(it), videoTo(it)) }).filter { it in 0..length }.distinct().sorted()
        val out = mutableListOf<Run>()
        for ((from, to) in edges.zipWithNext()) {
            val top = blocks.firstOrNull { videoFrom(it) <= from && to <= videoTo(it) }
            val last = out.lastOrNull()
            if (last != null && last.block == top) out[out.lastIndex] = last.copy(to = to) else out += Run(top, from, to)
        }
        out
    }.also { runCache = it }

    fun runIndexAt(us: Long) = runs().let { r -> r.indexOfLast { it.from <= us }.coerceAtLeast(0) }

    /** The source frame on screen at [us], with the moment it appeared; null over black. */
    fun frameAt(us: Long): Pair<Int, Long>? {
        val run = runs().getOrNull(runIndexAt(us)) ?: return null
        val b = run.block ?: return null
        val f = (Export.countBelow(pts, us - b.offset + 1) - 1).coerceIn(b.video)
        return f to maxOf(b.offset + pts[f], run.from)
    }

    // ---- what is heard ----------------------------------------------------------------------------------

    /**
     * Every block's audio at its place, summed at full level and limited below clipping, exactly [length] long: 48 kHz
     * stereo 16-bit into [Export.PIPE]. [input] gives a fresh URL per FFmpeg input ([Engine.input]).
     */
    fun mixArgs(input: () -> String): List<String> {
        val args = mutableListOf("-hide_banner", "-benchmark", "-v", "info")
        val graph = StringBuilder()
        blocks.forEachIndexed { i, b ->
            args += listOf("-ss", Export.sec(b.audioFrom), "-t", Export.sec(b.audioTo - b.audioFrom), "-vn", "-i", input())
            graph.append("[$i:a:0]aresample=48000:async=1:first_pts=0,aformat=channel_layouts=stereo,adelay=${sample(audioFrom(b))}S:all=1[a$i];")
        }
        graph.append(blocks.indices.joinToString("") { "[a$it]" })
            .append("amix=inputs=${blocks.size}:normalize=0:dropout_transition=0,alimiter=limit=0.95:level=0:latency=1,apad,atrim=end_sample=${sample(length)}[a]")
        return args + listOf("-filter_complex", graph.toString(), "-map", "[a]", "-f", "s16le", "-ar", "$RATE", "-ac", "2", Export.PIPE)
    }

    /**
     * Cut the mix into one WAV per run, sample-exact, so each run plays with its own complete sound file. (Clipping one
     * long file at every cut would not be: ExoPlayer clips PCM only to whole buffers of up to 100 ms.)
     */
    fun splitMix(pcm: InputStream, dir: File): List<File> = runs().mapIndexed { i, r ->
        val bytes = (sample(r.to) - sample(r.from)) * FRAME_BYTES
        File(dir, "$i.wav").apply {
            outputStream().buffered(1 shl 16).use { out ->
                out.write(wavHeader(bytes))
                val buf = ByteArray(1 shl 16); var left = bytes
                while (left > 0) {
                    val n = pcm.read(buf, 0, minOf(left, buf.size.toLong()).toInt())
                    check(n > 0) { "the mix ended $left bytes early in run $i" }
                    out.write(buf, 0, n); left -= n
                }
            }
        }
    }

    companion object {
        const val RATE = 48_000
        const val FRAME_BYTES = 4 // stereo, 16-bit

        fun sample(us: Long) = Math.round(us * RATE / 1e6)

        private fun wavHeader(bytes: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt((36 + bytes).toInt()).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(RATE).putInt(RATE * FRAME_BYTES).putShort(FRAME_BYTES.toShort()).putShort(16)
            .put("data".toByteArray()).putInt(bytes.toInt()).array()

        /**
         * Clip [id]'s colour (opaque ARGB): purple first, then the hue turns by the golden angle each time, so
         * neighbours always differ and colours never run out; lightness cycles too, to keep near hues apart.
         */
        fun color(id: Int): Int {
            val k = id - 1
            val hue = (275 + k * 137.508) % 360
            val light = doubleArrayOf(0.62, 0.52, 0.72)[k / 3 % 3]
            val c = (1 - Math.abs(2 * light - 1)) * 0.75
            fun channel(n: Int): Int { // standard HSL to RGB
                val t = (n + hue / 30) % 12
                return Math.round(255 * (light - c / 2 * maxOf(-1.0, minOf(t - 3, 9 - t, 1.0)))).toInt()
            }
            return (0xFF shl 24) or (channel(0) shl 16) or (channel(8) shl 8) or channel(4)
        }
    }
}
