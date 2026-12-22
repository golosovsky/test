package dev.crops

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import android.os.VibrationEffect.Composition
import android.os.VibratorManager
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/** What this phone is and can do, for the log: a shared log is how anyone building Crops gets to know it (devices/). */
object Device {
    fun log(c: Context, engine: Engine) {
        Log.i(TAG, "app: Crops ${c.packageManager.getPackageInfo(c.packageName, 0).versionName} on ${Build.MANUFACTURER} ${Build.MODEL} " +
            "(${Build.DEVICE}, SoC ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}), Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}, ${engine.version()}")
        // The rest asks other processes: not while the first frame is being drawn.
        val app = c.applicationContext; val display = runCatching { c.display }.getOrNull()
        thread(name = "device", priority = Thread.MIN_PRIORITY) {
            say("system") { "${Build.DISPLAY}, One UI ${prop("ro.build.version.oneui")}, patch ${Build.VERSION.SECURITY_PATCH}, media performance class ${if (Build.VERSION.SDK_INT >= 31) Build.VERSION.MEDIA_PERFORMANCE_CLASS else 0}" }
            say("cpu") {
                val lines = File("/proc/cpuinfo").readLines()
                fun all(key: String) = lines.filter { it.startsWith(key) }.map { it.substringAfter(':').trim() }
                val ghz = (0 until Runtime.getRuntime().availableProcessors()).map { i -> runCatching { File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq").readText().trim().toInt() / 1000 }.getOrNull() }
                "parts ${all("CPU part").groupingBy { it }.eachCount()}, MHz $ghz, features ${all("Features").firstOrNull()}"
            }
            say("memory") {
                val m = app.getSystemService(ActivityManager::class.java)
                "${ActivityManager.MemoryInfo().also(m::getMemoryInfo).totalMem shr 20} MB, app heap ${m.memoryClass} MB"
            }
            say("screen") { "${display?.supportedModes?.joinToString { "${it.physicalWidth}x${it.physicalHeight}@${it.refreshRate}" }}, HDR ${display?.isHdr}" }
            if (Build.VERSION.SDK_INT >= 31) say("vibrator") {
                val v = app.getSystemService(VibratorManager::class.java).defaultVibrator
                val names = mapOf(Composition.PRIMITIVE_CLICK to "click", Composition.PRIMITIVE_TICK to "tick", Composition.PRIMITIVE_LOW_TICK to "low tick", Composition.PRIMITIVE_THUD to "thud",
                    Composition.PRIMITIVE_SPIN to "spin", Composition.PRIMITIVE_QUICK_RISE to "quick rise", Composition.PRIMITIVE_SLOW_RISE to "slow rise", Composition.PRIMITIVE_QUICK_FALL to "quick fall")
                val ids = names.keys.toIntArray(); val has = v.arePrimitivesSupported(*ids); val ms = v.getPrimitiveDurations(*ids)
                "amplitude ${v.hasAmplitudeControl()}; " + ids.indices.joinToString { "${names[ids[it]]} ${if (has[it]) "${ms[it]} ms" else "no"}" }
            }
            say("codecs") {
                val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.flatMap { i -> i.supportedTypes.filter { it == "video/avc" || it == "video/hevc" }.map { i to it } }
                all.forEach { (i, type) -> say("codec") { codec(i, type) } }
                "${all.size} for H.264 and HEVC"
            }
        }
    }

    private fun codec(i: MediaCodecInfo, type: String): String {
        val c = i.getCapabilitiesForType(type); val v = c.videoCapabilities
        return "${if (i.isEncoder) "encoder" else "decoder"} ${i.name} $type hw=${i.isHardwareAccelerated}, up to ${c.maxSupportedInstances} at once" +
            ", 1080p up to ${v?.runCatching { getSupportedFrameRatesFor(1920, 1080).upper }?.getOrNull()} fps" +
            ", profiles ${c.profileLevels.map { it.profile }.distinct()}" +
            (c.encoderCapabilities?.let { e ->
                val modes = mapOf("CQ" to MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ, "VBR" to MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR, "CBR" to MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                ", modes ${modes.filterValues(e::isBitrateModeSupported).keys}, quality ${e.qualityRange}, bit rate ${v?.bitrateRange}"
            } ?: "")
    }

    private fun prop(name: String) = Runtime.getRuntime().exec(arrayOf("getprop", name)).inputStream.bufferedReader().readText().trim().ifEmpty { "?" }
    private fun say(what: String, tell: () -> String) { runCatching(tell).onSuccess { Log.i(TAG, "$what: $it") }.onFailure { Log.w(TAG, "$what: $it") } }
}
