package dev.crops

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Log
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Makes files, for the whole app: one [SavedSession.Job] at a time, saved in Downloads. It belongs to no window, so a window that closes or opens meanwhile changes nothing: it finds the work here.
 * What happened is written down in the job's project ([Sessions]) as it happens.
 */
object Work {
    /** A video a job is cut from, and its number in the project. */
    class Source(val uri: Uri, val path: String?, val name: String, val probe: Export.Probe, val id: Int = 0) {
        fun cropped(c: Crop?) = if (c == probe.crop) this else Source(uri, path, name, probe.cropped(c), id)
    }

    /** How it stands. [stats]: FFmpeg's last report on the stage of [job] that is running, which makes [frames] frames, [lengthMs] long. */
    class State(val project: String?, val job: SavedSession.Job, val running: Boolean, val percent: Int = 0, val stats: Stats? = null, val frames: Int = 0, val lengthMs: Long = 0,
                /** Once it is over: what to tell. */
                val message: String? = null) {
        val stage get() = job.at
    }

    /** The work under way, or the last one, until the app ends. */
    @Volatile var state: State? = null
        private set
    val running get() = state?.takeIf { it.running }

    /** Told of every change, on the main thread: the window on screen. */
    var listener: ((State) -> Unit)? = null
    /** Whether anyone is looking: the window then tells how it ended, else a notification. */
    var watched = false

    private val main = Handler(Looper.getMainLooper())
    private var run: Run? = null

    private fun publish(s: State) { state = s; main.post { if (state === s || !s.running) listener?.invoke(s) } }

    /** What was left behind by an app that was killed while working. */
    fun clean(context: Context) = listOf(SCRATCH, "export", "compress").forEach { File(context.cacheDir, it).deleteRecursively() }

    /**
     * Do [job], for [project]. False if something else is being made. Call it while the app is on screen: Android starts no such work from behind.
     */
    fun start(context: Context, project: String?, job: SavedSession.Job, source: Source) = start(context, project, job, listOf(source))
    /** [sources]: the project's videos, at least those that [job] needs. */
    fun start(context: Context, project: String?, job: SavedSession.Job, sources: List<Source>): Boolean {
        if (WorkService.title != null) return false
        run = Run(context.applicationContext, project, job, sources)
        run!!.start() // only now: a cancel in its first moment must find it
        return true
    }

    /** Stop the running stage, at once. What is saved stays. */
    fun cancel() { run?.takeIf { running != null }?.cancel() }

    private fun folder(job: SavedSession.Job) = if (job.preset != null) Compress.FOLDER else if (job.rows.isNotEmpty()) STUDIO_FOLDER else "crops"
    private fun stamp() = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(java.util.Date())
    private const val SCRATCH = "work"

    /** One job from start to end, on its own thread. */
    private class Run(val c: Context, val project: String?, var job: SavedSession.Job, given: List<Source>) {
        /** The videos of the job, each cut to its crop, in the project's order. */
        private val sources = if (job.films.isEmpty()) listOf(given.first().cropped(job.crop)) else job.films.map { f -> given.first { it.id == f.id }.cropped(f.crop) }
        private val source get() = sources.first()
        private val sessions = Sessions.of(c)
        private val scratch = File(c.cacheDir, "$SCRATCH/${job.id}-${System.nanoTime()}")
        private val engine = Engine.instance
        private val told = StringBuilder()
        private var began = 0L; private var lengthMs = 0L
        private lateinit var worker: Thread
        @Volatile private var cancelled = false
        /** FFmpeg is at it, so a cancel can end the job right away; while a finished file is being saved, it waits for that. */
        private var encoding = false
        private var over = false

        private fun write(what: () -> Unit) { if (project != null) Sessions.io.execute { runCatching(what).onFailure { Log.e(TAG, "project: $project work not written down", it) } } }

        /** The next stage is under way. */
        private fun begin(stage: SavedSession.Stage) {
            job = job.with(stage.copy(state = SavedSession.State.RUNNING, name = name(), error = null))
            began = System.nanoTime(); lengthMs = 0
        }

        fun start() {
            begin(job.at)
            state = State(project, job, true)
            WorkService.start(c, title())
            Sessions.live = job.id
            val first = job
            write { sessions.began(project!!, first) }
            worker = thread(name = "work", start = false) { work() }
            worker.start() // only now: it may be cancelled at once, by its name
            listener?.invoke(state!!)
        }

        private fun work() {
            val done = make()
            synchronized(this) { if (!over) { end(done); finish() } } // else cancelled meanwhile, and long since told
        }

        /**
         * FFmpeg stops only after the frames already in the encoder: 5 s for x265 on a computer, more on the phone. Nobody has to
         * wait for that: the job is over now, its thread throws the rest away when FFmpeg is done.
         */
        fun cancel(): Unit = synchronized(this) {
            if (over || cancelled) return
            Log.i(TAG, "work: cancelled${if (encoding) "" else ", after this file is saved"}")
            cancelled = true
            engine.cancel(worker)
            if (encoding) { end(job.at.copy(state = SavedSession.State.CANCELLED)); finish() }
        }

