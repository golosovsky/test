package dev.crops

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.exoplayer.util.EventLogger
import java.io.File

/**
 * Plays a [Studio] timeline: an ExoPlayer playlist with one item per run. Each item is the run's sound (its own WAV
 * from FFmpeg's mix, or silence until that is ready) merged with the source video clipped to the run; black runs have
 * sound only, and PlayerView closes its shutter. The sound comes first in the merge, so it sets each item's length.
 */
class StudioPlayer(context: Context, private val onPlaying: (Boolean) -> Unit) {
    /**
     * Cuts rarely fall on a keyframe, so the decoder must first catch up from the one before. A second decoder
     * (ExoPlayer's pre-warming) does that ahead of the cut; with one, the picture froze for up to 1.3 s on the phone.
     */
    @androidx.annotation.OptIn(ExperimentalApi::class)
    val exo = ExoPlayer.Builder(context, DefaultRenderersFactory(context).experimentalSetEnableMediaCodecVideoRendererPrewarming(true)).build()
    private val sources = ProgressiveMediaSource.Factory(DefaultDataSource.Factory(context))
    private var studio: Studio? = null
    private val pace = Pace()

    init {
        exo.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) pace.start() else studio?.let(pace::report)
                onPlaying(isPlaying)
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) pace.cut(exo.currentMediaItemIndex)
            }
            override fun onPlayerError(error: PlaybackException) { Log.e(TAG, "studio player: ${error.errorCodeName}", error) }
        })
        exo.addAnalyticsListener(EventLogger("StudioEvents")) // decoders, seeks, dropped frames, sound under-runs
        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoEnabled(t: AnalyticsListener.EventTime, c: DecoderCounters) = pace.decoder()
            override fun onDroppedVideoFrames(t: AnalyticsListener.EventTime, count: Int, elapsedMs: Long) = pace.dropped(count)
        })
        exo.setVideoFrameMetadataListener { _, releaseNs, _, _ -> pace.frame(releaseNs) }
    }

    /** Load [s] at timeline time [at]; [sound] is one WAV per run, or null while FFmpeg still mixes. */
    fun load(video: Uri, s: Studio, sound: List<File>?, at: Long) {
        studio = s
        val item = MediaItem.fromUri(video)
        val list = s.runs().mapIndexed { i, r ->
            val audio: MediaSource = sound?.let { sources.createMediaSource(MediaItem.fromUri(Uri.fromFile(it[i]))) } ?: SilenceMediaSource(r.to - r.from)
            val b = r.block ?: return@mapIndexed audio
            MergingMediaSource(true, audio, ClippingMediaSource.Builder(sources.createMediaSource(item))
                .setStartPositionUs(r.from - b.offset).setEndPositionUs(r.to - b.offset).build())
        }
        val (i, ms) = target(at)
        exo.setMediaSources(list, i, ms)
        exo.prepare()
    }

    /** Playlist item and position that show the frame on screen at [us]: ExoPlayer shows the first frame at or after a seek. */
    private fun target(us: Long): Pair<Int, Long> {
        val s = studio!!
        val i = s.runIndexAt(us)
        return i to ((s.frameAt(us)?.second ?: us) - s.runs()[i].from).coerceAtLeast(0) / 1000
    }

    /** Show timeline time [us]. Returns true if that needed a seek. */
    fun seekTo(us: Long): Boolean {
        val (i, ms) = target(us)
        if (exo.currentMediaItemIndex == i && exo.currentPosition == ms) return false
        exo.seekTo(i, ms)
        return true
    }

    /** Where playback is on the timeline. */
    val position: Long get() {
        val r = studio?.runs()?.getOrNull(exo.currentMediaItemIndex) ?: return 0
        return (r.from + exo.currentPosition * 1000).coerceAtMost(r.to)
    }

    val ended get() = exo.playbackState == Player.STATE_ENDED

    fun clear() { studio = null; exo.stop(); exo.clearMediaItems() }

    /**
     * How smoothly cuts play on the phone, for the log: the time between frames reaching the screen, and the longest
     * wait around each cut. ExoPlayer reports frames on its playback thread, everything else is on the main one.
     */
    private class Pace {
        private val at = ArrayList<Long>()
        private val cuts = ArrayList<Pair<Int, Long>>()
        private val decoders = ArrayList<Long>()
        private var dropped = 0
        fun start() = synchronized(this) { at.clear(); cuts.clear(); dropped = 0 }
        fun decoder() = synchronized(this) { decoders += System.nanoTime(); if (decoders.size > 64) decoders.removeAt(0) }
        fun dropped(n: Int) = synchronized(this) { dropped += n }
        fun frame(ns: Long) = synchronized(this) { at += ns; Unit }
        fun cut(run: Int) = synchronized(this) { cuts += run to System.nanoTime(); Unit }
        fun report(s: Studio) = synchronized(this) {
            if (at.size < 2) return@synchronized
            val gaps = at.zipWithNext { a, b -> a to b - a }
            fun ms(ns: Long) = "%.0f".format(ns / 1e6)
            Log.i(TAG, "studio play: ${at.size} frames, ${cuts.size} cuts, frame gaps median ${ms(gaps.map { it.second }.sorted()[gaps.size / 2])} ms, worst ${ms(gaps.maxOf { it.second })} ms, $dropped dropped" +
                cuts.joinToString("") { (i, t) ->
                    val near = gaps.filter { (a, g) -> a + g > t - 500_000_000 && a < t + 500_000_000 }.maxOfOrNull { it.second }
                    val r = s.runs().getOrNull(i)
                    "\n  cut to ${r?.block?.let { "#${it.id}" } ?: "black"} at ${(r?.from ?: 0) / 1000} ms: longest wait ${near?.let(::ms) ?: "?"} ms, its decoder started ${decoders.lastOrNull { it <= t }?.let { ms(t - it) } ?: "?"} ms ahead"
                })
        }
    }
}
