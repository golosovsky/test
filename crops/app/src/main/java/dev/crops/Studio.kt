package dev.crops

import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Frames [a]..[b] of video [file] of the project, both included. [id] is its number and its colour. */
data class Clip(val id: Int, val a: Int, val b: Int, val file: Int = 0) {
    val frames get() = a..b
}

/**
 * Android-free model of the result: a new video made of clips of the project's videos ([reels]). Each clip is a [Block], picture and
 * sound together; [blocks] lists the rows, top first. Clips stand back to back in that order until one is placed by hand
 * ([edited]). Where pictures overlap the top row is seen; sound is always mixed, and a song may lie under it ([music]). With
 * nothing cut, the result is the whole video, or all of them one after another ([wholes]). Every change can be undone. Times are µs.
 */
class Studio(reels: List<Reel>, clips: List<Clip> = emptyList()) {

    /** One video of the project: its number, which it keeps, and its frame times ([Export.Probe.pts]). */
    class Reel(val id: Int, val pts: LongArray)

    /** The project's videos in the order they were added; the first gives the result its shape. */
    var reels = reels.filter { it.pts.isNotEmpty() }
        private set
    val several get() = reels.size > 1

    /** A project of one video, with these frame times. */
    constructor(pts: LongArray, clips: List<Clip> = emptyList()) : this(listOf(Reel(0, pts)), clips)

    private fun reel(file: Int) = reels.first { it.id == file }
    private val Block.pts get() = reel(file).pts

    /**
     * Source frames [video] and source audio [audioFrom]..<[audioTo], placed so that the source's time 0 falls on
     * timeline time [offset]. Picture and sound share that one offset, so they can't go out of sync: moving a block
     * only changes [offset], trimming only changes the ranges. A hidden picture ([seen]) or muted sound ([heard]) keeps
     * its place, so switching it never moves anything or changes the new video's length. [volume] is in percent of what was recorded.
     */
    data class Block(val id: Int, val video: IntRange, val audioFrom: Long, val audioTo: Long, val offset: Long, val seen: Boolean = true, val heard: Boolean = true, val volume: Int = FULL, val file: Int = 0)

    /**
     * A song: the sound [file], [length] long, of which [from]..<[to] is wanted, placed so that its own time 0 falls on timeline
     * time [offset]. It never makes the result longer: only what lies within it is heard ([songFrom], [songTo]), so dragged
     * left past the start it skips its intro, and more clips uncover more of it.
     */
    data class Music(val id: Int, val file: String, val name: String, val length: Long, val offset: Long = 0, val from: Long = 0, val to: Long = length, val heard: Boolean = true, val volume: Int = FULL)

    /** A stretch of the finished picture: [block]'s frames, or black when null. */
    data class Run(val block: Block?, val from: Long, val to: Long)

    var blocks: List<Block>
        private set
    private var runCache: List<Run>? = null

    /** Whether a clip was placed by hand: then each keeps its place, else they follow each other without gaps. */
    var edited = false
        private set
    /** The next clip's number. */
    var nextId = (clips.maxOfOrNull { it.id } ?: 0) + 1
        private set

    /** Each whole video as one block, its number [WHOLE] or below: the result while nothing is cut. Their sound can be turned down or off. */
    var wholes: List<Block> = emptyList()
        private set
    val base get() = wholes.firstOrNull()
    private fun whole(r: Reel) = Block(WHOLE - r.id, r.pts.indices, 0, endOf(r.pts, r.pts.lastIndex), 0, file = r.id)
    /** One after another, in the order they were added. */
    private fun layWholes() { var t = 0L; wholes = reels.map { r -> (wholes.find { it.file == r.id } ?: whole(r)).copy(offset = t).also { t += it.audioTo } } }
    var music: Music? = null
        private set

    /** The part of the picture that is kept, for everything made of a video, by its number; without one: all of it. */
    var crops: Map<Int, Crop> = emptyMap()
        private set
    fun crop(file: Int, c: Crop?) { crops = if (c == null) crops - file else crops + (file to c) }
    /** The first video's. */
    var crop: Crop?
        get() = reels.firstOrNull()?.let { crops[it.id] }
        set(c) { reels.firstOrNull()?.let { crop(it.id, c) } }