        /** The running stage came to its end, as [done]. */
        private fun end(done: SavedSession.Stage) {
            job = job.with(done)
            val ms = (System.nanoTime() - began) / 1_000_000
            Log.i(TAG, "work: ${done.what} ${done.state}${done.file?.let { " $it, ${done.bytes} bytes" } ?: ""} after $ms ms" +
                if (lengthMs > 0) ", %.1fx real time".format(Locale.US, lengthMs / ms.coerceAtLeast(1).toDouble()) else "")
            if (done.state == SavedSession.State.SAVED) job.preset?.let { Compress.learn(c, Compress.preset(it), ms, lengthMs) }
            if (told.isNotEmpty()) told.append('\n')
            told.append(tell(done, ms))
        }

        private fun finish() {
            over = true
            val last = job; val message = told.toString()
            write { sessions.ended(project!!, last) }
            Sessions.live = null
            val s = State(project, last, false, 100, message = message)
            state = s
            main.post {
                WorkService.finish(c, message, !watched)
                listener?.invoke(s)
            }
        }

        private fun name() = when {
            job.title != null -> job.title!!.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "-").replace(Regex("\\p{Z}"), " ").let { t -> job.preset?.let { Compress.fileName(t, stamp(), Compress.preset(it)) } ?: Export.studioName(t, stamp()) }
            job.preset != null -> Compress.fileName(source.name, stamp(), Compress.preset(job.preset!!))
            job.rows.isNotEmpty() -> Export.studioName(source.name, stamp())
            else -> Export.fileName(source.name, stamp(), job.clips.map { it.id })
        }

        private fun title() = job.at.let { s ->
            job.preset?.let { c.getString(R.string.compressing, Compress.preset(it).name, s.name) } ?: c.getString(R.string.exporting, s.name)
        }

        private fun tell(s: SavedSession.Stage, ms: Long): String {
            fun size(b: Long) = Formatter.formatShortFileSize(c, b)
            return when (s.state) {
                SavedSession.State.SAVED -> {
                    val from = if (s.what == SavedSession.COMPRESS) Library.sizeOf(c, source.uri, 0).takeIf { it > 0 } else null
                    if (from == null) c.getString(R.string.saved, "Download/${folder(job)}/${s.name}", size(s.bytes!!), ms / 1000.0)
                    else c.getString(R.string.compressed, s.name, size(from), size(s.bytes!!), (s.bytes * 100 / from).toInt(), DateUtils.formatElapsedTime(ms / 1000))
                }
                SavedSession.State.CANCELLED -> c.getString(R.string.cancelled)
                else -> c.getString(if (job.preset == null) R.string.failed else R.string.compress_failed)
            }
        }

        // ---- one stage ----------------------------------------------------------------------------------

        /** Make the running stage's file in the app's private cache, then save it as a new download. FFmpeg never writes to shared storage. */
        private fun make(): SavedSession.Stage {
            val stage = job.at
            val made = runCatching {
                scratch.deleteRecursively(); scratch.mkdirs()
                synchronized(this) { encoding = true }
                val (file, taken) = if (stage.what == SavedSession.EXPORT) export() else compress()
                synchronized(this) { encoding = false; if (cancelled) return@runCatching null }
                if (file == null) return@runCatching null
                val bytes = file.length(); val folder = folder(job)
                val uri = timed("work: copy $bytes bytes to Download/$folder") { Library.save(c, folder, stage.name!!, "video/mp4", taken) { java.nio.file.Files.copy(file.toPath(), it) } }
                stage.copy(state = SavedSession.State.SAVED, file = uri.toString(), name = Library.name(c, uri) ?: stage.name, bytes = bytes)
            }.onFailure { Log.e(TAG, "work: failed", it) }
            synchronized(this) { encoding = false }
            scratch.deleteRecursively()
            return made.getOrNull() ?: stage.copy(state = SavedSession.State.FAILED, error = made.exceptionOrNull()?.toString() ?: engine.failure())
        }

        /** MediaCodec first; if the phone refuses, or loses any of the [frames] there must be, FFmpeg's own decoder and encoder. */
        private fun either(frames: Int?, run: (hardware: Boolean) -> File?): File? = listOf(true, false).firstNotNullOfOrNull { hw ->
            if (cancelled) return@firstNotNullOfOrNull null
            Log.i(TAG, "work: trying ${if (hw) "MediaCodec" else "software"}")
            val made = run(hw)
            if (made == null || !hw || frames == null) return@firstNotNullOfOrNull made
            val n = engine.ffprobe(Export.countArgs(made.path)).trim().trimEnd(',').toIntOrNull()
            made.takeIf { n == null || n == frames } ?: null.also { Log.w(TAG, "work: $n of $frames frames came through MediaCodec") }
        }

