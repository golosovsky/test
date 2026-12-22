package dev.crops

import org.json.JSONObject
import java.util.Locale

/**
 * Android-free core: frame timing and the FFmpeg 9.1 command lines. ExportTest runs this
 * against a real camera file with a desktop FFmpeg 9.1, so the app and the test share one source.
 *
 * Time model: [pts] holds every video frame's presentation time in µs, sorted (from ffprobe packets).
 * Clips are inclusive frame ranges a..b. The player position is snapped to floor(pts / 1000) ms of the
 * frame on screen, so "the frame you see" is always the frame you mark.
 */
object Export {

    /** What the app needs to know about a video, from two quick ffprobe runs (container index only). */
    class Probe(val pts: LongArray, val shortSide: Long, val hwDecoder: String, val hasAudio: Boolean, val rotation: Int = 0,
                val audioCodec: String = "", val hdr: Boolean = false,
                /** When filming started (µs since 1970 UTC, from the container's creation_time), and the camera's UTC offset. */
                val creationUs: Long? = null, val utcOffsetMinutes: Int? = null,
                /** More than 8 bits per colour (10-bit HEVC): snapshots keep 16 bits. */
                val deep: Boolean = false,
                /** Set when this video is one of Crops' own artifacts: what it was made from. */
                val origin: Origin? = null,
                /** Written by Android's MP4 writer (tag com.android.version): creation_time is when recording stopped. */
                val androidRecorder: Boolean = false,
                /** The picture's size as stored (before the rotation flag), and its colour tags as setparams options. */
                val width: Int = 1920, val height: Int = 1080, val color: String = "") {
        /** Measured from the real frame times, so variable-frame-rate phone video gets the true rate. */
        val fps = if (pts.size > 1) (pts.size - 1) * 1_000_000.0 / (pts.last() - pts.first()) else 30.0
    }

    fun probeStreamsArgs(url: String) =
        listOf("-v", "error", "-show_entries", "stream=codec_type,codec_name,width,height,color_range,color_space,color_primaries,color_transfer,pix_fmt:stream_side_data=rotation:format_tags", "-of", "json", url)

    /**
     * [streams]: ffprobe's JSON, read with Android's built-in org.json. The hardware decoder is simply
     * FFmpeg's "<codec>_mediacodec"; if FFmpeg has none for this codec, the hardware export attempt
     * fails and the software one runs.
     */
    fun parseProbe(streams: String, packets: String): Probe? {
        val root = JSONObject(streams)
        val list = root.getJSONArray("streams").let { a -> List(a.length()) { a.getJSONObject(it) } }
        val video = list.firstOrNull { it.optString("codec_type") == "video" } ?: return null
        val pts = parseFrames(packets).takeIf { it.isNotEmpty() } ?: return null
        val rotation = video.optJSONArray("side_data_list")?.optJSONObject(0)?.optDouble("rotation", 0.0) ?: 0.0
        val audio = list.firstOrNull { it.optString("codec_type") == "audio" }
        // HDR10/HDR10+ (PQ) and HLG: 10-bit wide-gamut video that an 8-bit SDR encode would wash out.
        val hdr = video.optString("color_transfer") in setOf("smpte2084", "arib-std-b67")
        val tags = root.optJSONObject("format")?.optJSONObject("tags")
        val pixFmt = video.optString("pix_fmt")
        return Probe(pts, minOf(video.optLong("width", 1080), video.optLong("height", 1080)), video.getString("codec_name") + "_mediacodec",
            audio != null, Math.round(rotation).toInt(), audio?.optString("codec_name").orEmpty(), hdr,
            Taken.parse(tags?.optString("creation_time")), Taken.utcOffsetMinutes(tags?.optString("com.samsung.android.utc_offset")),
            Regex("p1[0-6]|p010|p016").containsMatchIn(pixFmt), Origin.decode(tags?.optString("comment")),
            tags?.has("com.android.version") == true, video.optInt("width", 1920), video.optInt("height", 1080),
            listOf("range" to "color_range", "colorspace" to "color_space", "color_primaries" to "color_primaries", "color_trc" to "color_transfer")
                .mapNotNull { (option, key) -> video.optString(key).takeIf { it.isNotEmpty() && it != "unknown" }?.let { "$option=$it" } }.joinToString(":"))
    }