    init { layWholes(); blocks = layOut(clips, 0) }

    /** What the result is made of: the clips; else all the videos, or the only one if its sound was changed; nothing while there is nothing to save. */
    val rows get() = blocks.ifEmpty { if (several || music != null || wholes.any { it != whole(reel(it.file)) }) wholes else emptyList() }

    /** The result as it was saved. Clips the rows don't hold (0.17.0 let you pick) join at the end, so that none is lost. */
    constructor(reels: List<Reel>, rows: List<Block>, edited: Boolean, clips: List<Clip> = emptyList(), nextId: Int = 1, music: Music? = null, crops: Map<Int, Crop> = emptyMap()) : this(reels) {
        this.crops = crops
        blocks = rows.filter { it.id > WHOLE }; this.edited = edited; settle()
        wholes = wholes.map { w -> rows.find { it.id == w.id } ?: w }
        blocks = blocks + layOut(clips.filter { c -> rows.none { it.id == c.id } }, clipsEnd)
        this.music = music
        this.nextId = maxOf(nextId, (blocks.maxOfOrNull { it.id } ?: 0) + 1, (music?.id ?: 0) + 1)
    }
    constructor(pts: LongArray, rows: List<Block>, edited: Boolean, clips: List<Clip> = emptyList(), nextId: Int = 1, music: Music? = null, crop: Crop? = null) :
        this(listOf(Reel(0, pts)), rows, edited, clips, nextId, music, if (crop == null) emptyMap() else mapOf(0 to crop))

    // ---- the project's videos --------------------------------------------------------------------------

    /** Another video joins the project. Not a step to undo: undoing older ones leaves it there. */
    fun addReel(r: Reel) {
        reels = reels + r; layWholes(); runCache = null
        val before = past.map { w -> w.copy(reels = w.reels + r, wholes = Studio(w.reels + r).wholes.map { new -> w.wholes.find { it.file == new.file }?.copy(offset = new.offset) ?: new }) }
        past.clear(); past.addAll(before)
    }

    /** Video [file] leaves the project, and its clips with it. */
    fun removeReel(file: Int) {
        remember()
        reels = reels.filter { it.id != file }; blocks = blocks.filter { it.file != file }; layWholes()
        if (blocks.size < 2) edited = false
        lay()
    }

    /** What a row is called: "#2", or "B2" where videos have letters. */
    fun label(b: Block) = if (several) Tints.letter(b.file) + b.id else "#${b.id}"
    /** The colour of clip number [id] of video [file]: with one video every clip has a hue of its own, with several the hue is the video's. */
    fun colour(id: Int, file: Int) = if (!several) color(id) else if (id <= WHOLE) Tints.base(file) else Tints.of(file, id)
    fun colour(b: Block) = colour(b.id, b.file)

    /** [clips] back to back from [at], in the order given. */
    private fun layOut(clips: List<Clip>, at: Long): List<Block> {
        var t = at
        return clips.map { c ->
            val pts = reel(c.file).pts; val from = pts[c.a]; val to = endOf(pts, c.b)
            Block(c.id, c.frames, from, to, t - from, file = c.file).also { t += to - from }
        }
    }

    /** Close the gaps, unless clips were placed by hand. */
    private fun lay() {
        runCache = null
        if (edited) return
        var t = 0L
        blocks = blocks.map { b -> b.copy(offset = b.offset + t - start(b)).also { t += end(b) - start(b) } }
    }

    val clips get() = blocks.map { Clip(it.id, it.video.first, it.video.last, it.file) }
    /** Picture and sound start and end together, as every clip does since 0.18.0; older ones could be trimmed apart. */
    fun whole(b: Block) = videoFrom(b) == audioFrom(b) && videoTo(b) == audioTo(b)
    /** Nothing but clips joined in this order. */
    val plain get() = !edited && music == null && blocks.all { it.seen && it.heard && it.volume == FULL && whole(it) }

