package dev.crops

import org.json.JSONArray
import org.json.JSONObject

/**
 * Where an artifact came from, written into the artifact itself (the MP4's "comment" tag), so it travels with the
 * file: no database to fall out of step, nothing lost when the app is reinstalled.
 *
 * It names the source video (its URI, and its full path for people), the source's frame count and last frame time
 * (to recognise it), and which source frames the artifact holds, in order: an export of clips 2 then 1 is
 * [[a2,b2],[a1,b1]]; a compressed video is [[0,last]]. Exports and compression keep every frame
 * (-fps_mode passthrough), so frame j of the artifact is exactly one source frame.
 */
data class Origin(val kind: String, val source: String, val path: String?, val frames: Int, val lastUs: Long, val clips: List<IntRange>,
                  /** When the earliest of [clips] was filmed (µs since 1970 UTC, [Taken.ofFrame]), and each clip's first frame after that. */
                  val takenUs: Long? = null, val clipStartsUs: List<Long> = emptyList(),
                  /** The part of the source's picture it shows; null: all of it. */
                  val crop: Crop? = null) {

    /** Frames the artifact must have for the mapping to hold. */
    val total get() = clips.sumOf { it.last - it.first + 1 }

    /** The source frame shown at artifact frame [j], or null if [j] is outside the artifact. */
    fun sourceFrame(j: Int): Int? {
        if (j < 0) return null
        var left = j
        for (c in clips) {
            val n = c.last - c.first + 1
            if (left < n) return c.first + left
            left -= n
        }
        return null
    }

    /** True if [probe] is the same video this origin names: same frame count, same last frame time. */
    fun matches(probe: Export.Probe) = probe.pts.size == frames && probe.pts.last() == lastUs

    fun encode(): String = JSONObject()
        .put("crops", 1).put("kind", kind).put("source", source).apply { path?.let { put("path", it) } }
        .put("frames", frames).put("lastUs", lastUs)
        .put("clips", JSONArray().apply { clips.forEach { put(JSONArray().put(it.first).put(it.last)) } })
        .apply { takenUs?.let { put("takenUs", it); put("clipStartsUs", JSONArray(clipStartsUs)) }; crop?.let { put("crop", it.json()) } }
        .toString()

    companion object {
        const val EXPORT = "export"
        const val COMPRESS = "compress"
        const val STUDIO = "studio"

        fun of(kind: String, sourceUri: String, path: String?, probe: Export.Probe, clips: List<IntRange>): Origin {
            // Chained artifacts: the first frame's true time already accounts for every step before.
            val starts = clips.map { Taken.ofFrame(probe, it.first) ?: return Origin(kind, sourceUri, path, probe.pts.size, probe.pts.last(), clips, crop = probe.crop) }
            val earliest = starts.minOrNull()
            return Origin(kind, sourceUri, path, probe.pts.size, probe.pts.last(), clips, earliest, starts.map { it - earliest!! }, probe.crop)
        }

        /** The comment tag back into an Origin; null for any other comment (or none). */
        fun decode(comment: String?): Origin? = runCatching {
            val o = JSONObject(comment?.takeIf { it.trimStart().startsWith("{") } ?: return null)
            if (o.optInt("crops") != 1) return null
            val c = o.getJSONArray("clips")
            val clips = (0 until c.length()).map { c.getJSONArray(it).let { r -> r.getInt(0)..r.getInt(1) } }
            if (clips.isEmpty() || clips.any { it.first < 0 || it.last < it.first }) return null
            val starts = o.optJSONArray("clipStartsUs")?.let { a -> (0 until a.length()).map { a.getLong(it) } } ?: emptyList()
            Origin(o.getString("kind"), o.getString("source"), o.optString("path").takeIf { it.isNotEmpty() },
                o.getInt("frames"), o.getLong("lastUs"), clips, if (o.has("takenUs")) o.getLong("takenUs") else null, starts, o.optJSONObject("crop")?.let { Crop.of(it) ?: return null })
        }.getOrNull()
    }
}

/**
 * The best frame for a snapshot: follow artifacts back to their original while every step still checks out
 * (the artifact has exactly the frames its origin lists, and the source is there with the same frame count and
 * last frame time), else stop at the last good one. [crop], what is kept of the picture, is followed too. [probeOf] reads a source (null when it is gone or not readable).
 */
object Snapshot {
    data class Pick<U>(val uri: U, val probe: Export.Probe, val frame: Int, val steps: List<String>, val crop: Crop? = null)

    fun <U> resolve(uri: U, probe: Export.Probe, frame: Int, parse: (String) -> U, probeOf: (U) -> Export.Probe?, maxDepth: Int = 4, crop: Crop? = null): Pick<U> {
        var u = uri; var p = probe; var f = frame; var c = crop
        val steps = mutableListOf<String>()
        repeat(maxDepth) {
            val o = p.origin ?: return Pick(u, p, f, steps + "no origin recorded", c)
            if (o.total != p.pts.size) return Pick(u, p, f, steps + "frame count ${p.pts.size} ≠ ${o.total} recorded", c)
            val sf = o.sourceFrame(f) ?: return Pick(u, p, f, steps + "frame $f outside the recorded clips", c)
            val su = parse(o.source)
            val sp = probeOf(su) ?: return Pick(u, p, f, steps + "source not readable: ${o.path ?: o.source}", c)
            if (!o.matches(sp)) return Pick(u, p, f, steps + "source changed: ${sp.pts.size} frames, recorded ${o.frames}", c)
            steps += "${o.kind} f$f → f$sf of ${o.path ?: o.source}"
            u = su; p = sp; f = sf; c = c?.within(o.crop) ?: o.crop
        }
        return Pick(u, p, f, steps, c)
    }
}
