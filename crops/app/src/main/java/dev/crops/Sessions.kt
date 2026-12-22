package dev.crops

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One edit as it was left: which video, its marks and clips, Studio's timeline, and where the white lines and zooms were.
 * The video itself is only referred to. Saved as JSON; the format is described in SESSIONS.md.
 */
data class SavedSession(
    val id: String, val savedMs: Long,
    /** The video's URI, name and full path, and what tells it from any other: its number of frames and its last frame's time. */
    val video: String, val name: String, val path: String?, val frames: Int, val lastUs: Long,
    val clips: List<Session.Clip>, val picks: List<Int> = emptyList(), val multi: Boolean = false, val pendingIn: Int? = null, val nextId: Int,
    /** The frame under the strip's white line, and the strip's zoom. */
    val frame: Int = 0, val zoom: Float = Timeline.DEFAULT_LEVEL.toFloat(),
    val studioTab: Boolean = false, val studio: Edit? = null,
) {
    /** Studio's timeline: rows from the top, whether they were edited by hand, the white line and zoom, and whether step 2 was showing. */
    data class Edit(val rows: List<Studio.Block>, val edited: Boolean, val at: Long, val zoom: Float, val open: Boolean)

    fun matches(p: Export.Probe) = p.pts.size == frames && p.pts.last() == lastUs

    fun encode(): String = JSONObject().put("crops_session", VERSION).put("id", id).put("saved", savedMs)
        .put("video", JSONObject().put("uri", video).put("name", name).putOpt("path", path).put("frames", frames).put("lastUs", lastUs))
        .put("clips", JSONArray(clips.map { JSONObject().put("id", it.id).put("from", it.a).put("to", it.b) }))
        .put("picks", JSONArray(picks)).put("multi", multi).putOpt("pendingIn", pendingIn).put("nextId", nextId)
        .put("frame", frame).put("zoom", zoom.toDouble()).put("tab", if (studioTab) "studio" else "crops")
        .putOpt("studio", studio?.let { s -> JSONObject().put("edited", s.edited).put("at", s.at).put("zoom", s.zoom.toDouble()).put("open", s.open)
            .put("rows", JSONArray(s.rows.map { b -> JSONObject().put("id", b.id).put("from", b.video.first).put("to", b.video.last)
                .put("soundFrom", b.audioFrom).put("soundTo", b.audioTo).put("offset", b.offset).put("seen", b.seen).put("heard", b.heard) })) })
        .toString()

    companion object {
        /** Raise only when older apps could no longer read a file rightly; new optional fields don't need it. */
        const val VERSION = 1

        private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

        /** Null for anything that isn't a whole session this version can read. Fields it doesn't know are ignored. */
        fun decode(text: String): SavedSession? = runCatching {
            val o = JSONObject(text)
            if (o.getInt("crops_session") > VERSION) return null
            val v = o.getJSONObject("video"); val n = v.getInt("frames")
            fun frames(j: JSONObject) = (j.getInt("from")..j.getInt("to")).also { require(it.first in 0..it.last && it.last < n) }
            val clips = o.getJSONArray("clips").objects().map { j -> frames(j).let { Session.Clip(j.getInt("id"), it.first, it.last) } }
            SavedSession(o.getString("id"), o.getLong("saved"),
                v.getString("uri"), v.getString("name"), v.optString("path").ifEmpty { null }, n, v.getLong("lastUs"), clips,
                o.optJSONArray("picks")?.let { a -> (0 until a.length()).map(a::getInt) }.orEmpty().filter { id -> clips.any { it.id == id } },
                o.optBoolean("multi"), if (o.has("pendingIn")) o.getInt("pendingIn").coerceIn(0, n - 1) else null,
                o.optInt("nextId", 1).coerceAtLeast((clips.maxOfOrNull { it.id } ?: 0) + 1),
                o.optInt("frame").coerceIn(0, n - 1), o.optDouble("zoom", Timeline.DEFAULT_LEVEL.toDouble()).toFloat(), o.optString("tab") == "studio",
                o.optJSONObject("studio")?.let { s ->
                    Edit(s.getJSONArray("rows").objects().map { j -> Studio.Block(j.getInt("id"), frames(j), j.getLong("soundFrom"), j.getLong("soundTo"), j.getLong("offset"), j.optBoolean("seen", true), j.optBoolean("heard", true)) },
                        s.optBoolean("edited"), s.optLong("at"), s.optDouble("zoom", Timeline.DEFAULT_LEVEL.toDouble()).toFloat(), s.optBoolean("open"))
                })
        }.getOrNull()
    }
}

/** The saved sessions: one small file each in the app's private storage, replaced whole or not at all ([AtomicFile]). */
class Sessions(private val dir: File) {
    private fun file(id: String) = AtomicFile(File(dir, "$id.json"))

    fun save(s: SavedSession): Int {
        dir.mkdirs()
        val bytes = s.encode().toByteArray(); val f = file(s.id)
        val out = f.startWrite()
        try { out.write(bytes); f.finishWrite(out) } catch (e: Exception) { f.failWrite(out); throw e }
        return bytes.size
    }

    fun load(id: String): SavedSession? = runCatching { SavedSession.decode(String(file(id).readFully())) }.getOrNull()

    /** Every readable session, last used first. */
    fun list(): List<SavedSession> = dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { load(it.nameWithoutExtension) }.sortedByDescending { it.savedMs }

    fun delete(id: String) = file(id).delete()
}