    // ---- undo ---------------------------------------------------------------------------------------

    private data class Was(val blocks: List<Block>, val edited: Boolean, val nextId: Int, val wholes: List<Block>, val music: Music?, val crops: Map<Int, Crop>, val reels: List<Reel>)
    private val past = ArrayDeque<Was>()
    private fun now() = Was(blocks, edited, nextId, wholes, music, crops, reels)
    val canUndo get() = past.isNotEmpty()

    /** What comes next can be undone to here. A drag says so once, when it begins, and [forget]s it if nothing came of it. */
    fun remember() { past.addLast(now()); if (past.size > UNDOS) past.removeFirst() }
    fun forget() { if (past.lastOrNull() == now()) past.removeLast() }

    fun undo(): Boolean {
        val was = past.removeLastOrNull() ?: return false
        blocks = was.blocks; edited = was.edited; nextId = was.nextId; wholes = was.wholes; music = was.music; crops = was.crops; reels = was.reels; runCache = null
        return true
    }

    /** When source frame [f] stops showing: at the next frame, or one frame time after the last. */
    private fun endOf(pts: LongArray, f: Int) = if (f + 1 < pts.size) pts[f + 1] else pts.last() + Export.frameUs(pts)

    fun videoFrom(b: Block) = b.offset + b.pts[b.video.first]
    fun videoTo(b: Block) = b.offset + endOf(b.pts, b.video.last)
    fun audioFrom(b: Block) = b.offset + b.audioFrom
    fun audioTo(b: Block) = b.offset + b.audioTo
    /** The earliest and latest moment of either bar. */
    fun start(b: Block) = minOf(videoFrom(b), audioFrom(b))
    fun end(b: Block) = maxOf(videoTo(b), audioTo(b))
    private val clipsEnd get() = blocks.maxOfOrNull(::end) ?: 0L
    val length get() = rows.maxOfOrNull(::end) ?: 0L

    fun block(id: Int) = (if (id <= WHOLE) wholes else blocks).first { it.id == id }

    private fun replace(b: Block) {
        fun put(all: List<Block>) = all.map { if (it.id == b.id) b else it }
        if (b.id <= WHOLE) wholes = put(wholes) else blocks = put(blocks)
        runCache = null
    }

    // ---- edits --------------------------------------------------------------------------------------

    /** A new clip of video [file]'s frames [a] and [b] and all between, at the end; on top, once clips were placed by hand. Returns its number. */
    fun add(a: Int, b: Int, file: Int = reels.first().id): Int {
        remember()
        val id = nextId++
        val new = layOut(listOf(Clip(id, minOf(a, b), maxOf(a, b), file)), clipsEnd)
        blocks = if (edited) new + blocks else blocks + new
        runCache = null
        return id
    }

    fun remove(id: Int) {
        remember()
        blocks = blocks - block(id)
        if (blocks.size < 2) edited = false
        lay()
    }

    /** Put a clip at place [to] among those following each other. */
    fun reorder(id: Int, to: Int) {
        val b = block(id)
        blocks = (blocks - b).toMutableList().apply { add(to.coerceIn(0, size), b) }
        lay()
    }

    /**
     * Trim a clip, picture and sound as one: its first ([left]) or last frame becomes [to], stopping at its other end and the
     * source's. What was placed by hand keeps its place; it may reach before 0 until [settle].
     */
    fun trim(id: Int, left: Boolean, to: Int) {
        val b = block(id); val pts = b.pts
        val video = if (left) to.coerceIn(0, b.video.last)..b.video.last else b.video.first..to.coerceIn(b.video.first, pts.lastIndex)
        val from = if (left) pts[video.first] else b.audioFrom; val until = if (left) b.audioTo else endOf(pts, video.last)
        replace(if (from < until) b.copy(video = video, audioFrom = from, audioTo = until) else b.copy(video = video, audioFrom = pts[video.first], audioTo = endOf(pts, video.last)))
        lay()
    }

