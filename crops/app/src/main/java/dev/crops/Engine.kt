package dev.crops

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.antonkarpenko.ffmpegkit.FFmpegSession
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.FFprobeSession
import com.antonkarpenko.ffmpegkit.LogRedirectionStrategy
import com.antonkarpenko.ffmpegkit.ReturnCode
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread

/**
 * The only things the app asks of FFmpeg. On the phone: FFmpegKit (FFmpeg 9.1, in-process).
 * In tests: a desktop FFmpeg 9.1 binary, so UI tests run the very same command lines end to end.
 */
interface Engine {
    /**
     * A read-only URL for the picked document, good for ONE FFmpeg input: FFmpegKit forgets a SAF id
     * once FFmpeg closes it. Ask again for every -i and every run. (The test engine enforces this.)
     */
    fun input(context: Context, uri: Uri): String
    fun ffprobe(args: List<String>): String
    fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit): Boolean
    /** Run ffmpeg with its output ([Export.PIPE]) going to [read] through memory; [read] gets all of it. */
    fun stream(args: List<String>, read: (InputStream) -> Unit): Boolean
    fun version(): String

    companion object {
        /** Swapped by tests before the activity starts. */
        var instance: Engine = FFmpegKitEngine
    }
}

/**
 * Logging is FFmpegKit's own: every ffmpeg run's full output goes to Logcat (tag "ffmpeg-kit").
 * ffprobe's output is the data itself (one line per frame), so it is kept out of Logcat.
 */
object FFmpegKitEngine : Engine {
    override fun input(context: Context, uri: Uri): String = FFmpegKitConfig.getSafParameterForRead(context, uri)

    override fun version() = "FFmpeg ${FFmpegKitConfig.getFFmpegVersion()} (FFmpegKit ${FFmpegKitConfig.getVersion()})"

    override fun ffprobe(args: List<String>): String {
        val s = FFprobeSession.create(args.toTypedArray(), null, null, LogRedirectionStrategy.NEVER_PRINT_LOGS)
        FFmpegKitConfig.ffprobeExecute(s)
        Log.i(TAG, "ffprobe ${s.command}: rc=${s.returnCode} in ${s.duration} ms")
        if (!ReturnCode.isSuccess(s.returnCode)) Log.w(TAG, "ffprobe failed:\n${s.output.take(4000)}\n${s.failStackTrace ?: ""}")
        return s.output ?: ""
    }

    override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit): Boolean {
        val s = FFmpegSession.create(args.toTypedArray(), null, null, { onProgressMs(it.time.toLong()) }, LogRedirectionStrategy.ALWAYS_PRINT_LOGS)
        FFmpegKitConfig.ffmpegExecute(s)
        Log.i(TAG, "ffmpeg ${s.command}: rc=${s.returnCode} in ${s.duration} ms ${s.failStackTrace ?: ""}")
        return ReturnCode.isSuccess(s.returnCode)
    }

    /**
     * An OS pipe: FFmpeg (in this process) writes to "pipe:<fd>" — it duplicates the descriptor and
     * closes only its copy — while a reader thread consumes the other end. Always drained to the end,
     * so FFmpeg never hits a closed pipe.
     */
    override fun stream(args: List<String>, read: (InputStream) -> Unit): Boolean {
        val (r, w) = ParcelFileDescriptor.createPipe()
        val reader = thread(name = "ffmpeg-pipe") {
            ParcelFileDescriptor.AutoCloseInputStream(r).use { runCatching { read(it) }; it.copyTo(OutputStream.nullOutputStream()) }
        }
        val ok = w.use { pipe ->
            ffmpeg(args.map { if (it == Export.PIPE) "pipe:${pipe.fd}" else it.replace(Export.PIPE_IN_FILTER, "pipe\\\\:${pipe.fd}") }) {}
        }
        reader.join()
        return ok
    }
}

const val TAG = "crops"

/** Run [block] and log how long it took: "what: N ms". */
inline fun <T> timed(what: String, block: () -> T): T {
    val t0 = System.nanoTime()
    try { return block() } finally { Log.i(TAG, "$what: ${(System.nanoTime() - t0) / 1_000_000} ms") }
}