    /**
     * Metadata for an artifact: its creation time ([Taken]) and where it came from ([Origin], in the comment tag).
     * Set explicitly: FFmpeg's automatic metadata copy leaves creation_time out.
     */
    fun metadataArgs(creationUs: Long?, origin: Origin?): List<String> =
        (creationUs?.let { listOf("-metadata", "creation_time=${Taken.iso(it)}") } ?: emptyList()) +
            (origin?.let { listOf("-metadata", "comment=${it.encode()}") } ?: emptyList())

    /**
     * One frame, full size and upright, as a lossless PNG: 8-bit RGB, or 16-bit RGB for 10-bit video. Same frame-exact
     * window as an export; swscale's accurate rounding and full chroma interpolation for the YUV to RGB step (the only
     * change to the pixels).
     */
    fun snapshotArgs(input: String, probe: Probe, frame: Int, out: String): List<String> {
        val (start, duration) = window(probe.pts, frame, frame)
        return listOf("-y", "-hide_banner", "-benchmark", "-v", "info", "-ss", sec(start), "-t", sec(duration), "-i", input,
            "-an", "-sn", "-dn", "-frames:v", "1",
            "-vf", "scale=flags=accurate_rnd+full_chroma_int+full_chroma_inp,format=${if (probe.deep) "rgb48be" else "rgb24"}",
            "-c:v", "png", "-compression_level", "3", "-update", "1", out) // zlib level 3: half the encode time of the default, 4% bigger, still lossless
    }

    /** Read what the app needs to know about a video; [input] gives a fresh URL for each ffprobe run (see Engine.input). */
    fun probe(input: () -> String): Probe? = parseProbe(Engine.instance.ffprobe(probeStreamsArgs(input())), Engine.instance.ffprobe(probeFramesArgs(input())))

    /** ffprobe arguments that list every video packet's pts. Reads the index only, no decoding. */
    fun probeFramesArgs(url: String) =
        listOf("-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time", "-of", "csv=p=0", url)

    fun parseFrames(ffprobeCsv: String): LongArray = ffprobeCsv.lineSequence()
        .mapNotNull { it.trim().trimEnd(',').toDoubleOrNull() }
        .map { Math.round(it * 1_000_000) }
        .sorted().distinct().toList().toLongArray()

    fun ms(pts: LongArray, i: Int) = pts[i] / 1000

    /** Frame shown when the player sits at [posMs]: the last frame whose floor(ms) <= posMs. */
    fun frameAt(pts: LongArray, posMs: Long) = (countBelow(pts, (posMs + 1) * 1000) - 1).coerceAtLeast(0)

    /** First frame at or after [timeMs]: where a timeline tile starting at that time lands. */
    fun firstFrameFrom(pts: LongArray, timeMs: Long) = countBelow(pts, timeMs * 1000).coerceAtMost(pts.size - 1)

    /** How many frames are before [us] (pts is sorted and distinct). */
    internal fun countBelow(pts: LongArray, us: Long) = pts.binarySearch(us).let { if (it >= 0) it else -it - 1 }

    fun frameUs(pts: LongArray) = if (pts.size > 1) (pts.last() - pts.first()) / (pts.size - 1) else 33_333L

    /**
     * Input -ss / -t (µs) that keep exactly frames a..b. Start is 0.1 ms before frame a: early enough
     * to survive µs rounding, close enough that the clip's first frame lands at t=0 together with the
     * audio (starting halfway between frames would leave a ~17 ms video gap). FFmpeg measures input -t
     * from the first frame it keeps (frame a), so the end is set halfway between frames b and b+1,
     * measured from frame a: half a frame of margin, immune to timestamp jitter.
     */
    fun window(pts: LongArray, a: Int, b: Int): Pair<Long, Long> {
        val start = if (a == 0) 0L else maxOf(pts[a] - 100, (pts[a - 1] + pts[a]) / 2)
        val endExclusive = if (b + 1 < pts.size) (pts[b] + pts[b + 1]) / 2 else pts[b] + frameUs(pts) / 2
        return start to (endExclusive - pts[a])
    }

