package dev.crops

/**
 * The presets Save offers beside the original: re-encodes that shrink a phone video without a visible loss on a
 * phone screen. Android-free, like [Export]: ExportTest runs these exact command lines on real camera clips.
 *
 * Every preset keeps the frames as the camera coded them (-noautorotate, rotation kept as a flag), keeps the
 * phone's own frame timing (-fps_mode passthrough), never upscales and fits 4K down into 1080p, copies an AAC
 * soundtrack untouched (phone audio is AAC: no generation loss, no time), and writes the index first
 * (+faststart) so the file starts playing at once. What each one is good at, and its
 * measured size, speed and SSIM on the three test clips, are in the README.
 */
object Compress {

    class Preset(
        /** Settings and file-name id: short, stable. */
        val id: String,
        val name: String,
        /** What it is good for, in Save's menu. */
        val about: String,
        /** The file's size as a part of the camera's file, and of an export, measured on the test clips. 0: a fixed bit rate. */
        private val share: Float, private val shareOfExport: Float,
        /** True: the phone's MediaCodec encoder (only exists on the phone). */
        val hardwareEncoder: Boolean,
        /** Encoder options for this source. */
        val video: (Export.Probe) -> List<String>,
        /** Null: this preset can take this source; else why not. */
        val unavailable: (Export.Probe) -> String? = { null },
        /** Its settings are the export's own: made from one, it would only cost time and quality, and can come out bigger. */
        private val likeExport: Boolean = false,
    ) {
        /** Why Save can't offer it now, or null. [export]: it would be made from an export. */
        fun refused(p: Export.Probe, export: Boolean) = unavailable(p) ?: if (!likeExport) null else if (export) "Original is YouTube-ready" else if (p.export) "This file is YouTube-ready" else null

        /** Its size as a percentage of the camera's file, for Settings. */
        val percent get() = if (share > 0) Math.round(share * 100) else 50
        /** About how big the file gets, made from a whole video of [bytes], [us] long; or, with [export], from an export of that size. */
        fun size(p: Export.Probe, bytes: Long, us: Long, export: Boolean): Long =
            if (share > 0) (bytes * if (export) shareOfExport else share).toLong() else minOf(bytes, (hardwareRate(p) + 256_000L) / 8 * us / 1_000_000)
    }

    /**
     * x265 is always 10-bit (Main 10): the phone's FFmpegKit build carries a 10-bit-only x265 ("[noasm] 10bit" in
     * its libavcodec), which refuses "-profile:v main" outright. Measured on the three test clips, 10-bit at the
     * same CRF is as small and as sharp as 8-bit (and bands less in skies and shadows). Main 10 plays on every
     * phone that plays HEVC at all. HDR keeps its colour tags: libx265 takes them over from the decoder.
     */
    private fun x265(crf: Int, extra: String = "") = { _: Export.Probe ->
        listOf("-c:v", "libx265", "-preset", "fast", "-crf", "$crf", "-profile:v", "main10",
            "-pix_fmt", "yuv420p10le", "-tag:v", "hvc1", // hvc1: what Apple, Samsung and Google players expect
            "-x265-params", "log-level=warning" + extra)
    }

    /** Constant bit rate, never more than the video has: the phone's encoder has no constant quality that all phones take. */
    private fun hardwareRate(p: Export.Probe) = minOf(if (p.fps > 31) 10_500_000 else 7_000_000, p.bitRate ?: Int.MAX_VALUE)

    private val sdrOnly = { p: Export.Probe -> if (p.hdr) "Not for HDR video" else null }

