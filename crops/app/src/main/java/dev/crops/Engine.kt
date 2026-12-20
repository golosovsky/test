package dev.crops

import android.content.Context
import android.net.Uri
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.ReturnCode

/**
 * The only two things the app asks of FFmpeg. On the phone: FFmpegKit (FFmpeg 9.1, in-process).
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

    companion object {
        /** Swapped by tests before the activity starts. */
        var instance: Engine = FFmpegKitEngine
    }
}

object FFmpegKitEngine : Engine {
    override fun input(context: Context, uri: Uri): String = FFmpegKitConfig.getSafParameterForRead(context, uri)

    override fun ffprobe(args: List<String>): String = FFprobeKit.executeWithArguments(args.toTypedArray()).output ?: ""

    override fun ffmpeg(args: List<String>, onProgressMs: (Long) -> Unit): Boolean {
        FFmpegKitConfig.enableStatisticsCallback { onProgressMs(it.time.toLong()) }
        val session = FFmpegKit.executeWithArguments(args.toTypedArray())
        val ok = ReturnCode.isSuccess(session.returnCode)
        if (!ok) android.util.Log.w("crops", session.allLogsAsString)
        return ok
    }
}