    /** Move a block along the timeline by [by]; it stops when its first edge reaches 0. */
    fun move(id: Int, by: Long) { val b = block(id); replace(b.copy(offset = b.offset + maxOf(by, -start(b)))); edited = true }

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
        listOf(0L, line) + rows.filter { it.id != id }.flatMap { listOf(videoFrom(it), videoTo(it), audioFrom(it), audioTo(it)) }.distinct()

    /** Show or hide a block's picture; what lies under it shows instead. */
    fun toggleVideo(id: Int) = block(id).let { remember(); replace(it.copy(seen = !it.seen)) }
    /** Mute or unmute a block's sound, or the song. */
    fun toggleAudio(id: Int) { remember(); sound(id).let { (heard, volume) -> sound(id, !heard, volume) } }

    /** Whether row [id], a block or the song, is heard, and how loud. */
    fun sound(id: Int): Pair<Boolean, Int> = music?.takeIf { it.id == id }?.let { it.heard to it.volume } ?: block(id).let { it.heard to it.volume }
    private fun sound(id: Int, heard: Boolean, volume: Int) {
        val m = music
        if (m?.id == id) music = m.copy(heard = heard, volume = volume) else replace(block(id).copy(heard = heard, volume = volume))
    }
    /** How loud row [id] is, 0 to [LOUDEST] percent; one that was muted is heard again. */
    fun setVolume(id: Int, percent: Int) = sound(id, true, percent.coerceIn(0, LOUDEST))

    // ---- the song ------------------------------------------------------------------------------------

    /** Put the sound [file] under everything, from the start, instead of the song that was there. */
    fun addMusic(file: String, name: String, length: Long) { remember(); music = Music(nextId++, file, name, length); runCache = null }
    fun removeMusic() { remember(); music = null; runCache = null }

    /** When the song is heard: only while there is a picture. */
    fun songFrom(m: Music) = maxOf(0, m.offset + m.from)
    fun songTo(m: Music) = minOf(length, m.offset + m.to)

    /** Put the song at [offset], catching like [place]; a little of it is always heard. Returns the time it caught on, or null. */
    fun placeMusic(offset: Long, line: Long, within: Long): Long? {
        val m = music ?: return null
        val (by, to) = targets(m.id, line).flatMap { t -> listOf(m.from, m.to).map { (t - offset - it) to t } }.minBy { Math.abs(it.first) }
        val caught = Math.abs(by) <= within
        val least = minOf(LEAST_US, m.to - m.from, length)
        val at = (offset + if (caught) by else 0).coerceIn(least - m.to, length - least - m.from)
        music = m.copy(offset = at)
        return to.takeIf { caught && at == offset + by }
    }

    /** The song's first ([left]) or last moment comes to timeline time [to], catching like [place]. Its end at the result's end is no end: it goes on with more clips. */
    fun trimMusic(left: Boolean, to: Long, line: Long, within: Long): Long? {
        val m = music ?: return null
        val target = targets(m.id, line).minBy { Math.abs(it - to) }.takeIf { Math.abs(it - to) <= within }
        val at = (target ?: to).coerceIn(0, length); val least = minOf(LEAST_US, songTo(m) - songFrom(m)).coerceAtLeast(0)
        music = if (left) m.copy(from = (minOf(at, songTo(m) - least) - m.offset).coerceIn(0, m.to))
            else m.copy(to = if (at >= length) m.length else (maxOf(at, songFrom(m) + least) - m.offset).coerceIn(m.from, m.length))
        return target
    }

    /** Drag a block up or down to [row]; higher rows cover lower ones. */
    fun toRow(id: Int, row: Int) {
        val b = block(id)
        blocks = (blocks - b).toMutableList().apply { add(row.coerceIn(0, size), b) }
        runCache = null; edited = true
    }

    /** After a trim: if anything now starts before 0, everything shifts right to make room. Returns by how much. */
    fun settle(): Long {
        val early = minOf(0, blocks.minOfOrNull(::start) ?: 0)
        if (early < 0) {
            blocks = blocks.map { it.copy(offset = it.offset - early) }; runCache = null
            music = music?.let { if (it.offset + it.from > 0) it.copy(offset = it.offset - early) else it } // one that begins with the picture still does
        }
        return -early
    }

