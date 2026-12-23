package dev.crops

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.stream.Collectors

/**
 * One project as it was left: which video, its clips and how the result is laid out, where the white lines and the zoom were, and
 * what was made of it. The video itself is only referred to. Saved as JSON; the format is described in SESSIONS.md.
 */
data class SavedSession(
    val id: String, val savedMs: Long,
    /** The video's URI, name and full path, and what tells it from any other: its number of frames and its last frame's time. */
    val video: String, val name: String, val path: String?, val frames: Int, val lastUs: Long,
    /** [picks] is the picked clip; before 0.18.0 any number of them, in the order they were to be joined. [pendingIn]: a clip was begun there. */
    val clips: List<Clip>, val picks: List<Int> = emptyList(), val pendingIn: Int? = null, val nextId: Int,
    /** The frame under the strip's white line, and the strip's zoom. */
    val frame: Int = 0, val zoom: Float = Timeline.DEFAULT_LEVEL.toFloat(),
    /** The result was being looked at, not the strip. */
    val onResult: Boolean = false, val studio: Edit? = null,
    /** What was saved or tried, oldest first. Only [Sessions.record] changes it: work can go on after another project was opened. */
    val jobs: List<Job> = emptyList(),
    /** The part of the picture that is kept; null: all of it. */
    val crop: Crop? = null,
    /** What the owner called it; before 0.25.0, and until it is named, there is only [name]. When it was made: before 0.25.0 its [id] says. */
    val title: String? = null, val createdMs: Long = created(id) ?: savedMs,
    /** All its videos where there are or were several: [video] is then the first again, and [open] the one on the strip. */
    val films: List<Film> = emptyList(), val open: Int = 0,
) {
    /** One video of several, with a number it keeps; [frame] is where its strip was left. */
    data class Film(val id: Int, val video: String, val name: String, val path: String?, val frames: Int, val lastUs: Long, val crop: Crop? = null, val frame: Int = 0) {
        fun matches(p: Export.Probe) = p.pts.size == frames && p.pts.last() == lastUs
    }
    /** Its videos, be it one or several. */
    val all get() = films.ifEmpty { listOf(Film(0, video, name, path, frames, lastUs, crop, frame)) }
    /** The result: rows from the top, whether they were placed by hand, the white line, and whether every row was showing. */
    data class Edit(val rows: List<Studio.Block>, val edited: Boolean, val at: Long, val layers: Boolean = false, val music: Studio.Music? = null)

    /** The result this file describes, whichever version wrote it: before 0.18.0 clips could be picked for it, or have none yet. */
    fun result(pts: LongArray): Studio {
        val order = if (picks.size > 1) picks.mapNotNull { id -> clips.find { it.id == id } }.let { it + (clips - it.toSet()) } else clips
        return Studio(pts, studio?.rows.orEmpty(), studio?.edited ?: false, order, nextId, studio?.music, crop)
    }
    /** The same of several videos, whose frame times are [reels]. */
    fun result(reels: List<Studio.Reel>) = Studio(reels, studio?.rows.orEmpty(), studio?.edited ?: false, clips, nextId, studio?.music, all.mapNotNull { f -> f.crop?.let { f.id to it } }.toMap())

    /**
     * One press of Export or Compress, with a copy of what it was asked for, so it can run again after the edit has moved on:
     * [rows] are Studio's timeline, with [music] under it; else [clips] are joined in this order; with neither it is the whole video. All cut to [crop].
     * Of a project of several videos: [films] are those it needs, each with its crop, and [title] names the file.
     */
    data class Job(val id: String, val atMs: Long, val preset: String? = null, val clips: List<Clip> = emptyList(), val rows: List<Studio.Block> = emptyList(), val stages: List<Stage>, val music: Studio.Music? = null, val crop: Crop? = null,
                   val films: List<Film> = emptyList(), val title: String? = null) {
        /** How it stands: its first stage that isn't saved, else the last one. Running, but not in this app any more: cut short. */
        fun state(live: String?): State = (stages.firstOrNull { it.state != State.SAVED } ?: stages.last()).state
            .let { if (it == State.RUNNING && id != live) State.INTERRUPTED else it }
        /** The stage the state is about. */
        val at get() = stages.firstOrNull { it.state != State.SAVED } ?: stages.last()
        fun with(stage: Stage) = copy(stages = stages.map { if (it.what == stage.what) stage else it })
    }

    /** One file to make: its address and size once saved, FFmpeg's last words if it failed. */
    data class Stage(val what: String, val state: State = State.WAITING, val file: String? = null, val name: String? = null, val bytes: Long? = null, val error: String? = null)

    /** [INTERRUPTED] is never written: it is a [RUNNING] whose app is gone. */
    enum class State { WAITING, RUNNING, SAVED, FAILED, CANCELLED, INTERRUPTED }

    fun matches(p: Export.Probe) = p.pts.size == frames && p.pts.last() == lastUs

    fun encode(): String = JSONObject().put("crops_session", if (films.isEmpty() && jobs.all { it.films.isEmpty() }) 1 else VERSION).put("id", id).put("saved", savedMs)
        .put("video", JSONObject().put("uri", video).put("name", name).putOpt("path", path).put("frames", frames).put("lastUs", lastUs))
        .put("clips", clips(clips))
        .put("picks", JSONArray(picks)).putOpt("pendingIn", pendingIn).put("nextId", nextId)
        .put("frame", frame).put("zoom", zoom.toDouble()).put("tab", if (onResult) "studio" else "crops")
        .putOpt("studio", studio?.let { s -> JSONObject().put("edited", s.edited).put("at", s.at).put("layers", s.layers).put("rows", rows(s.rows)).putOpt("music", s.music?.let(::music)) })
        .putOpt("crop", crop?.json()).putOpt("title", title).put("created", createdMs)
        .apply { if (films.isNotEmpty()) put("files", films(films)).put("open", open) }
        .putOpt("jobs", jobs.takeIf { it.isNotEmpty() }?.let { all -> JSONArray(all.map { j ->
            JSONObject().put("id", j.id).put("at", j.atMs).putOpt("preset", j.preset)
                .putOpt("clips", j.clips.takeIf { it.isNotEmpty() }?.let(::clips)).putOpt("rows", j.rows.takeIf { it.isNotEmpty() }?.let(::rows)).putOpt("music", j.music?.let(::music)).putOpt("crop", j.crop?.json())
                .putOpt("files", j.films.takeIf { it.isNotEmpty() }?.let(::films)).putOpt("title", j.title)
                .put("stages", JSONArray(j.stages.map { s -> JSONObject().put("what", s.what).put("state", s.state.name.lowercase(java.util.Locale.ROOT))
                    .putOpt("file", s.file).putOpt("name", s.name).putOpt("bytes", s.bytes).putOpt("error", s.error) }))
        }) })
        .toString()

    companion object {
        /** 2: clips of several videos, which 0.24.0 would cut from the wrong one. A project of one is still written as 1. Raise only when older apps could no longer read a file rightly; new optional fields don't need it. */
        const val VERSION = 2
        const val EXPORT = "export"
        const val COMPRESS = "compress"

        private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
        private fun clips(l: List<Clip>) = JSONArray(l.map { JSONObject().put("id", it.id).put("from", it.a).put("to", it.b).putOpt("file", it.file.takeIf { f -> f != 0 }) })
        private fun films(l: List<Film>) = JSONArray(l.map { JSONObject().put("id", it.id).put("uri", it.video).put("name", it.name).putOpt("path", it.path).put("frames", it.frames).put("lastUs", it.lastUs).putOpt("crop", it.crop?.json()).put("frame", it.frame) })
        /** When a project was made, from its number: `yyyyMMdd-HHmmss-…`. */
        fun created(id: String): Long? = Regex("\\d{8}-\\d{6}").matchAt(id, 0)?.let { runCatching { java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).parse(it.value)!!.time }.getOrNull() }
        private fun rows(l: List<Studio.Block>) = JSONArray(l.map { b -> JSONObject().put("id", b.id).put("from", b.video.first).put("to", b.video.last)
            .put("soundFrom", b.audioFrom).put("soundTo", b.audioTo).put("offset", b.offset).put("seen", b.seen).put("heard", b.heard).putOpt("volume", b.volume.takeIf { it != Studio.FULL }).putOpt("file", b.file.takeIf { it != 0 }) })
        private fun music(m: Studio.Music) = JSONObject().put("id", m.id).put("file", m.file).put("name", m.name).put("length", m.length)
            .put("offset", m.offset).put("from", m.from).put("to", m.to).put("heard", m.heard).put("volume", m.volume)
        private fun JSONObject.music() = optJSONObject("music")?.run { Studio.Music(getInt("id"), getString("file"), getString("name"), getLong("length"),
            getLong("offset"), getLong("from"), getLong("to"), optBoolean("heard", true), optInt("volume", Studio.FULL)) }
        private fun JSONObject.text(key: String) = optString(key).ifEmpty { null }

        /** Null for anything that isn't a whole session this version can read. Fields it doesn't know are ignored. */
        fun decode(text: String): SavedSession? = runCatching { read(text) }.getOrNull()

        /** [decode], failing with the reason. */
        fun read(text: String): SavedSession {
            val o = JSONObject(text)
            require(o.getInt("crops_session") <= VERSION) { "made by a newer Crops" }
            val v = o.getJSONObject("video"); val n = v.getInt("frames")
            fun films(a: JSONArray?) = a?.objects().orEmpty().map { f -> f.getInt("frames").let { m -> Film(f.getInt("id"), f.getString("uri"), f.getString("name"), f.text("path"), m, f.getLong("lastUs"), Crop.of(f.optJSONObject("crop")), f.optInt("frame").coerceIn(0, m - 1)) } }
            val films = films(o.optJSONArray("files"))
            fun frames(j: JSONObject, films: List<Film>) = (j.getInt("from")..j.getInt("to")).also { val m = if (films.isEmpty()) n else films.first { f -> f.id == j.optInt("file") }.frames; require(it.first in 0..it.last && it.last < m) { "frames $it of $m" } }
            fun clips(a: JSONArray, films: List<Film>) = a.objects().map { j -> frames(j, films).let { Clip(j.getInt("id"), it.first, it.last, j.optInt("file")) } }
            fun rows(a: JSONArray, films: List<Film>) = a.objects().map { j -> Studio.Block(j.getInt("id"), frames(j, films), j.getLong("soundFrom"), j.getLong("soundTo"), j.getLong("offset"), j.optBoolean("seen", true), j.optBoolean("heard", true), j.optInt("volume", Studio.FULL), j.optInt("file")) }
            val clips = clips(o.getJSONArray("clips"), films)
            return SavedSession(o.getString("id"), o.getLong("saved"),
                v.getString("uri"), v.getString("name"), v.text("path"), n, v.getLong("lastUs"), clips,
                o.optJSONArray("picks")?.let { a -> (0 until a.length()).map(a::getInt) }.orEmpty().filter { id -> clips.any { it.id == id } },
                if (o.has("pendingIn")) o.getInt("pendingIn").coerceIn(0, n - 1) else null,
                o.optInt("nextId", 1).coerceAtLeast((clips.maxOfOrNull { it.id } ?: 0) + 1),
                o.optInt("frame").coerceIn(0, n - 1), o.optDouble("zoom", Timeline.DEFAULT_LEVEL.toDouble()).toFloat(), o.optString("tab") == "studio" && o.optJSONObject("studio")?.optBoolean("open", true) == true,
                o.optJSONObject("studio")?.let { s ->
                    Edit(rows(s.getJSONArray("rows"), films), s.optBoolean("edited"), s.optLong("at"), s.optBoolean("layers", s.optBoolean("edited")), s.music())
                },
                o.optJSONArray("jobs")?.objects().orEmpty().map { j ->
                    val own = films(j.optJSONArray("files"))
                    Job(j.getString("id"), j.getLong("at"), j.text("preset"), j.optJSONArray("clips")?.let { clips(it, own) }.orEmpty(), j.optJSONArray("rows")?.let { rows(it, own) }.orEmpty(),
                        j.getJSONArray("stages").objects().map { s ->
                            Stage(s.getString("what"), State.valueOf(s.getString("state").uppercase(java.util.Locale.ROOT)), s.text("file"), s.text("name"), if (s.has("bytes")) s.getLong("bytes") else null, s.text("error"))
                        }.also { require(it.isNotEmpty()) { "a job without stages" } }, j.music(), Crop.of(j.optJSONObject("crop")), own, j.text("title"))
                }, Crop.of(o.optJSONObject("crop")), o.text("title"), if (o.has("created")) o.getLong("created") else created(o.getString("id")) ?: o.getLong("saved"),
                films, o.optInt("open"))
        }
    }
}

