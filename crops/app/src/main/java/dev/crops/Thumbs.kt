package dev.crops

import android.graphics.Bitmap
import android.util.Log
import android.util.LruCache
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/**
 * Exact frames for the scrub strip, made on demand by FFmpeg straight into memory: FFmpeg decodes
 * (MediaCodec hardware first) only the stretch you are looking at and streams tiny raw RGB565
 * pictures through a pipe; they become Bitmaps in Android's LruCache, which drops the oldest when
 * its budget is full. Nothing is written to storage.
 */
class Thumbs(
    private val engine: Engine,
    private val input: () -> String,
    private val probe: Export.Probe,
    val width: Int,
    val height: Int,
    /** Shared by the project's videos, so that several take no more memory than one. */
    private val shelf: Shelf = Shelf(),
    private val file: Int = 0,
    private val onNewFrames: () -> Unit,
) {
    /** The frames in memory, by video and frame. */
    class Shelf : LruCache<Long, Bitmap>(64 * 1024) { // KB
        override fun sizeOf(key: Long, value: Bitmap) = value.byteCount / 1024
    }
    private fun key(frame: Int) = (file.toLong() shl 32) or frame.toLong()
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "thumbs") }
    @Volatile private var queued: IntRange? = null
    @Volatile private var running: IntRange? = null
    @Volatile var busy = false
        private set
    private var hardware = true

    companion object {
        /** The open video's thumbnails, for the storage screen. */
        @Volatile var open: java.lang.ref.WeakReference<Thumbs>? = null
    }
    init { open = java.lang.ref.WeakReference(this) }

    fun memoryBytes() = shelf.size() * 1024L
    fun frames() = shelf.snapshot().size

    operator fun get(frame: Int): Bitmap? = shelf.get(key(frame))

    /** Make sure frames [range] are in memory; while a run is busy, only the newest request waits. */
    fun request(range: IntRange) {
        val missing = range.filter { shelf.get(key(it)) == null }
        if (missing.isEmpty()) return
        val want = missing.first()..missing.last()
        if (queued == want || running?.let { want.first >= it.first && want.last <= it.last } == true) return
        queued = want
        busy = true
        worker.execute {
            if (queued != want) return@execute // a newer request replaced this one
            running = want
            decode(want)
            running = null
            if (queued == want) { queued = null; busy = false }
            onNewFrames()
        }
    }

    private fun decode(range: IntRange) {
        val started = System.currentTimeMillis()
        val frameBytes = width * height * 2
        var next = range.first
        var firstAt = 0L
        for (hw in if (hardware) listOf(true, false) else listOf(false)) {
            val ok = engine.stream(Export.thumbArgs(input(), probe, next, range.last, width, height, hw)) { s ->
                val data = DataInputStream(s)
                val buf = ByteArray(frameBytes)
                while (next <= range.last && runCatching { data.readFully(buf) }.isSuccess) {
                    if (firstAt == 0L) firstAt = System.currentTimeMillis() - started
                    shelf.put(key(next++), Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).apply { copyPixelsFromBuffer(ByteBuffer.wrap(buf)) })
                    if ((next - range.first) % 8 == 0) onNewFrames()
                }
            }
            if (ok && next > range.last) break
            if (hw && next == range.first) hardware = false // no hardware decoder for this file: software from now on
        }
        Log.i(TAG, "thumbs: f${range.first}..f${range.last}: ${next - range.first} frames ${width}x$height, first after $firstAt ms, all in ${System.currentTimeMillis() - started} ms" +
            (if (hardware) "" else " (software decode)"))
    }
}
