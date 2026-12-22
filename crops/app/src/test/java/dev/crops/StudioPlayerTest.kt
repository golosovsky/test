package dev.crops

import android.graphics.SurfaceTexture
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaFormat
import android.net.Uri
import android.os.Looper
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaCodecList
import java.io.File
import java.time.Duration

/**
 * A rule: Robolectric's pretend HEVC decoder, which hands its input back as output: frames without a picture, but on time.
 * Media3 remembers for the life of the JVM which decoders there are, so that is cleared before (or it finds none) and after (or
 * the next class in this JVM finds one that is gone).
 */
class PretendDecoder(private val buffer: Int) : org.junit.rules.ExternalResource() {
    override fun before() {
        MediaCodecUtil.clearDecoderInfoCache()
        val format = MediaFormat.createVideoFormat("video/hevc", 1920, 1080)
        ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName("c2.test.hevc.decoder").setCapabilities(
            MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format)
                .setProfileLevels(arrayOf(CodecProfileLevel().apply { profile = CodecProfileLevel.HEVCProfileMain; level = CodecProfileLevel.HEVCHighTierLevel62 }))
                .setColorFormats(intArrayOf(0x7F420888)).build()).build())
        ShadowMediaCodec.addDecoder("c2.test.hevc.decoder", ShadowMediaCodec.CodecConfig(buffer, buffer) { i, o -> o.put(i) })
    }
    override fun after() = MediaCodecUtil.clearDecoderInfoCache()
}

/** Studio's preview with a [PretendDecoder]. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StudioPlayerTest {
    @get:Rule val decoder = PretendDecoder(2_000_000)

    @Test fun theNextClipsDecoderIsReadyBeforeTheCut() {
        assumeTrue(DesktopEngine.available)
        ShadowLog.stream = System.out
        val e = DesktopEngine(DesktopEngine.ffDir); val v = DesktopEngine.video
        val probe = Export.parseProbe(e.ffprobe(Export.probeStreamsArgs(v)), e.ffprobe(Export.probeFramesArgs(v)))!!
        val s = Studio(probe.pts, listOf(Clip(1, 10, 40), Clip(2, 95, 125), Clip(3, 50, 80)))
        val sp = StudioPlayer(ApplicationProvider.getApplicationContext()) {}
        val story = mutableListOf<String>()
        sp.exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoEnabled(t: AnalyticsListener.EventTime, c: DecoderCounters) { story += "enabled" }
            override fun onVideoDecoderInitialized(t: AnalyticsListener.EventTime, name: String, atMs: Long, tookMs: Long) { story += "decoder" }
            override fun onMediaItemTransition(t: AnalyticsListener.EventTime, item: MediaItem?, reason: Int) { story += "run ${sp.exo.currentMediaItemIndex}" }
        })
        sp.exo.setVideoSurface(Surface(SurfaceTexture(0)))
        sp.load(Uri.fromFile(File(DesktopEngine.video)), s, 0)
        sp.exo.play()
        val end = System.currentTimeMillis() + 20_000
        while (sp.exo.playbackState != Player.STATE_ENDED) {
            check(System.currentTimeMillis() < end) { "stuck: $story ${sp.exo.playbackState} ${sp.exo.playerError}" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5)); Thread.sleep(5)
        }
        println("story: $story")
        for (cut in 1..2) {
            val before = story.subList(0, story.indexOf("run $cut")).count { it == "decoder" }
            assertTrue("$cut cuts need ${cut + 1} decoders by then: $story", before >= cut + 1)
        }
        assertTrue("the log tells how each cut went", ShadowLog.getLogsForTag(TAG).any { "cut to #2" in it.msg && "its decoder started" in it.msg })
    }
}