    // ---- what is seen ---------------------------------------------------------------------------------

    /**
     * The picture as one plain sequence of cuts covering 0..[length]: at every moment the top row that shows video there,
     * else black. Preview and export are both made from it.
     */
    fun runs(): List<Run> = runCache ?: run {
        val edges = (listOf(0L, length) + rows.flatMap { listOf(videoFrom(it), videoTo(it)) }).filter { it in 0..length }.distinct().sorted()
        val out = mutableListOf<Run>()
        for ((from, to) in edges.zipWithNext()) {
            val top = rows.firstOrNull { it.seen && videoFrom(it) <= from && to <= videoTo(it) }
            val last = out.lastOrNull()
            if (last != null && last.block == top) out[out.lastIndex] = last.copy(to = to) else out += Run(top, from, to)
        }
        out
    }.also { runCache = it }

    fun runIndexAt(us: Long) = runs().let { r -> r.indexOfLast { it.from <= us }.coerceAtLeast(0) }

    /** The source frame on screen at [us], with the moment it appeared; null over black. */
    fun frameAt(us: Long): Pair<Int, Long>? {
        val run = runs().getOrNull(runIndexAt(us)) ?: return null
        val b = run.block ?: return null; val pts = b.pts
        val f = (Export.countBelow(pts, us - b.offset + 1) - 1).coerceIn(b.video)
        return f to maxOf(b.offset + pts[f], run.from)
    }

    /** The video that is on screen at [us]; null over black. */
    fun fileAt(us: Long) = runs().getOrNull(runIndexAt(us))?.block?.file

    // ---- what is heard ----------------------------------------------------------------------------------

    /**
     * Every unmuted block's audio at its place, and the song, summed and limited below clipping, exactly [length] long: 48 kHz
     * stereo 16-bit into [Export.PIPE]. [input] gives a fresh URL per FFmpeg input ([Engine.input]) of a video. [filmed]: that video has sound.
     */
    fun mixArgs(filmed: Boolean = true, input: () -> String): List<String> = mixArgs({ filmed }) { input() }
    fun mixArgs(filmed: (Int) -> Boolean, input: (Int) -> String): List<String> = listOf("-hide_banner", "-benchmark", "-v", "info") + soundInputs(filmed, input) +
        listOf("-filter_complex", soundGraph(filmed, 0), "-map", "[a]", "-f", "s16le", "-ar", "$RATE", "-ac", "2", Export.PIPE)

    /** [from]..<[to] of video [film], or of the song [file], heard from timeline time [at] on. */
    private class Sound(val film: Int, val file: String?, val from: Long, val to: Long, val at: Long, val volume: Int)

    private fun sounds(filmed: (Int) -> Boolean): List<Sound> =
        rows.filter { filmed(it.file) && it.heard && it.volume > 0 }.map { Sound(it.file, null, it.audioFrom, it.audioTo, audioFrom(it), it.volume) } +
            listOfNotNull(music?.takeIf { it.heard && it.volume > 0 && songTo(it) > songFrom(it) }?.let { Sound(-1, it.file, songFrom(it) - it.offset, songTo(it) - it.offset, songFrom(it), it.volume) })

    /** How many sounds the mix has; with none there is nothing to mix. */
    fun soundCount(filmed: Boolean) = soundCount { filmed }
    fun soundCount(filmed: (Int) -> Boolean) = sounds(filmed).size

    private fun soundInputs(filmed: (Int) -> Boolean, input: (Int) -> String) = sounds(filmed).flatMap { listOf("-ss", Export.sec(it.from), "-t", Export.sec(it.to - it.from), "-vn", "-i", it.file ?: input(it.film)) }

