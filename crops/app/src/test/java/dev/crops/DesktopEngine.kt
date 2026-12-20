package dev.crops

import android.content.Context
import android.net.Uri
import java.io.File

/** Engine backed by a desktop FFmpeg 9.1 binary: same command lines as the phone, run on this machine. */
class DesktopEngine(private val ffDir: String) : Engine {

    companion object {
        val ffDir: String = System.getenv("FFMPEG_DIR").orEmpty()
        val video: String = System.getenv("CROPS_TEST_VIDEO").orEmpty()
        val available get() = ffDir.isNotEmpty() && File("$ffDir/ffmpeg").canExecute() && File(video).isFile
    }

    override fun input(context: Context, uri: Uri): String = uri.path!!
    override fun ffprobe(args: List<String>) = String(run("ffprobe", args))
    override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit) =
        runCatching { run("ffmpeg", args); true }.getOrElse { System.err.println(it.message); false }

    fun run(tool: String, args: List<String>): ByteArray {
        val p = ProcessBuilder(listOf("$ffDir/$tool") + args).start()
        val err = StringBuilder()
        val t = Thread { err.append(p.errorStream.bufferedReader().readText()) }.also { it.start() }
        val out = p.inputStream.readBytes()
        val code = p.waitFor(); t.join()
        check(code == 0) { "$tool exited $code: ${err.toString().takeLast(600)}" }
        return out
    }
}