    /**
     * Ordered by how useful they are day to day. The phone's x265 has no NEON code (how FFmpegKit builds it), so everything with it is
     * well under real time there: 4.4 times slower than with it on the same desktop.
     */
    val PRESETS = listOf(
        // The phone's own chip: many times faster than software, cool, about half the camera's size. 8-bit here, so no HDR.
        Preset("hevchw", "Fast", "The phone’s video chip", 0f, 0f, true, { p ->
            listOf("-c:v", "hevc_mediacodec", "-ndk_codec", "1", "-profile:v", "main", "-bitrate_mode", "vbr",
                "-b:v", "${hardwareRate(p)}", "-g", "${Math.round(p.fps).coerceAtLeast(1)}", "-tag:v", "hvc1")
        }, sdrOnly),
        Preset("hevc", "Small", "Looks the same · slow", 0.20f, 0.33f, false, x265(24)),
        // Small with more bits where it's dark, so night skies and shadows don't block up.
        Preset("dark10", "Night", "Clean shadows · slow", 0.21f, 0.37f, false, x265(24, extra = ":aq-mode=3")),
        Preset("hevc26", "Smallest", "A bit softer · slow", 0.14f, 0.23f, false, x265(26)),
        Preset("h264q", "Plays anywhere", "Even on old PCs", 0.35f, 0.56f, false,
            { listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-profile:v", "high", "-pix_fmt", "yuv420p") }, sdrOnly),
        // YouTube's recommended upload settings: H.264 High, capped, 2 B-frames, closed GOP of half the frame rate.
        Preset("yt1080", "YouTube", "Upload quality", 0.58f, 0.88f, false, { p ->
            val cap = if (p.fps > 31) 12_000_000 else 8_000_000
            listOf("-c:v", "libx264", "-preset", "medium", "-crf", "20", "-profile:v", "high", "-pix_fmt", "yuv420p",
                "-maxrate", "$cap", "-bufsize", "${cap * 2}", "-bf", "2", "-g", "${(Math.round(p.fps).toInt() + 1) / 2}")
        }, sdrOnly, likeExport = true),
    )

    fun preset(id: String) = PRESETS.first { it.id == id }

    /** The presets offered beside the original: at most [MOST], chosen in Settings. */
    const val KEY = "presets"
    const val MOST = 4
    val DEFAULT = setOf("hevchw", "h264q", "hevc", "hevc26")
    fun on(context: android.content.Context) = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getStringSet(KEY, DEFAULT)!!
        .let { ids -> PRESETS.filter { it.id in ids } }

    /**
     * One FFmpeg run: the whole video, re-encoded with [preset], to [out]. [hwDecode]: the phone's MediaCodec
     * decodes (frees the CPU for x265/x264); the app retries without it if the phone refuses.
     */
    fun args(input: String, probe: Export.Probe, preset: Preset, hwDecode: Boolean, out: String, meta: List<String> = emptyList()): List<String> {
        val args = mutableListOf("-y", "-hide_banner", "-benchmark", "-v", "info")
        if (hwDecode) args += probe.decoder
        args += listOf("-noautorotate", "-i", input, "-map", "0:v:0")
        if (probe.hasAudio) args += listOf("-map", "0:a:0")
        args += listOf("-vf", Export.FIT_1080 + if (preset.hardwareEncoder) ",format=nv12" else "", "-fps_mode", "passthrough")
        args += preset.video(probe)
        if (probe.hasAudio) args += if (probe.audioCodec == "aac") listOf("-c:a", "copy") else listOf("-c:a", "aac", "-b:a", "192k", "-ar", "48000")
        args += listOf("-map_metadata", "0") + meta + listOf("-movflags", "+faststart", out)
        return args
    }

    /** Only if the encode lost the rotation flag: put it back with a stream copy (no re-encode). */
    fun fixRotationArgs(encoded: String, rotation: Int, out: String, meta: List<String> = emptyList()) = listOf("-y", "-hide_banner", "-benchmark", "-v", "info",
        "-display_rotation:v:0", "$rotation", "-i", encoded, "-map", "0", "-c", "copy", "-map_metadata", "0") + meta + listOf("-movflags", "+faststart", out)

    /** The rotation flag of a file, from ffprobe's JSON for [Export.probeStreamsArgs]. */
    fun rotationOf(streamsJson: String): Int =
        org.json.JSONObject(streamsJson).getJSONArray("streams").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .firstOrNull { it.optString("codec_type") == "video" }?.optJSONArray("side_data_list")?.optJSONObject(0)
            ?.optDouble("rotation", 0.0)?.let { Math.round(it).toInt() } ?: 0

    /** "<original>_compressed_<yyyyMMdd-HHmmss>_<preset>.mp4", saved in Download/crops/compressed. */
    fun fileName(baseName: String, stamp: String, preset: Preset) = "${baseName}_compressed_${stamp}_${preset.id}.mp4"

    const val FOLDER = "crops/compressed"
}
