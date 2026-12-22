package dev.crops

/**
 * The Compress tab's presets: whole-video re-encodes that shrink a phone video without a visible loss on a
 * phone screen. Android-free, like [Export]: ExportTest runs these exact command lines on real camera clips.
 *
 * Every preset keeps the frames as the camera coded them (-noautorotate, rotation kept as a flag), keeps the
 * phone's own frame timing (-fps_mode passthrough), never upscales and fits 4K down into 1080p, copies an AAC
 * soundtrack untouched (phone audio is AAC: no generation loss, no time), and writes the index first
 * (+faststart) so the file starts playing at once. The sizes, speeds and SSIM in [Preset.measured] come
 * from the three test clips (Galaxy S25 FE, 1080p HEVC ~14 Mbit/s) with desktop FFmpeg; see the README.
 */
object Compress {

    class Preset(
        /** Settings and file-name id: short, stable. */
        val id: String,
        val name: String,
        /** One line: what it does. */
        val summary: String,
        val pros: List<String>,
        val cons: List<String>,
        /** Measured on the test clips (size of the original, speed, quality). */
        val measured: String,
        /** True: the phone's MediaCodec encoder (only exists on the phone). */
        val hardwareEncoder: Boolean,
        /** Encoder options for this source. */
        val video: (Export.Probe) -> List<String>,
        /** Null: this preset can't take this source (the reason is in [unavailable]). */
        val unavailable: (Export.Probe) -> String? = { null },
    )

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

    /** The phone's x265 has no NEON code: 4.4× slower than with it (13.1 → 3.0 fps on the same desktop core count). */
    private const val NOASM = "On this phone x265 runs without its NEON code (how FFmpegKit builds it): expect well under real time; long videos take many minutes"

    private val sdrOnly = { p: Export.Probe -> if (p.hdr) "HDR video: H.264 here is 8-bit SDR and would wash it out. Use an HEVC preset." else null }

    /** Ordered by how useful they are day to day: the first is the recommendation. */
    val PRESETS = listOf(
        Preset("hevchw", "HEVC hardware",
            "The phone's own HEVC encoder chip at 7 Mbit/s (10.5 above 30 fps): the fast one, and cool. Works on this phone.",
            listOf("Many times faster than software, barely uses the battery", "Half the size of the camera's file"),
            listOf("Bigger than HEVC balanced: hardware encoders need more bits for the same look", "Quality depends on the phone's chip; check a result zoomed in"),
            "~50% (fixed bit rate) · measured on the phone only",
            true, { p ->
                listOf("-c:v", "hevc_mediacodec", "-ndk_codec", "1", "-profile:v", "main", "-bitrate_mode", "vbr",
                    "-b:v", if (p.fps > 31) "10500000" else "7000000", "-g", "${Math.round(p.fps).coerceAtLeast(1)}", "-tag:v", "hvc1")
            }, { p -> if (p.hdr) "HDR video: the hardware path here is 8-bit. Use HEVC balanced (10-bit for HDR)." else null }),
        Preset("hevc", "HEVC balanced",
            "x265 at constant quality 24: the smallest file that still looks like the original on a phone.",
            listOf("4–6× smaller (16–24% of the original)", "Looks identical at phone size; zoomed 2×, only the finest twigs soften a hair", "Plays on every phone since ~2016, Samsung Gallery, YouTube, WhatsApp"),
            listOf(NOASM, "Old Windows PCs need the free HEVC extension"),
            "15–24% · SSIM 0.979–0.982 · 10-bit · 10–13 fps desktop, ~3 without NEON",
            false, x265(24)),
        Preset("dark10", "Low light (HEVC)",
            "HEVC balanced plus x265's dark-scene AQ (aq-mode 3): more bits where it's dark, so night skies and shadows don't block up.",
            listOf("The dark-scene bias keeps gradients and shadows clean in night video", "About as small as HEVC balanced (18–25%)"),
            listOf("Slower than HEVC balanced", NOASM),
            "18–25% · SSIM 0.980–0.982 · 13–16 fps desktop",
            false, x265(24, extra = ":aq-mode=3")),
        Preset("hevc26", "HEVC smaller",
            "x265 at quality 26: a third smaller again than balanced, for long videos you keep but rarely watch.",
            listOf("6–9× smaller (11–17%)", "A little faster than HEVC balanced"),
            listOf("Zoomed in 2×, foliage and fine texture are a little softer; at phone size it still looks the same", NOASM),
            "11–17% · SSIM 0.975–0.979 · 10-bit · 12–15 fps desktop",
            false, x265(26)),
        Preset("h264q", "H.264 quick",
            "x264 veryfast at quality 21: three times smaller in a few seconds, and it plays absolutely everywhere.",
            listOf("The fastest software preset: ~2× real time on a desktop CPU", "H.264 plays on anything, including old PCs, TVs and browsers"),
            listOf("Bigger than any HEVC preset (33–36%)"),
            "33–36% · SSIM 0.979–0.983 · 50–60 fps desktop",
            false, { listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "21", "-profile:v", "high", "-pix_fmt", "yuv420p") }, sdrOnly),
        Preset("yt1080", "YouTube 1080p (H.264)",
            "YouTube's recommended upload settings: H.264 High, 8 Mbit/s cap (12 above 30 fps), 2 B-frames, closed GOP of half the frame rate.",
            listOf("Best quality of all presets (SSIM 0.980–0.984)", "Uploads to YouTube without a second generation of loss in their pipeline's input"),
            listOf("Saves the least: 50–66% of the original", "x264 medium: slower than H.264 quick"),
            "50–66% · SSIM 0.980–0.984 · 21–26 fps desktop",
            false, { p ->
                val cap = if (p.fps > 31) 12_000_000 else 8_000_000
                listOf("-c:v", "libx264", "-preset", "medium", "-crf", "20", "-profile:v", "high", "-pix_fmt", "yuv420p",
                    "-maxrate", "$cap", "-bufsize", "${cap * 2}", "-bf", "2", "-g", "${(Math.round(p.fps).toInt() + 1) / 2}")
            }, sdrOnly),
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
        if (hwDecode) args += listOf("-c:v", probe.hwDecoder, "-ndk_codec", "1")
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

    /** The options a preset passes to FFmpeg, as one readable line for its card. */
    fun flags(preset: Preset, probe: Export.Probe?) =
        (listOf("-noautorotate", "-vf", "<fit 1080p>") + preset.video(probe ?: Export.Probe(LongArray(0), 1080, "hevc_mediacodec", true, audioCodec = "aac")) +
            listOf("-c:a", "copy", "-fps_mode", "passthrough", "-movflags", "+faststart")).joinToString(" ")
}
