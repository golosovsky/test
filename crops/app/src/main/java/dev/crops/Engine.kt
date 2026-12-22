package dev.crops

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Log
import com.antonkarpenko.ffmpegkit.FFmpegSession
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.FFprobeSession
import com.antonkarpenko.ffmpegkit.LogCallback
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
    fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit): Boolean = ffmpegStats(args) { onProgressMs(it.timeMs) }
    /** Like [ffmpeg], with every statistics line FFmpeg reports (frame, fps, time, size, bitrate, speed). */
    fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit): Boolean
    /** The last lines FFmpeg wrote when a run on this thread last failed. */
    fun failure(): String? = failed.get()
    /** Stop the FFmpeg run that [of] is waiting for, if any (it then returns false). Others go on. */
    fun cancel(of: Thread) {}
    /** Run ffmpeg with its output ([Export.PIPE]) going to [read] through memory; [read] gets all of it. */
    fun stream(args: List<String>, read: (InputStream) -> Unit): Boolean
    fun version(): String

    companion object {
        /** Swapped by tests before the activity starts. */
        var instance: Engine = FFmpegKitEngine

        private val failed = ThreadLocal<String?>()
        /** Remember why a run failed: the end of its [log], without the progress lines. */
        fun failed(log: String) = failed.set(log.lineSequence().filter { it.isNotBlank() && !it.startsWith("frame=") && !it.startsWith("bench:") }.toList().takeLast(8).joinToString("\n").takeLast(1000))
    }
}

/**
 * Every run leaves one line in the log: result, time, CPU time, peak memory, command. FFmpeg's own words come after it in whole
 * lines (tag "ffmpeg"; FFmpegKit would print every fragment as a line of its own), always for a file being made. A run that
 * only reads ([stream]: thumbnails, the lane, the mix) tells them when it fails: they were 84% of the owner's log, and
 * pushed its beginning out. ffprobe's output is the data itself.
 */
object FFmpegKitEngine : Engine {
    override fun input(context: Context, uri: Uri): String = FFmpegKitConfig.getSafParameterForRead(context, uri)

    override fun version() = "FFmpeg ${FFmpegKitConfig.getFFmpegVersion()} (FFmpegKit ${FFmpegKitConfig.getVersion()})"

    override fun ffprobe(args: List<String>): String {
        val s = FFprobeSession.create(args.toTypedArray(), null, null, LogRedirectionStrategy.NEVER_PRINT_LOGS)
        FFmpegKitConfig.ffprobeExecute(s)
        Log.i(TAG, "ffprobe: rc=${s.returnCode} ${s.duration} ms | ${s.command}")
        if (!ReturnCode.isSuccess(s.returnCode)) Log.w(TAG, "ffprobe: failed\n${s.output.take(4000)}\n${s.failStackTrace ?: ""}")
        return s.output ?: ""
    }

    override fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit) = run(args, true, onStats)

    private fun run(args: List<String>, tell: Boolean, onStats: (Stats) -> Unit): Boolean {
        val lines = FfmpegLines { Log.i(FFMPEG, it) }
        val s = FFmpegSession.create(args.toTypedArray(), null, if (tell) LogCallback { lines.add(it.message.orEmpty()) } else null, {
            onStats(Stats(it.videoFrameNumber.toLong(), it.videoFps.toDouble(), it.time.toLong(), it.size, it.bitrate, it.speed))
        }, LogRedirectionStrategy.NEVER_PRINT_LOGS)
        running[Thread.currentThread()] = s.sessionId
        try { FFmpegKitConfig.ffmpegExecute(s) } finally { running.remove(Thread.currentThread()) }
        val said = s.allLogsAsString.orEmpty(); val ok = ReturnCode.isSuccess(s.returnCode)
        Log.i(TAG, "ffmpeg: rc=${s.returnCode} ${s.duration} ms${FfmpegLines.cost(said)} | ${s.command}")
        if (!tell && !ok) lines.add(said)
        lines.add("\n") // what FFmpeg ended without a new line
        if (!ok) {
            s.failStackTrace?.let { Log.e(TAG, "ffmpeg: $it") }
            Engine.failed(said + (s.failStackTrace ?: ""))
        }
        return ok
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
            run(args.map { if (it == Export.PIPE) "pipe:${pipe.fd}" else it.replace(Export.PIPE_IN_FILTER, "pipe\\\\:${pipe.fd}") }, false) {}
        }
        reader.join()
        return ok
    }

    private val running = java.util.concurrent.ConcurrentHashMap<Thread, Long>()
    override fun cancel(of: Thread) { running[of]?.let { com.antonkarpenko.ffmpegkit.FFmpegKit.cancel(it) } }
}

/**
 * One of FFmpeg's own progress reports (the "frame= fps= size= time= bitrate= speed=" line), as FFmpegKit
 * passes it on: [timeMs] of output written, [sizeBytes] so far, [kbps] average bitrate, [speed] × real time.
 */
data class Stats(val frame: Long, val fps: Double, val timeMs: Long, val sizeBytes: Long, val kbps: Double, val speed: Double)

const val TAG = "crops"
const val FFMPEG = "ffmpeg"

/** FFmpeg's output comes in fragments: [say] it by the line. Its running progress is left out, but for the last ("Lsize"). */
class FfmpegLines(private val say: (String) -> Unit) {
    private val rest = StringBuilder()
    @Synchronized fun add(text: String) {
        rest.append(text)
        while (true) {
            val end = rest.indexOfAny(charArrayOf('\n', '\r')).takeIf { it >= 0 } ?: return
            val line = rest.substring(0, end); rest.delete(0, end + 1)
            if (line.isNotBlank() && !(line.startsWith("frame=") && "Lsize=" !in line)) say(line)
        }
    }

    companion object {
        /** What the run took, from FFmpeg's -benchmark: ", cpu 0.13 + 0.19 s, 492 MB"; empty if it doesn't say. */
        fun cost(said: String): String {
            fun find(what: String) = Regex("bench: .*$what=([0-9.]+)").find(said)?.groupValues?.get(1)?.toDoubleOrNull()
            val user = find("utime") ?: return ""
            return ", cpu %.2f + %.2f s, %.0f MB".format(java.util.Locale.US, user, find("stime") ?: 0.0, (find("maxrss") ?: 0.0) / 1024)
        }
    }
}

/** Run [block] and log how long it took: "what: N ms". */
inline fun <T> timed(what: String, block: () -> T): T {
    val t0 = System.nanoTime()
    try { return block() } finally { Log.i(TAG, "$what: ${(System.nanoTime() - t0) / 1_000_000} ms") }
}
