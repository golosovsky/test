package dev.crops

import android.app.Activity
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.view.OneShotPreDrawListener
import androidx.metrics.performance.FrameData
import androidx.metrics.performance.JankStats
import androidx.metrics.performance.PerformanceMetricsState

/**
 * Responsiveness on the phone, in the log: AndroidX JankStats (Android's FrameMetrics underneath) times
 * every frame and tags it with what was going on (the strip or the result, scrub, wheel, playback, export). [flush] writes
 * one line per activity: frames, janky frames (JankStats' default: over 2x the refresh interval),
 * median, 95th percentile and worst UI-thread frame time. Plus process start to first frame drawn.
 */
class FrameLog(activity: Activity) {
    private val frames = HashMap<String, MutableList<Long>>()
    private val janky = HashMap<String, Int>()
    private val holder = PerformanceMetricsState.getHolderForHierarchy(activity.window.decorView)
    private val jankStats = runCatching { JankStats.createAndTrack(activity.window, ::add) }
        .onFailure { Log.w(TAG, "frames: JankStats unavailable: $it") }.getOrNull()

    init {
        OneShotPreDrawListener.add(activity.window.decorView) {
            Log.i(TAG, "startup: first frame drawn ${SystemClock.uptimeMillis() - Process.getStartUptimeMillis()} ms after process start")
        }
    }

    fun set(key: String, value: String) = holder.state?.putState(key, value)
    fun clear(key: String) = holder.state?.removeState(key)

    private fun add(f: FrameData) = synchronized(this) {
        val k = f.states.filter { it.key != "on" }.joinToString(" + ") { "${it.key}=${it.value}" }
            .ifEmpty { f.states.firstOrNull { it.key == "on" }?.let { "on=${it.value}" } ?: "idle" }
        frames.getOrPut(k) { mutableListOf() } += f.frameDurationUiNanos
        if (f.isJank) janky[k] = (janky[k] ?: 0) + 1
    }

    /** One summary line per activity since the last flush. */
    fun flush() = synchronized(this) {
        for ((k, d) in frames) {
            if (d.isEmpty()) continue
            d.sort()
            fun ms(ns: Long) = "%.1f".format(ns / 1e6)
            val j = janky[k] ?: 0
            Log.i(TAG, "frames: [$k] ${d.size} frames, $j janky (%.1f%%), median ${ms(d[d.size / 2])} ms, p95 ${ms(d[(d.size * 95 / 100).coerceAtMost(d.lastIndex)])} ms, worst ${ms(d.last())} ms"
                .format(j * 100.0 / d.size))
        }
        frames.clear(); janky.clear()
    }

    fun stop() { flush(); jankStats?.isTrackingEnabled = false }
}