    /**
     * One FFmpeg run for any number of clips: each clip is its own trimmed input of the same file, the
     * concat filter joins them in pick order, and a single encoder writes the result. A/V sync is exact
     * at every join (no intermediate parts).
     *
     * YouTube recommended upload settings (SDR 1080p): H.264 High, AAC-LC 48 kHz stereo 384 kbps,
     * moov atom first, 8 Mbps up to 30 fps / 12 Mbps above, never upscaled.
     * hardware = MediaCodec decode + encode; otherwise software decode + libx264 (fallback).
     */
    /** FFmpeg runs, in order, and the finished file they leave in the scratch folder. */
    class Job(val commands: List<List<String>>, val result: String,
              /** Progress already made (ms of finished video) when each command starts. */
              val startsMs: List<Long> = commands.map { 0L },
              /** Small text files the commands read, by path. */
              val texts: Map<String, String> = emptyMap())

    /**
     * The export as FFmpeg runs. Every output is inside [scratchDir] (the app's private cache): FFmpeg
     * never writes to shared storage. The finished file is then copied out by [Publish] as a new file.
     * Camera files carry a rotation flag (portrait = -90°) that the concat filter drops, so a rotated
     * source is encoded and then stream-copied (no re-encode) with the flag restored by -display_rotation.
     * [input] gives a fresh read-only URL of the source for each FFmpeg input (see Engine.input).
     */
    fun exportJob(input: () -> String, probe: Probe, clips: List<IntRange>, hardware: Boolean, scratchDir: String, meta: List<String> = emptyList()): Job {
        val encoded = "$scratchDir/encoded.mp4"
        if (probe.rotation == 0) return Job(listOf(encodeArgs(input, probe, clips, hardware, encoded, meta = meta)), encoded)
        val final = "$scratchDir/final.mp4"
        return Job(listOf(
            encodeArgs(input, probe, clips, hardware, encoded, faststart = false, meta = meta),
            listOf("-y", "-hide_banner", "-benchmark", "-v", "info", "-display_rotation:v:0", "${probe.rotation}", "-i", encoded,
                "-map", "0", "-c", "copy") + meta + listOf("-movflags", "+faststart", final),
        ), final)
    }

    /** Fit inside 1920x1080 (or 1080x1920 as coded), never upscale, even sizes: YouTube's 1080p frame. */
    const val FIT_1080 = "scale=w='if(gte(iw,ih),min(iw,1920),min(iw,1080))':h='if(gte(iw,ih),min(ih,1080),min(ih,1920))'" +
        ":force_original_aspect_ratio=decrease:force_divisible_by=2"

    fun encodeArgs(input: () -> String, probe: Probe, clips: List<IntRange>, hardware: Boolean, out: String, faststart: Boolean = true,
                   meta: List<String> = emptyList()): List<String> {
        val pts = probe.pts; val hwDecoder = probe.hwDecoder; val hasAudio = probe.hasAudio
        val args = mutableListOf("-y", "-hide_banner", "-benchmark", "-v", "info") // -benchmark: FFmpeg reports its CPU/real time and peak memory
        for (c in clips) {
            val (start, duration) = window(pts, c.first, c.last)
            if (hardware) args += listOf("-c:v", hwDecoder, "-ndk_codec", "1")
            // Camera files are landscape-coded with a rotation flag. Don't rotate pixels: no per-frame
            // transpose, and for 1080p sources the scale is a no-op, so MediaCodec decode feeds MediaCodec
            // encode directly. The flag is put back on the output (see exportCommands).
            args += listOf("-noautorotate", "-ss", sec(start), "-t", sec(duration), "-i", input())
        }
        val a = if (hasAudio) 1 else 0
        val graph = clips.indices.joinToString("") { i -> "[$i:v:0]" + if (hasAudio) "[$i:a:0]" else "" } +
            "concat=n=${clips.size}:v=1:a=$a[cv]" + (if (hasAudio) "[ca]" else "") + ";" +
            "[cv]$FIT_1080," +
            (if (hardware) "format=nv12" else "format=yuv420p") + "[v]"
        args += listOf("-filter_complex", graph, "-map", "[v]")
        if (hasAudio) args += listOf("-map", "[ca]")
        args += listOf("-fps_mode", "passthrough")
        args += videoEncoder(probe, hardware)
        if (hasAudio) args += AUDIO_ENCODER
        args += meta
        if (faststart) args += listOf("-movflags", "+faststart")
        args += out
        return args
    }

