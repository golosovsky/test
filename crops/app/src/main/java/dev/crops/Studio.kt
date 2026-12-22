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
     * only changes [offset], trimming only changes the ranges. A hidden picture ([seen]) or muted sound ([heard]) keeps
     * its place, so switching it never moves anything or changes the new video's length.
     */
    data class Block(val id: Int, val video: IntRange, val audioFrom: Long, val audioTo: Long, val offset: Long, val seen: Boolean = true, val heard: Boolean = true)

    /** A stretch of the finished picture: [block]'s frames, or black when null. */
    data class Run(val block: Block?, val from: Long, val to: Long)

    var blocks: List<Block>
        private set
    private var runCache: List<Run>? = null

    /** Whether anything was moved, trimmed or switched since the clips were laid out. */
    var edited = false
        private set

    init { blocks = layOut(clips, 0) }

    /** [clips] back to back from [at], in the order given. */
    private fun layOut(clips: List<Session.Clip>, at: Long): List<Block> {
        var t = at
        return clips.map { c ->
            val from = pts[c.a]; val to = endOf(c.b)
            Block(c.id, c.frames, from, to, t - from).also { t += to - from }
        }
    }

    /** The picked clips changed: edited blocks stay as they are, dropped clips go, new ones join at the end. */
    fun sync(clips: List<Session.Clip>) {
        blocks = blocks.filter { b -> clips.any { it.id == b.id } }
        blocks = blocks + layOut(clips.filter { c -> blocks.none { it.id == c.id } }, length)
        runCache = null
    }

    /** The timeline as it is now, untouched by later edits. */
    fun snapshot() = Studio(pts, emptyList()).also { it.blocks = blocks }

    /** A timeline as it was saved: its rows, and whether they were edited by hand. */
    constructor(pts: LongArray, rows: List<Block>, edited: Boolean) : this(pts, emptyList()) { blocks = rows; this.edited = edited; settle() }

    /** Go back to earlier [blocks] (Discard). */
    fun restore(to: List<Block>) { blocks = to; runCache = null }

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

    private fun replace(b: Block) { blocks = blocks.map { if (it.id == b.id) b else it }; runCache = null; edited = true }

    // ---- edits --------------------------------------------------------------------------------------

    /** Move a block along the timeline by [by]; it stops when its first edge (picture or sound) reaches 0. */
    fun move(id: Int, by: Long) { val b = block(id); replace(b.copy(offset = b.offset + maxOf(by, -start(b)))) }

    /**
     * Put a block at [offset], pulled to the nearest edge of another clip, the start, or [line] (the white line) if one of
     * its own edges is [within] µs of it. Returns the time it caught on, or null.
     */
    fun place(id: Int, offset: Long, line: Long, within: Long): Long? {
        val b = block(id).copy(offset = offset)
        val edges = listOf(videoFrom(b), videoTo(b), audioFrom(b), audioTo(b))
        val (by, to) = targets(id, line).flatMap { t -> edges.map { (t - it) to t } }.minBy { Math.abs(it.first) }
        val caught = Math.abs(by) <= within
        val from = block(id).offset
        move(id, offset + (if (caught) by else 0) - from)
        return to.takeIf { caught }
    }

    /** What edges catch on: the start, the white [line] and the other clips' edges. */
    private fun targets(id: Int, line: Long) =
        listOf(0L, line) + blocks.filter { it.id != id }.flatMap { listOf(videoFrom(it), videoTo(it), audioFrom(it), audioTo(it)) }.distinct()

    /** One end of a block's picture or sound, as trimming drags it. */
    enum class Edge(val video: Boolean, val left: Boolean) { VIDEO_IN(true, true), VIDEO_OUT(true, false), AUDIO_IN(false, true), AUDIO_OUT(false, false) }

    fun edge(b: Block, e: Edge) = when (e) { Edge.VIDEO_IN -> videoFrom(b); Edge.VIDEO_OUT -> videoTo(b); Edge.AUDIO_IN -> audioFrom(b); Edge.AUDIO_OUT -> audioTo(b) }

    /** Trim: drag [e] to timeline time [to], catching like [place] and also on the block's other bar. A picture's edge lands on the nearest frame. */
    fun trim(id: Int, e: Edge, to: Long, line: Long, within: Long): Long? {
        val b = block(id)
        val catch = (targets(id, line) + if (e.video) listOf(audioFrom(b), audioTo(b)) else listOf(videoFrom(b), videoTo(b))).minBy { Math.abs(it - to) }
        val at = (if (Math.abs(catch - to) <= within) catch else to) - b.offset
        when (e) {
            Edge.VIDEO_IN -> trimVideo(id, nearest(at) { pts[it] }, b.video.last)
            Edge.VIDEO_OUT -> trimVideo(id, b.video.first, nearest(at) { endOf(it) })
            Edge.AUDIO_IN -> trimAudio(id, at, b.audioTo)
            Edge.AUDIO_OUT -> trimAudio(id, b.audioFrom, at)
        }
        return catch.takeIf { Math.abs(edge(block(id), e) - it) <= Export.frameUs(pts) / 2 && Math.abs(catch - to) <= within }
    }

    /** The frame whose [time] is closest to source time [at]. */
    private inline fun nearest(at: Long, time: (Int) -> Long): Int {
        val f = (Export.countBelow(pts, at + 1) - 1).coerceIn(0, pts.lastIndex)
        return (maxOf(0, f - 1)..minOf(pts.lastIndex, f + 1)).minBy { Math.abs(time(it) - at) }
    }

    /** Whether [e] is as far out as the source goes. */
    fun atWall(b: Block, e: Edge) = when (e) {
        Edge.VIDEO_IN -> b.video.first == 0; Edge.VIDEO_OUT -> b.video.last == pts.lastIndex
        Edge.AUDIO_IN -> b.audioFrom == 0L; Edge.AUDIO_OUT -> b.audioTo == sourceEnd
    }

    /** Show or hide a block's picture; what lies under it shows instead. */
    fun toggleVideo(id: Int) = block(id).let { replace(it.copy(seen = !it.seen)) }
    /** Mute or unmute a block's sound. */
    fun toggleAudio(id: Int) = block(id).let { replace(it.copy(heard = !it.heard)) }

    /** Drag a block up or down to [row]; higher rows cover lower ones. */
    fun toRow(id: Int, row: Int) {
        val b = block(id)
        blocks = (blocks - b).toMutableList().apply { add(row.coerceIn(0, size), b) }
        runCache = null; edited = true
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

    /** After a trim: if anything now starts before 0, everything shifts right to make room. Returns by how much. */
    fun settle(): Long {
        val early = minOf(0, blocks.minOfOrNull(::start) ?: 0)
        if (early < 0) { blocks = blocks.map { it.copy(offset = it.offset - early) }; runCache = null }
        return -early
    }

    // ---- what is seen ---------------------------------------------------------------------------------

    /**
     * The picture as one plain sequence of cuts covering 0..[length]: at every moment the top row that shows video there,
     * else black. Preview and export are both made from it.
     */
    fun runs(): List<Run> = runCache ?: run {
        val edges = (listOf(0L, length) + blocks.flatMap { listOf(videoFrom(it), videoTo(it)) }).filter { it in 0..length }.distinct().sorted()
        val out = mutableListOf<Run>()
        for ((from, to) in edges.zipWithNext()) {
            val top = blocks.firstOrNull { it.seen && videoFrom(it) <= from && to <= videoTo(it) }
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
     * Every unmuted block's audio at its place, summed at full level and limited below clipping, exactly [length] long: 48 kHz
     * stereo 16-bit into [Export.PIPE]. [input] gives a fresh URL per FFmpeg input ([Engine.input]).
     */
    fun mixArgs(input: () -> String): List<String> = listOf("-hide_banner", "-benchmark", "-v", "info") + soundInputs(input) +
        listOf("-filter_complex", soundGraph(0), "-map", "[a]", "-f", "s16le", "-ar", "$RATE", "-ac", "2", Export.PIPE)

    private val heard get() = blocks.filter { it.heard }

    private fun soundInputs(input: () -> String) = heard.flatMap { listOf("-ss", Export.sec(it.audioFrom), "-t", Export.sec(it.audioTo - it.audioFrom), "-vn", "-i", input()) }

    /** The mix as a filtergraph ending in [a], its sounds being FFmpeg's inputs from number [first] on. */
    private fun soundGraph(first: Int): String {
        val heard = heard
        require(heard.isNotEmpty()) { "everything is muted: nothing to mix" }
        // One sound at a time can't clip: it stays exactly as the camera recorded it.
        val overlaps = heard.sortedBy(::audioFrom).zipWithNext().any { (a, b) -> audioTo(a) > audioFrom(b) }
        return heard.withIndex().joinToString("") { (i, b) ->
            "[${first + i}:a:0]aresample=48000:async=1:first_pts=0,aformat=channel_layouts=stereo,adelay=${sample(audioFrom(b))}S:all=1[a$i];"
        } + heard.indices.joinToString("") { "[a$it]" } +
            "amix=inputs=${heard.size}:normalize=0:dropout_transition=0,${if (overlaps) "alimiter=limit=0.95:level=0:latency=1," else ""}apad,atrim=end_sample=${sample(length)}[a]"
    }

    // ---- export -----------------------------------------------------------------------------------------

    /**
     * A stretch of the exported picture: source [frames], or black when null, on screen [from]..<[to]. The first frame
     * appears at [from] (a cut may fall in the middle of one), every other at source time + [offset].
     */
    data class Shot(val frames: IntRange?, val offset: Long, val from: Long, val to: Long)

    /** [runs] as whole frames. Anything on screen for less than [SLIVER_US] is left out and its neighbour fills in: no eye or player shows it. */
    fun shots(): List<Shot> {
        val kept = runs().filter { it.to - it.from >= SLIVER_US }
        return kept.mapIndexed { i, r ->
            val from = if (i == 0) 0L else r.from; val to = kept.getOrNull(i + 1)?.from ?: length
            val b = r.block ?: return@mapIndexed Shot(null, 0, from, to)
            val first = (Export.countBelow(pts, r.from + SLIVER_US - b.offset + 1) - 1).coerceIn(b.video)
            val last = (Export.countBelow(pts, r.to - SLIVER_US - b.offset + 1) - 1).coerceIn(first, b.video.last)
            Shot(first..last, b.offset, from, to)
        }
    }

    /**
     * The new video as FFmpeg runs, all inside [scratchDir], the app's private cache: FFmpeg never writes to shared
     * storage ([Library.save] copies the result out). The picture comes in batches of [batch] shots,
     * then one last run that joins the batches without re-encoding, mixes the sound and restores the camera's rotation flag.
     * Batches because every shot is an input with its own decoder: 20 in one run took 1.4 GB, and a phone has few hardware decoders.
     * No B-frames: each batch then decodes and shows its frames in the same order, so batches join on the exact tick.
     */
    fun exportJob(input: () -> String, probe: Export.Probe, hardware: Boolean, scratchDir: String, meta: List<String> = emptyList(), batch: Int = BATCH): Export.Job {
        val quiet = listOf("-y", "-hide_banner", "-benchmark", "-v", "info")
        val format = if (hardware) "nv12" else "yuv420p"
        val batches = shots().chunked(batch)
        val pictures = batches.mapIndexed { n, shots ->
            val start = tick(shots.first().from)
            val inputs = mutableListOf<String>(); var k = 0
            val graph = shots.withIndex().joinToString("") { (i, shot) ->
                val at = tick(shot.from) - start
                if (shot.frames == null) {
                    "color=c=black:s=${probe.width}x${probe.height}:r=${Math.round(probe.fps * 1000)}/1000:d=${Export.sec(maxOf(1, shot.to - shot.from - SLIVER_US))}," +
                        "format=$format,setsar=1,${if (probe.color.isEmpty()) "" else "setparams=${probe.color},"}settb=1/$TICKS,setpts=PTS+$at[s$i];"
                } else {
                    val (from, duration) = Export.window(pts, shot.frames.first, shot.frames.last)
                    if (hardware) inputs += listOf("-c:v", probe.hwDecoder, "-ndk_codec", "1")
                    inputs += listOf("-noautorotate", "-ss", Export.sec(from), "-t", Export.sec(duration), "-an", "-i", input())
                    "[${k++}:v:0]format=$format,setsar=1,settb=1/$TICKS,setpts='if(eq(N,0),$at,PTS-STARTPTS+(${tick(shot.offset + pts[shot.frames.first]) - start}))'[s$i];"
                }
            } + shots.indices.joinToString("") { "[s$it]" } + "interleave=n=${shots.size},${Export.FIT_1080}[v]"
            quiet + inputs + listOf("-filter_complex", graph, "-map", "[v]", "-fps_mode", "passthrough", "-enc_time_base:v", "1:$TICKS") +
                Export.videoEncoder(probe, hardware) + listOf("-video_track_timescale", "$TICKS", "$scratchDir/part$n.mp4")
        }
        // Each batch lasts exactly until the next one starts, whatever its own file says.
        val list = "ffconcat version 1.0\n" + batches.withIndex().joinToString("") { (n, s) ->
            "file part$n.mp4\nduration ${Export.sec(Math.round((tick(s.last().to) - tick(s.first().from)) * 1e6 / TICKS))}\n"
        }
        val sound = probe.hasAudio && heard.isNotEmpty()
        val join = quiet + (if (probe.rotation != 0) listOf("-display_rotation:v:0", "${probe.rotation}") else emptyList()) +
            listOf("-f", "concat", "-i", "$scratchDir/parts.txt") + (if (sound) soundInputs(input) + listOf("-filter_complex", soundGraph(1)) else emptyList()) +
            listOf("-map", "0:v:0", "-c:v", "copy", "-video_track_timescale", "$TICKS") + (if (sound) listOf("-map", "[a]") + Export.AUDIO_ENCODER else emptyList()) +
            meta + listOf("-movflags", "+faststart", "$scratchDir/final.mp4")
        return Export.Job(pictures + listOf(join), "$scratchDir/final.mp4", batches.map { it.first().from / 1000 } + (length / 1000), mapOf("$scratchDir/parts.txt" to list))
    }

    companion object {
        const val RATE = 48_000
        const val FRAME_BYTES = 4 // stereo, 16-bit
        const val TICKS = 90_000 // the exported picture's clock, per second: the camera's own
        const val SLIVER_US = 1000L
        const val BATCH = 4

        private fun tick(us: Long) = Math.round(us * TICKS / 1e6)

        fun sample(us: Long) = Math.round(us * RATE / 1e6)

        /**
         * FFmpeg's [pcm] of a timeline [length] µs long, through a [file] (the page cache holds it, not the app's heap). [MixSound] plays it.
         */
        fun saveMix(length: Long, pcm: InputStream, file: File): ByteBuffer {
            file.outputStream().use { pcm.copyTo(it, 1 shl 16) }
            val want = sample(length) * FRAME_BYTES
            check(file.length() == want) { "the mix is ${file.length()} bytes, not $want" }
            return java.io.RandomAccessFile(file, "r").use { it.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, want) }.order(ByteOrder.LITTLE_ENDIAN)
        }

        fun wavHeader(bytes: Long): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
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
