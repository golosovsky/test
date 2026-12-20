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
class DesktopEngine(private val ffDir: String) : Engine {

    companion object {
        val ffDir: String = System.getenv("FFMPEG_DIR").orEmpty()
        val video: String = System.getenv("CROPS_TEST_VIDEO").orEmpty()
        val available get() = ffDir.isNotEmpty() && File("$ffDir/ffmpeg").canExecute() && File(video).isFile
    }

    private val ids = AtomicInteger()
    private val live = ConcurrentHashMap<String, String>()
    val commands = mutableListOf<List<String>>()

    override fun input(context: Context, uri: Uri): String = once(uri.path!!)

    /** A single-use URL for [path], like FFmpegKitConfig.getSafParameterForRead. */
    fun once(path: String): String = "once:${ids.incrementAndGet()}".also { live[it] = path }

    override fun version() = String(run("ffmpeg", listOf("-version"))).lineSequence().first()

    override fun ffprobe(args: List<String>) = String(run("ffprobe", args))
    override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit) =
        runCatching { run("ffmpeg", args); true }.getOrElse { System.err.println(it.message); false }

    /** Desktop FFmpeg is its own process: "pipe:1" is its stdout. */
    override fun stream(args: List<String>, read: (InputStream) -> Unit): Boolean {
        val p = start("ffmpeg", args)
        p.inputStream.use { runCatching { read(it) }; it.copyTo(OutputStream.nullOutputStream()) }
        return p.waitFor() == 0
    }

    private fun start(tool: String, args: List<String>): Process {
        synchronized(commands) { commands += args }
        val resolved = args.map { a ->
            if (a.startsWith("once:")) checkNotNull(live.remove(a)) { "$a was already used: input URLs are single-use (FFmpegKit SAF)" } else a
        }
        return ProcessBuilder(listOf("$ffDir/$tool") + resolved).redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start()
    }

    fun run(tool: String, args: List<String>): ByteArray {
        synchronized(commands) { commands += args }
        val resolved = args.map { a ->
            if (a.startsWith("once:")) checkNotNull(live.remove(a)) { "$a was already used: input URLs are single-use (FFmpegKit SAF)" } else a
        }
        val p = ProcessBuilder(listOf("$ffDir/$tool") + resolved).start()
        val err = StringBuilder()
        val t = Thread { err.append(p.errorStream.bufferedReader().readText()) }.also { it.start() }
        val out = p.inputStream.readBytes()
        val code = p.waitFor(); t.join()
        check(code == 0) { "$tool exited $code: ${err.toString().takeLast(600)}" }
        return out
    }
}