        private fun ffmpeg(args: List<String>, percent: (Stats) -> Long, frames: Int) = !cancelled && engine.ffmpegStats(args) { s ->
            if (cancelled) engine.cancel(worker) // asked for before FFmpeg was up
            else synchronized(this) {
                val at = percent(s).coerceIn(0, 100).toInt()
                WorkService.progress(c, at)
                if (!over) publish(State(project, job, true, at, s, frames, lengthMs))
            }
        }

        /** The clips joined, or Studio's timeline, as one new video, and when it was filmed. */
        private fun export(): Pair<File?, Long?> {
            val p = source.probe; val preset = job.preset?.let(Compress::preset); val studio = job.rows.isNotEmpty()
            val reels = sources.map { Studio.Reel(it.id, it.probe.pts) }; val by = sources.associateBy { it.id }
            val timeline = if (studio) Studio(reels, job.rows, true, music = job.music) else Studio(reels, job.clips)
            preset?.let { x -> sources.firstNotNullOfOrNull { x.unavailable(it.probe) } }?.let { error(it) }
            val shots = timeline.shots(); lengthMs = (timeline.length / 1000).coerceAtLeast(1)
            Log.i(TAG, "export: $lengthMs ms, ${shots.size} shots${preset?.let { ", ${it.id} (${it.name})" } ?: ""} as ${job.at.name}${p.crop?.let { ", ${p.frame}" } ?: ""}: " + shots.joinToString { (it.frames?.let { f -> "${if (sources.size > 1) Tints.letter(it.file) + " " else ""}f${f.first}..f${f.last}" } ?: "black") + " at ${it.from / 1000} ms" })
            // With no black in it, every frame is one of the source's: photos of it can then go back to the original.
            val clips = shots.map { it.frames ?: IntRange.EMPTY }.takeIf { it.none(IntRange::isEmpty) }
            // Of several videos it is dated like the first one that is seen in it.
            val seen = shots.filter { it.frames != null }.map { by.getValue(it.file) }; val dated = seen.firstOrNull { it.probe.creationUs != null }?.probe ?: p
            val taken = if (clips != null) Taken.ofExport(dated, clips) else dated.creationUs
            val meta = Export.metadataArgs(taken, clips?.let { Origin.of(if (studio) Origin.STUDIO else Origin.EXPORT, seen, it) })
            return either(clips?.sumOf { it.count() }) { hw ->
                val j = timeline.exportJob(by.mapValues { (_, s) -> Studio.Film(s.probe) { engine.input(c, s.uri) } }, hw, scratch.path, meta, preset = preset)
                j.texts.forEach { (path, text) -> File(path).writeText(text) }
                File(j.result).takeIf {
                    j.commands.indices.all { i -> timed("export: run ${i + 1} of ${j.commands.size}") { ffmpeg(j.commands[i], { s -> (j.startsMs[i] + s.timeMs) * 100 / lengthMs }, 0) } }
                }
            } to taken
        }

        /**
         * A smaller file of the whole source: like [export], but its sound is copied as it is.
         */
        private fun compress(): Pair<File?, Long?> {
            val preset = Compress.preset(job.preset!!); val from = source.uri; val p = source.probe
            preset.unavailable(p)?.let { error(it) }
            val origin = Origin.of(Origin.COMPRESS, from.toString(), source.path, p, listOf(0..p.pts.lastIndex))
            val meta = Export.metadataArgs(p.creationUs, origin)
            lengthMs = ((p.pts.last() - p.pts.first()) / 1000).coerceAtLeast(1)
            Log.i(TAG, "compress: ${preset.id} (${preset.name}): ${p.pts.size} frames, %.3f fps, rotation ${p.rotation}, audio ${p.audioCodec.ifEmpty { "none" }}, hdr ${p.hdr}, ${p.frame} -> ${job.at.name}".format(Locale.US, p.fps))
            val encoded = File(scratch, "encoded.mp4")
            // Counted in frames, not time: FFmpeg 9.1's time follows whichever stream muxed last, so it can run ahead and step back.
            val made = either(p.pts.size) { hw -> encoded.takeIf { ffmpeg(Compress.args(engine.input(c, from), p, preset, hw, encoded.path, meta), { s -> s.frame * 100 / p.pts.size }, p.pts.size) } } ?: return null to null
            val kept = if (p.rotation == 0) 0 else Compress.rotationOf(engine.ffprobe(Export.probeStreamsArgs(made.path)))
            if (kept == p.rotation) return made to p.creationUs // a single-input encode keeps the camera's rotation flag; else put it back
            Log.w(TAG, "compress: rotation $kept after encoding, restoring ${p.rotation} (stream copy)")
            val fixed = File(scratch, "final.mp4")
            return (if (engine.ffmpeg(Compress.fixRotationArgs(made.path, p.rotation, fixed.path, meta)) {}) fixed else made) to p.creationUs
        }
    }
}