/**
 * The projects: one small file each in the app's private storage, replaced whole or not at all ([AtomicFile]). Everything that
 * writes runs on [io], one thread for the whole app, so an edit and a finished export never overwrite each other.
 */
class Sessions(private val dir: File) {
    /** A file that is there but can't be read, and why. It is shown and left as it is. */
    data class Unreadable(val id: String, val savedMs: Long, val why: String)
    class All(val sessions: List<SavedSession>, val unreadable: List<Unreadable>)

    private fun file(id: String) = AtomicFile(File(dir, "$id.json"))
    private fun files() = dir.listFiles { f -> f.extension == "json" }.orEmpty()
    val isEmpty get() = files().isEmpty()

    private fun write(s: SavedSession): Int {
        dir.mkdirs()
        val bytes = s.encode().toByteArray(); val f = file(s.id)
        val out = f.startWrite()
        try { out.write(bytes); f.finishWrite(out) } catch (e: Exception) { f.failWrite(out); throw e }
        return bytes.size
    }

    /** Save the edit in [s]. The jobs already in its file stay. Returns the file's size. */
    fun save(s: SavedSession): Int = write(s.copy(jobs = load(s.id)?.jobs ?: s.jobs))

    /** Add [job] to project [id], or replace it there. False if the project was removed meanwhile. */
    fun record(id: String, job: SavedSession.Job): Boolean {
        val s = load(id) ?: return false
        write(s.copy(jobs = if (s.jobs.any { it.id == job.id }) s.jobs.map { if (it.id == job.id) job else it } else s.jobs + job))
        return true
    }