    /** YouTube's recommended bitrates, on the phone's encoder or libx264. [bFrames]: only libx264 makes them. */
    fun videoEncoder(probe: Probe, hardware: Boolean, bFrames: Int = 2): List<String> {
        val fps = probe.fps; val high = fps > 31; val shortSide = minOf(probe.shortSide, 1080L)
        val bitrate = when {
            shortSide >= 1080 -> if (high) 12_000_000 else 8_000_000
            shortSide >= 720 -> if (high) 7_500_000 else 5_000_000
            else -> if (high) 4_000_000 else 2_500_000
        }
        val gop = Math.round(fps).toInt().coerceAtLeast(1)
        return if (hardware) listOf(
            "-c:v", "h264_mediacodec", "-ndk_codec", "1", "-profile:v", "high",
            "-bitrate_mode", "vbr", "-b:v", "$bitrate", "-g", "$gop",
        ) else listOf(
            "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "high", "-crf", "20",
            "-maxrate", "$bitrate", "-bufsize", "${bitrate * 2}", "-g", "${(gop + 1) / 2}", "-bf", "$bFrames",
        )
    }

    /**
     * AAC as YouTube recommends it. abr, not FFmpeg 9.1's default cbr: at 384 kbps that one lets some frames grow past what
     * AAC allows and then re-encodes them forever (29 of 75 random mixes hung; abr none of 150, at about 360 kbps).
     * The older twoloop coder is safe too, but stops at about 255 kbps on quiet sound.
     */
    val AUDIO_ENCODER = listOf("-c:a", "aac", "-b:a", "384k", "-ar", "48000", "-ac", "2", "-aac_rc", "abr")

    /** Output placeholder for [thumbArgs]: the engine points it at an in-memory pipe. */
    const val PIPE = "pipe:1"

    /**
     * Frames a..b as raw RGB565 pictures of [w]x[h], one after another, to [PIPE]. Same frame-exact window
     * as an export. The full-size frame is only scaled down (fast bilinear, filling the tile); turning it
     * upright for the camera's rotation flag and cropping happen on the tiny picture. The software decoder
     * skips its deblocking filter: ~9% faster, invisible once shrunk (MediaCodec ignores the flag).
     */
    fun thumbArgs(input: String, probe: Probe, a: Int, b: Int, w: Int, h: Int, hardware: Boolean): List<String> {
        val (start, duration) = window(probe.pts, a, b)
        val turn = when (probe.rotation) { -90, 270 -> "transpose=clock,"; 90, -270 -> "transpose=cclock,"; 180, -180 -> "hflip,vflip,"; else -> "" }
        val (sw, sh) = if (turn.startsWith("transpose")) h to w else w to h
        return listOf("-hide_banner", "-benchmark", "-v", "info") +
            (if (hardware) listOf("-c:v", probe.hwDecoder, "-ndk_codec", "1") else emptyList()) +
            listOf("-skip_loop_filter", "all", "-noautorotate", "-ss", sec(start), "-t", sec(duration), "-i", input, "-an",
                "-vf", "scale=$sw:$sh:force_original_aspect_ratio=increase:flags=fast_bilinear,${turn}crop=$w:$h",
                "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", "rgb565le", PIPE)
    }

    /**
     * The audio track as an envelope for the strip: FFmpeg decodes it to 8 kHz mono 16-bit PCM into
     * [PIPE] (in memory). `first_pts=0` pads any gap before the first audio sample, so sample time 0
     * is video time 0 (phone audio often starts a few ms after the video).
     */
    fun waveArgs(input: String) = listOf("-hide_banner", "-benchmark", "-v", "info", "-i", input,
        "-map", "0:a:0", "-af", "aresample=8000:async=1:first_pts=0", "-ac", "1", "-f", "s16le", PIPE)

    const val WAVE_RATE = 8000

