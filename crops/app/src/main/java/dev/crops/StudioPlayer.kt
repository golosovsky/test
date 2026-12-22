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
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.util.EventLogger
import java.nio.ByteBuffer

/**
 * Plays a [Studio] timeline: an ExoPlayer playlist with one item per run. Each item is the run's stretch of
 * the timeline as sound ([MixSound]) merged with the source video clipped to the run; black runs have sound only, and
 * PlayerView closes its shutter. The sound comes first in the merge, so it sets each item's length.
 */
class StudioPlayer(context: Context, private val onPlaying: (Boolean) -> Unit) {
    private val sound = MixSound()

    /**
     * Cuts rarely fall on a keyframe, so the decoder must first catch up from the one before. A second decoder
     * (ExoPlayer's pre-warming) does that ahead of the cut; with one, the picture froze for up to 1.3 s on the phone.
     */
    @androidx.annotation.OptIn(ExperimentalApi::class)
    val exo = ExoPlayer.Builder(context, object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(sound)).build()
    }.experimentalSetEnableMediaCodecVideoRendererPrewarming(true)).build()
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

    /** The picture's cuts: what each item shows and when. Muting a clip or trimming only its sound leaves them alone. */
    private data class Cut(val black: Boolean, val offset: Long, val from: Long, val to: Long)
    private var loaded: Pair<Uri, List<Cut>>? = null

    /**
     * Show [s] at timeline time [at], silent until [hear]. When its picture is the one already loaded, nothing is touched: it
     * plays on, with the sound it had until the new mix comes. Returns whether it had to load.
     */
    fun load(video: Uri, s: Studio, at: Long): Boolean {
        studio = s
        val now = video to s.runs().map { Cut(it.block == null, it.block?.offset ?: 0, it.from, it.to) }
        if (now == loaded) return false
        loaded = now
        sound.pcm = null
        val item = MediaItem.fromUri(video)
        val list = s.runs().map { r ->
            val from = Studio.sample(r.from); val to = Studio.sample(r.to)
            val audio: MediaSource = ProgressiveMediaSource.Factory { MixSound.Ruler(from, to) }.createMediaSource(MediaItem.fromUri("timeline:$from-$to.wav"))
            val b = r.block ?: return@map audio
            MergingMediaSource(true, audio, ClippingMediaSource.Builder(sources.createMediaSource(item))
                .setStartPositionUs(r.from - b.offset).setEndPositionUs(r.to - b.offset).build())
        }
        // While playing, go on from exactly here: a frame can last a second (a paused camera), and going back to its start is a jump.
        val (i, ms) = if (exo.playWhenReady) s.runIndexAt(at).let { it to (at - s.runs()[it].from) / 1000 } else target(at)
        exo.setMediaSources(list, i, ms)
        exo.prepare()
        return true
    }

    /** Play [mix] from now on (null: silence). The picture isn't touched; the speaker follows once its buffer has played out. */
    fun hear(mix: ByteBuffer?) {
        sound.pcm = mix
        if (exo.playWhenReady || exo.playbackState != Player.STATE_READY) return
        // Paused, that buffer holds the old sound: flush it by seeking away and back (ExoPlayer ignores a seek to where it is).
        val i = exo.currentMediaItemIndex; val ms = exo.currentPosition
        exo.seekTo(i, ms + 1); exo.seekTo(i, ms)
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

    fun clear() { studio = null; loaded = null; sound.pcm = null; exo.stop(); exo.clearMediaItems() }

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