    fun load(id: String): SavedSession? = runCatching { SavedSession.decode(String(file(id).readFully())) }.getOrNull()

    /** Every project, last used first, and every file that can't be read. */
    fun all(): All {
        val read = files().asList().parallelStream().map { f -> f to runCatching { SavedSession.read(String(AtomicFile(f).readFully())) } }.collect(Collectors.toList())
        return All(read.mapNotNull { it.second.getOrNull() }.sortedByDescending { it.savedMs },
            read.mapNotNull { (f, r) -> r.exceptionOrNull()?.let { Unreadable(f.nameWithoutExtension, f.lastModified(), it.message ?: "$it") } }.sortedByDescending { it.savedMs })
    }

    fun list(): List<SavedSession> = all().sessions

    /** Take a project off the list, readable or not. [undo] brings it back, until the next one is removed. */
    fun remove(id: String) {
        dir.listFiles { f -> f.extension == REMOVED }.orEmpty().forEach { it.delete() }
        File(dir, "$id.json").renameTo(File(dir, "$id.json.$REMOVED"))
    }

    fun undo(id: String) = File(dir, "$id.json.$REMOVED").renameTo(File(dir, "$id.json"))

    /** Throw away the songs in [folder] that no project uses. Not today's: Undo may still want one back. Nor any while a project can't be read. */
    fun tidySongs(folder: File) {
        val old = folder.listFiles { f -> f.lastModified() < System.currentTimeMillis() - 86_400_000L }.orEmpty().ifEmpty { return }
        val all = all(); val gone = dir.listFiles { f -> f.extension == REMOVED }.orEmpty().map { SavedSession.decode(it.readText()) ?: return }
        if (all.unreadable.isNotEmpty()) return
        val used = (all.sessions + gone).flatMap { s -> listOf(s.studio?.music) + s.jobs.map { it.music } }.mapNotNull { it?.file }.toSet()
        old.filter { it.path !in used }.forEach { android.util.Log.i(TAG, "song: ${it.name} not used any more, deleted"); it.delete() }
    }

