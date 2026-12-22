package dev.crops

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Engine backed by a desktop FFmpeg 9.1 binary: same command lines as the phone, run on this machine.
 * Inputs behave like FFmpegKit's SAF ids: each URL from [input] opens once, then it is gone.
 */
class DesktopEngine(private val ffDir: String, /** Saving really runs, to be watched and cancelled; else its outcome may be known ([Known]). */ var real: Boolean = false) : Engine {

    companion object {
        val ffDir: String = System.getenv("FFMPEG_DIR").orEmpty()
        val video: String = System.getenv("CROPS_TEST_VIDEO").orEmpty()
        val available get() = ffDir.isNotEmpty() && File("$ffDir/ffmpeg").canExecute() && File(video).isFile
    }

    private val ids = AtomicInteger()
    private val live = ConcurrentHashMap<String, String>()
    val commands = mutableListOf<List<String>>()

    /** A file:// path, or a file the app saved through the fake MediaStore (an artifact opened from Artifacts). */
    override fun input(context: Context, uri: Uri): String = once(FakeMediaStore.files[uri]?.path ?: uri.path!!)

    /** A single-use URL for [path], like FFmpegKitConfig.getSafParameterForRead. */
    fun once(path: String): String = "once:${ids.incrementAndGet()}".also { live[it] = path }

    override fun version() = String(run("ffmpeg", listOf("-version"))).lineSequence().first()

    override fun ffprobe(args: List<String>) = String(run("ffprobe", args))
    /**
     * FFmpeg's own progress, as on the phone: the same "frame= fps= size= time= bitrate= speed=" report that
     * FFmpegKit hands the app, read here from FFmpeg's -progress output (one key=value block per update).
     */
    override fun ffmpegStats(args: List<String>, onStats: (Stats) -> Unit): Boolean {
        if (!real) return runCatching { make(args, onStats) }.onFailure { Engine.failed(it.message.orEmpty()) }.isSuccess
        return Known.really("ffmpeg", args) { watched(args, onStats) }
    }

    private fun watched(args: List<String>, onStats: (Stats) -> Unit): Boolean {
        val p = start("ffmpeg", listOf("-progress", "pipe:2", "-stats_period", "0.25") + args, stderr = true)
        val err = StringBuilder()
        progress(p.errorStream.bufferedReader(), err, onStats)
        val ok = p.waitFor() == 0
        running -= Thread.currentThread()
        if (!ok) { System.err.println(err.takeLast(600)); Engine.failed(err.toString()) }
        return ok
    }

    /** Make a file whose content is what is tested, with the progress FFmpeg reported: known from before if nothing changed ([Known]). */
    fun make(args: List<String>, onStats: (Stats) -> Unit = {}) =
        progress(run("ffmpeg", listOf("-progress", "pipe:1", "-stats_period", "0.25") + args).inputStream().bufferedReader(), StringBuilder(), onStats)

    private fun progress(from: java.io.BufferedReader, other: StringBuilder, onStats: (Stats) -> Unit) {
        val block = HashMap<String, String>()
        from.forEachLine { line ->
            val (k, v) = line.split('=', limit = 2).let { if (it.size == 2) it[0].trim() to it[1].trim() else return@forEachLine run { other.appendLine(line); Unit } }
            block[k] = v
            if (k == "progress") {
                fun d(key: String) = block[key]?.removeSuffix("x")?.removeSuffix("kbits/s")?.trim()?.toDoubleOrNull() ?: 0.0
                onStats(Stats(d("frame").toLong(), d("fps"), (d("out_time_us") / 1000).toLong(), d("total_size").toLong(), d("bitrate"), d("speed")))
                block.clear()
            }
        }
    }

    /** Like the phone's: FFmpeg ends in its own time, which x265 takes seconds for. After a few of them it has shown enough. */
    override fun cancel(of: Thread) {
        val p = running[of] ?: return
        p.destroy(); java.util.concurrent.CompletableFuture.delayedExecutor(4, java.util.concurrent.TimeUnit.SECONDS).execute { p.destroyForcibly() }
    }
    private val running = ConcurrentHashMap<Thread, Process>()

    /** Desktop FFmpeg is its own process: "pipe:1" is its stdout. What it says is known from before if nothing changed ([Known]). */
    override fun stream(args: List<String>, read: (InputStream) -> Unit): Boolean {
        val resolved = resolve(args)
        val said = Known.output(ffDir, "ffmpeg", resolved) { runCatching { exec("ffmpeg", resolved) }.getOrNull() }
        if (said != null) { runCatching { read(said.inputStream()) }; return true }
        // It failed: once more as it happens, so that [read] gets what there was.
        val p = ProcessBuilder(listOf("$ffDir/ffmpeg") + resolved).redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
        p.inputStream.use { runCatching { read(it) }; it.copyTo(OutputStream.nullOutputStream()) }
        return p.waitFor() == 0
    }

    /** The command with its single-use inputs opened: each is gone after this. */
    private fun resolve(args: List<String>): List<String> {
        synchronized(commands) { commands += args }
        return args.map { a ->
            if (a.startsWith("once:")) checkNotNull(live.remove(a)) { "$a was already used: input URLs are single-use (FFmpegKit SAF)" } else a
        }
    }

    private fun start(tool: String, args: List<String>, stderr: Boolean = false): Process {
        val resolved = resolve(args)
        val b = ProcessBuilder(listOf("$ffDir/$tool") + resolved)
        if (!stderr) b.redirectError(ProcessBuilder.Redirect.to(File("/dev/null")))
        return b.start().also { if (stderr) running[Thread.currentThread()] = it }
    }

    /** What [tool] writes to its output, or the file it makes; known from before if nothing changed ([Known]). */
    fun run(tool: String, args: List<String>): ByteArray { val resolved = resolve(args); return Known.output(ffDir, tool, resolved) { exec(tool, resolved) }!! }

    private fun exec(tool: String, resolved: List<String>): ByteArray {
        val p = ProcessBuilder(listOf("$ffDir/$tool") + resolved).start()
        val err = StringBuilder()
        val t = Thread { err.append(p.errorStream.bufferedReader().readText()) }.also { it.start() }
        val out = p.inputStream.readBytes()
        val code = p.waitFor(); t.join()
        check(code == 0) { "$tool exited $code: ${err.toString().takeLast(600)}" }
        return out
    }
}