    /** The mix as a filtergraph ending in [a], its sounds being FFmpeg's inputs from number [first] on. */
    private fun soundGraph(filmed: (Int) -> Boolean, first: Int): String {
        val heard = sounds(filmed)
        require(heard.isNotEmpty()) { "everything is muted: nothing to mix" }
        // One sound at a time, not turned up, can't clip: it stays exactly as the camera recorded it.
        val overlaps = heard.any { it.volume > FULL } || heard.sortedBy { it.at }.zipWithNext().any { (a, b) -> a.at + a.to - a.from > b.at }
        return heard.withIndex().joinToString("") { (i, b) ->
            "[${first + i}:a:0]aresample=48000:async=1:first_pts=0,aformat=channel_layouts=stereo,${if (b.volume == FULL) "" else "volume=${b.volume / 100.0},"}adelay=${sample(b.at)}S:all=1[a$i];"
        } + heard.indices.joinToString("") { "[a$it]" } +
            "amix=inputs=${heard.size}:normalize=0:dropout_transition=0,${if (overlaps) "alimiter=limit=0.95:level=0:latency=1," else ""}apad,atrim=end_sample=${sample(length)}[a]"
    }

    // ---- export -----------------------------------------------------------------------------------------

    /**
     * A stretch of the exported picture: [frames] of video [file], or black when null, on screen [from]..<[to]. The first frame
     * appears at [from] (a cut may fall in the middle of one), every other at source time + [offset].
     */
    data class Shot(val frames: IntRange?, val offset: Long, val from: Long, val to: Long, val file: Int = 0)

    /** [runs] as whole frames. Anything on screen for less than [SLIVER_US] is left out and its neighbour fills in: no eye or player shows it. */
    fun shots(): List<Shot> {
        val kept = runs().filter { it.to - it.from >= SLIVER_US }
        return kept.mapIndexed { i, r ->
            val from = if (i == 0) 0L else r.from; val to = kept.getOrNull(i + 1)?.from ?: length
            val b = r.block ?: return@mapIndexed Shot(null, 0, from, to)
            val pts = b.pts
            val first = (Export.countBelow(pts, r.from + SLIVER_US - b.offset + 1) - 1).coerceIn(b.video)
            val last = (Export.countBelow(pts, r.to - SLIVER_US - b.offset + 1) - 1).coerceIn(first, b.video.last)
            Shot(first..last, b.offset, from, to, b.file)
        }
    }

    /** What an export needs of one of the videos: its probe, cut to its crop, and a fresh URL for each FFmpeg input. */
    class Film(val probe: Export.Probe, val input: () -> String)

    fun exportJob(input: () -> String, probe: Export.Probe, hardware: Boolean, scratchDir: String, meta: List<String> = emptyList(), batch: Int = BATCH, preset: Compress.Preset? = null): Export.Job =
        exportJob(mapOf((reels.firstOrNull()?.id ?: 0) to Film(probe, input)), hardware, scratchDir, meta, batch, preset)