    // ---- work cut short ----

    /** Names the project being worked for while FFmpeg runs. Still there at the next start: that work was cut short. */
    private val working get() = File(dir, "working")

    fun began(id: String, job: SavedSession.Job) { live = job.id; record(id, job); working.writeText(id) }
    fun ended(id: String, job: SavedSession.Job) { record(id, job); working.delete(); live = null }

    /** The project whose work was cut short when the app last ended; told once. */
    fun cutShort(): SavedSession? {
        if (live != null || !working.exists()) return null
        val id = working.readText(); working.delete()
        return load(id)
    }

    companion object {
        private const val REMOVED = "removed"
        fun of(context: android.content.Context) = Sessions(File(context.filesDir, "sessions"))
        val io: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "projects") }
        /** The job running in this process, if any. */
        @Volatile internal var live: String? = null
    }
}

/**
 * Lasting permission to read a picked video. Android keeps at most 512 per app, so Crops stays under that by itself and
 * chooses which to give up: first videos of no project, then those of the projects not used the longest.
 */
object Access {
    const val MOST = 480

    /** Which of [held] (URI and when it was given) to give up, never [keep]. [used]: when each project's video was last used. */
    fun surplus(held: List<Pair<String, Long>>, used: Map<String, Long>, keep: String, most: Int = MOST): List<String> =
        if (held.size <= most) emptyList()
        else held.filter { it.first != keep }.sortedWith(compareBy({ used[it.first] ?: 0L }, { it.second })).take(held.size - most).map { it.first }
}
