package dev.crops

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Studio's sound, kept apart from the playlist so that a new mix never disturbs the picture. The playlist carries a
 * [Ruler] instead of sound: PCM in which every sample is its own place on the timeline. This processor (ExoPlayer's
 * hook just before the speaker) swaps each of those for the mix's sample there. So whatever the player does (seek, cut,
 * drop), sound can't be out of place, and changing [pcm] while playing needs no reload.
 */
class MixSound : BaseAudioProcessor() {
    /** FFmpeg's mix of the whole timeline, 48 kHz stereo 16-bit; null is silence. */
    @Volatile var pcm: ByteBuffer? = null

    override fun onConfigure(f: AudioFormat): AudioFormat =
        if (f.encoding == C.ENCODING_PCM_16BIT && f.channelCount == 2 && f.sampleRate == Studio.RATE) f else throw UnhandledAudioFormatException(f)

    override fun queueInput(places: ByteBuffer) {
        val out = replaceOutputBuffer(places.remaining())
        val mix = pcm; val n = (mix?.capacity() ?: 0) / Studio.FRAME_BYTES
        while (places.hasRemaining()) places.getInt().let { out.putInt(if (it in 0 until n) mix!!.getInt(it * Studio.FRAME_BYTES) else 0) }
        out.flip()
    }

    /** A WAV made on the fly: timeline samples [from]..<[to], each holding its own number (32 bits: the two 16-bit channels). */
    class Ruler(private val from: Long, private val to: Long) : BaseDataSource(false) {
        private val header = Studio.wavHeader((to - from) * Studio.FRAME_BYTES)
        private val size = header.size + (to - from) * Studio.FRAME_BYTES
        private val block = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        private var at = 0L; private var end = 0L

        override fun open(spec: DataSpec): Long {
            transferInitializing(spec)
            at = spec.position
            end = if (spec.length == C.LENGTH_UNSET.toLong()) size else minOf(size, at + spec.length)
            transferStarted(spec)
            return end - at
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (at >= end) return C.RESULT_END_OF_INPUT
            val n: Int
            if (at < header.size) {
                n = minOf(length.toLong(), header.size - at, end - at).toInt()
                header.copyInto(buffer, offset, at.toInt(), at.toInt() + n)
            } else {
                val skip = ((at - header.size) % Studio.FRAME_BYTES).toInt()
                val first = from + (at - header.size) / Studio.FRAME_BYTES
                n = minOf(length.toLong(), (block.capacity() - skip).toLong(), end - at).toInt()
                for (k in 0..(skip + n - 1) / Studio.FRAME_BYTES) block.putInt(k * Studio.FRAME_BYTES, (first + k).toInt())
                System.arraycopy(block.array(), skip, buffer, offset, n)
            }
            at += n
            bytesTransferred(n)
            return n
        }

        override fun getUri(): Uri = Uri.parse("timeline:$from-$to.wav")
        override fun close() = transferEnded()
    }
}