    /**
     * The new video as FFmpeg runs, all inside [scratchDir], the app's private cache: FFmpeg never writes to shared
     * storage ([Library.save] copies the result out). The picture comes in batches of [batch] shots,
     * then one last run that joins the batches without re-encoding, mixes the sound and restores the camera's rotation flag.
     * Batches because every shot is an input with its own decoder: 20 in one run took 1.4 GB, and a phone has few hardware decoders.
     * With a [preset] everything still goes through one encode: cutting, joining and compressing in separate steps cost quality, size and
     * time at each (README). Its B-frames, which save it up to half its size, join on the exact tick too: every batch is whole in itself.
     * [films] are the videos by number. The first one gives the shape; where another differs, each frame is fitted into it ([Fit]) in the same encode.
     */
    fun exportJob(films: Map<Int, Film>, hardware: Boolean, scratchDir: String, meta: List<String> = emptyList(), batch: Int = BATCH, preset: Compress.Preset? = null): Export.Job {
        val lead = films.getValue(reels.first().id).probe
        val fit = if (reels.all { films.getValue(it.id).probe.looksLike(lead) }) null else Export.Fit(lead)
        val fastest = reels.map { films.getValue(it.id).probe }.maxBy { it.fps }
        val probe = fit?.result(fastest) ?: if (fastest.fps == lead.fps) lead else fastest
        val filmed = { f: Int -> films.getValue(f).probe.hasAudio }; val input = { f: Int -> films.getValue(f).input() }
        val quiet = listOf("-y", "-hide_banner", "-benchmark", "-v", "info")
        val sound = soundCount(filmed) > 0
        fun mix(first: Int) = if (sound) soundInputs(filmed, input) + listOf("-filter_complex", soundGraph(filmed, first)) else emptyList()
        val mixed = if (sound) listOf("-map", "[a]") + (if (preset == null) Export.AUDIO_ENCODER else Export.audioEncoder(192)) else emptyList()
        // Nothing cut or cropped: the camera's own picture, bit for bit, with its rotation flag.
        if (blocks.isEmpty() && !several && preset == null && probe.crop == null) return Export.Job(listOf(quiet + listOf("-i", input(reels.first().id)) + mix(1) + listOf("-map", "0:v:0", "-c:v", "copy") + mixed + meta +
            listOf("-movflags", "+faststart", "$scratchDir/final.mp4")), "$scratchDir/final.mp4")
        val format = if (preset?.deep == true) (if (hardware) "p010le" else "yuv420p10le") else if (hardware) "nv12" else "yuv420p"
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
                    val film = films.getValue(shot.file).probe; val pts = film.pts
                    val (from, duration) = Export.window(pts, shot.frames.first, shot.frames.last)
                    if (hardware) inputs += film.decoder
                    inputs += listOf("-noautorotate", "-ss", Export.sec(from), "-t", Export.sec(duration), "-an", "-i", input(shot.file))
                    "[${k++}:v:0]${fit?.filter(film)?.plus(",") ?: ""}format=$format,setsar=1,settb=1/$TICKS,setpts='if(eq(N,0),$at,PTS-STARTPTS+(${tick(shot.offset + pts[shot.frames.first]) - start}))'[s$i];"
                }
            } + shots.indices.joinToString("") { "[s$it]" } + "interleave=n=${shots.size}${if (fit == null) ",${probe.frame}" else ""}[v]"
            quiet + inputs + listOf("-filter_complex", graph, "-map", "[v]", "-fps_mode", "passthrough", "-enc_time_base:v", "1:$TICKS") +
                (preset?.video?.invoke(probe) ?: Export.videoEncoder(probe, hardware)) + listOf("-video_track_timescale", "$TICKS", "$scratchDir/part$n.mp4")
        }
        // Each batch lasts exactly until the next one starts, whatever its own file says.
        val list = "ffconcat version 1.0\n" + batches.withIndex().joinToString("") { (n, s) ->
            "file part$n.mp4\nduration ${Export.sec(Math.round((tick(s.last().to) - tick(s.first().from)) * 1e6 / TICKS))}\n"
        }
        val join = quiet + (if (probe.rotation != 0) listOf("-display_rotation:v:0", "${probe.rotation}") else emptyList()) +
            listOf("-f", "concat", "-i", "$scratchDir/parts.txt") + mix(1) +
            listOf("-map", "0:v:0", "-c:v", "copy", "-video_track_timescale", "$TICKS") + (if (preset?.hevc == true) listOf("-tag:v", "hvc1") else emptyList()) + mixed +
            meta + listOf("-movflags", "+faststart", "$scratchDir/final.mp4")
        return Export.Job(pictures + listOf(join), "$scratchDir/final.mp4", batches.map { it.first().from / 1000 } + (length / 1000), mapOf("$scratchDir/parts.txt" to list))
    }

    companion object {
        const val RATE = 48_000
        const val FRAME_BYTES = 4 // stereo, 16-bit
        const val TICKS = 90_000 // the exported picture's clock, per second: the camera's own
        const val SLIVER_US = 1000L
        const val BATCH = 4
        /** The number of the whole video's block; clips count from 1. */
        const val WHOLE = 0
        /** As recorded, and the most a sound can be turned up, in percent. */
        const val FULL = 100
        const val LOUDEST = 200
        private const val LEAST_US = 200_000L
        private const val UNDOS = 50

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
