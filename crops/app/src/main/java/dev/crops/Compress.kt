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
        /** The picture's bits per second at 1080p30, measured on the test clips. */
        private val bits: Int,
        /** True: the phone's MediaCodec encoder (only exists on the phone). */
        val hardwareEncoder: Boolean,
        /** Encoder options for this source. */
        val video: (Export.Probe) -> List<String>,
        /** Null: this preset can take this source; else why not. */
        val unavailable: (Export.Probe) -> String? = { null },
        /** 10 bits per colour. */
        val deep: Boolean = false,
    ) {
        val hevc get() = deep || hardwareEncoder

        /** What its picture takes of [p]: fewer pixels need fewer bits, and a video never needs more than it has. */
        private fun bits(p: Export.Probe): Long {
            val part = (p.shortSide / 1080.0).coerceAtMost(1.0)
            return minOf((bits * part * part * p.kept * if (p.fps > 31) 1.5 else 1.0).toLong(), p.bitRate?.toLong() ?: Long.MAX_VALUE)
        }

        /** Why Save can't offer it now, or null. A [whole] video that is as small already would only lose quality. */
        fun refused(p: Export.Probe, whole: Boolean) = unavailable(p) ?: if (whole && p.bitRate != null && bits(p) > p.bitRate * 0.9) "Already this small" else null

        /** Its size as a percentage of the camera's file (14 Mbit/s and its sound), for Settings. */
        val percent get() = Math.round((bits + SOUND) * 100f / (14_000_000 + SOUND))
        /** About how big [us] of [p] get. */
        fun size(p: Export.Probe, us: Long): Long = (bits(p) + if (p.hasAudio) SOUND else 0) / 8 * us / 1_000_000
    }

    private const val SOUND = 256_000

    /** Never more bits than the video came with: a second encode of an already small file must not make it bigger. */
    private fun capped(p: Export.Probe) = p.bitRate?.let { listOf("-maxrate", "$it", "-bufsize", "${it.toLong().times(2).coerceAtMost(Int.MAX_VALUE.toLong())}") } ?: emptyList()

    /** x264 veryfast: a second of the slower presets' time buys no visible quality and no smaller file (README). */
    private fun x264(crf: Int) = { p: Export.Probe -> listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "$crf", "-profile:v", "high", "-pix_fmt", "yuv420p") + capped(p) }

    /**
     * x265 is always 10-bit (Main 10): the phone's FFmpegKit build carries a 10-bit-only x265 ("[noasm] 10bit" in
     * its libavcodec), which refuses "-profile:v main" outright. Measured on the three test clips, 10-bit at the
     * same CRF is as small and as sharp as 8-bit (and bands less in skies and shadows). Main 10 plays on every
     * phone that plays HEVC at all. HDR keeps its colour tags: libx265 takes them over from the decoder.
     */
    private fun x265(crf: Int) = { p: Export.Probe ->
        listOf("-c:v", "libx265", "-preset", "fast", "-crf", "$crf", "-profile:v", "main10",
            "-pix_fmt", "yuv420p10le", "-tag:v", "hvc1", // hvc1: what Apple, Samsung and Google players expect
            "-x265-params", "log-level=warning") + capped(p)
    }

    /** Constant bit rate, never more than the video has: the phone's encoder has no constant quality that all phones take. */
    private fun hardwareRate(p: Export.Probe) = minOf(((if (p.fps > 31) 10_500_000 else 7_000_000) * p.kept).toInt().coerceAtLeast(1_000_000), p.bitRate ?: Int.MAX_VALUE)

    private val sdrOnly = { p: Export.Probe -> if (p.hdr) "Not for HDR video" else null }

    /**
     * Each one is there for another reason; how they were chosen is in the README. The phone's x265 has no NEON code (how FFmpegKit
     * builds it), so Archive is well under real time there: 4.4 times slower than with it on the same desktop.
     */
    val PRESETS = listOf(
        Preset("h264q", "Everyday", "Looks the same", 4_700_000, false, x264(21), sdrOnly),
        Preset("h264s", "Light", "Softer only up close", 3_000_000, false, x264(23), sdrOnly),
        Preset("hevc26", "Archive", "Smallest, very slow", 1_800_000, false, x265(26), deep = true),
        // The phone's own chip: cool and easy on the battery, but bigger, and its quality can't be measured off the phone. 8-bit here, so no HDR.
        Preset("hevchw", "Cool", "The phone’s video chip", 7_000_000, true, { p ->
            listOf("-c:v", "hevc_mediacodec", "-ndk_codec", "1", "-profile:v", "main", "-bitrate_mode", "vbr",
                "-b:v", "${hardwareRate(p)}", "-g", "${Math.round(p.fps).coerceAtLeast(1)}", "-tag:v", "hvc1")
        }, sdrOnly),
    )

    /** Projects remember what they were saved with, also presets that are gone: each has a successor. */
    private val SUCCESSOR = mapOf("hevc" to "hevc26", "dark10" to "hevc26", "yt1080" to "h264q")
    fun preset(id: String) = PRESETS.first { it.id == (SUCCESSOR[id] ?: id) }

    /** The presets offered beside the original: chosen in Settings. A new key: the choice made among the old ones says nothing here. */
    const val KEY = "presets2"
    val DEFAULT = setOf("h264q", "h264s", "hevc26")
    fun on(context: android.content.Context) = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getStringSet(KEY, DEFAULT)!!
        .let { ids -> PRESETS.filter { it.id in ids } }

    /** How long [preset] took here the last time, per second of video; null before the first. */
    fun pace(context: android.content.Context, preset: Preset): Float? = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getFloat("pace/${preset.id}", 0f).takeIf { it > 0 }
    fun learn(context: android.content.Context, preset: Preset, tookMs: Long, lengthMs: Long) {
        if (lengthMs >= 1000) androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).edit().putFloat("pace/${preset.id}", tookMs.toFloat() / lengthMs).apply()
    }

    /**
     * One FFmpeg run: the whole video, re-encoded with [preset], to [out]. [hwDecode]: the phone's MediaCodec
     * decodes (frees the CPU for x265/x264); the app retries without it if the phone refuses.
     */
    fun args(input: String, probe: Export.Probe, preset: Preset, hwDecode: Boolean, out: String, meta: List<String> = emptyList()): List<String> {
        val args = mutableListOf("-y", "-hide_banner", "-benchmark", "-v", "info")
        if (hwDecode) args += probe.decoder
        args += listOf("-noautorotate", "-i", input, "-map", "0:v:0")
        if (probe.hasAudio) args += listOf("-map", "0:a:0")
        args += listOf("-vf", probe.frame + if (preset.hardwareEncoder) ",format=nv12" else "", "-fps_mode", "passthrough")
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