    /** [PIPE] written inside a filter option, escaped for both the filtergraph and the option parser. */
    const val PIPE_IN_FILTER = "pipe\\\\:1"

    /**
     * Loudness for the "area" lane: FFmpeg's EBU R128 meter (ebur128), momentary loudness (LUFS over the
     * last 400 ms) every 100 ms, printed as text into [PIPE]. Same alignment as [waveArgs].
     */
    fun loudnessArgs(input: String) = listOf("-hide_banner", "-benchmark", "-v", "info", "-i", input, "-map", "0:a:0",
        "-af", "aresample=48000:async=1:first_pts=0,ebur128=metadata=1,ametadata=mode=print:key=lavfi.r128.M:file=$PIPE_IN_FILTER",
        "-f", "null", "-")

    /** Everything ffprobe knows about a file, for the (i) sheet. */
    fun infoArgs(url: String) = listOf("-v", "error", "-show_format", "-show_streams", "-of", "json", url)

    /** ffprobe's JSON as readable rows: container, duration, size, bitrate, each stream, every tag. */
    fun info(json: String): List<Pair<String, String>> {
        val root = JSONObject(json)
        val f = root.optJSONObject("format") ?: JSONObject()
        val rows = mutableListOf<Pair<String, String>>()
        fun rate(bps: String?) = bps?.toDoubleOrNull()?.let { if (it >= 1e6) "%.1f Mbit/s".format(Locale.US, it / 1e6) else "%.0f kbit/s".format(Locale.US, it / 1e3) }
        f.optString("format_long_name").takeIf { it.isNotEmpty() }?.let { rows += "Container" to it }
        f.optString("duration").toDoubleOrNull()?.let { rows += "Duration" to "%d:%06.3f".format(Locale.US, (it / 60).toInt(), it % 60) }
        rate(f.optString("bit_rate"))?.let { rows += "Bitrate" to it }
        val streams = root.optJSONArray("streams")
        for (i in 0 until (streams?.length() ?: 0)) {
            val s = streams!!.getJSONObject(i)
            val codec = s.optString("codec_name") + s.optString("profile").takeIf { it.isNotEmpty() }?.let { " ($it)" }.orEmpty()
            val parts = mutableListOf(codec)
            when (s.optString("codec_type")) {
                "video" -> {
                    parts += "${s.optInt("width")}×${s.optInt("height")}"
                    s.optString("pix_fmt").takeIf { it.isNotEmpty() }?.let { parts += it }
                    listOf("color_transfer", "color_primaries").mapNotNull { k -> s.optString(k).takeIf { it.isNotEmpty() && it != "unknown" } }.distinct().joinToString("/").takeIf { it.isNotEmpty() }?.let { parts += it }
                    s.optString("avg_frame_rate").split('/').mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 && it[1] > 0 }?.let { parts += "%.2f fps".format(Locale.US, it[0] / it[1]) }
                    s.optJSONArray("side_data_list")?.let { l -> (0 until l.length()).map { l.getJSONObject(it) }.firstOrNull { it.has("rotation") } }?.let { parts += "rotation ${it.optInt("rotation")}°" }
                }
                "audio" -> {
                    s.optString("sample_rate").takeIf { it.isNotEmpty() }?.let { parts += "$it Hz" }
                    s.optString("channel_layout").takeIf { it.isNotEmpty() }?.let { parts += it }
                }
            }
            rate(s.optString("bit_rate"))?.let { parts += it }
            rows += "Stream $i: ${s.optString("codec_type")}" to parts.joinToString(", ")
        }
        f.optJSONObject("tags")?.let { t -> t.keys().forEach { k -> rows += k to t.optString(k) } }
        return rows
    }

    /** Output name: original name + export timestamp + clip ids in pick order. */
    fun fileName(baseName: String, stamp: String, clipIds: List<Int>) =
        "${baseName}_${stamp}_${clipIds.joinToString("-") { "c$it" }}.mp4"

    /** The same for a Studio video. */
    fun studioName(baseName: String, stamp: String) = "${baseName}_studio_$stamp.mp4"

    internal fun sec(us: Long) = String.format(Locale.US, "%.6f", us / 1_000_000.0)
}
