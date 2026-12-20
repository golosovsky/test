package dev.crops

import android.content.Intent
import android.media.MediaMetadataRetriever.OPTION_CLOSEST
import android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.video.videoFrameMillis
import coil3.video.videoFrameOption
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Glue only: system file picker -> ExoPlayer preview + Coil thumbnails -> FFmpegKit (FFmpeg 9.1) export. */
class MainActivity : AppCompatActivity() {

    data class Clip(val id: Int, val startMs: Long, val endMs: Long)

    private lateinit var player: ExoPlayer
    private lateinit var timeline: RecyclerView
    private lateinit var clipsGroup: ChipGroup
    private lateinit var markButton: MaterialButton
    private lateinit var exportButton: MaterialButton
    private lateinit var status: TextView
    private lateinit var progress: LinearProgressIndicator

    private var uri: Uri? = null
    private var baseName = "video"
    private var durationMs = 0L
    private var fps = 30.0
    private var shortSide = 1080L
    private var hwDecoder: String? = null

    /** Milliseconds per thumbnail tile, from zoomed-out to zoomed-in. Pinch walks this ladder. */
    private val steps = longArrayOf(60_000, 30_000, 10_000, 5_000, 2_000, 1_000, 500, 250, 100)
    private var stepIdx = 3
    private val step get() = steps[stepIdx]

    private val clips = mutableListOf<Clip>()
    private val selection = mutableListOf<Int>() // clip ids, in the order they were selected
    private var multi = false
    private var nextId = 1
    private var pendingIn: Long? = null
    private var exporting = false

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::open) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        player = ExoPlayer.Builder(this).build()
        findViewById<PlayerView>(R.id.player).player = player
        timeline = findViewById(R.id.timeline)
        clipsGroup = findViewById(R.id.clips)
        markButton = findViewById(R.id.mark)
        exportButton = findViewById(R.id.export)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)

        timeline.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        timeline.adapter = TileAdapter()
        val pinch = ScaleGestureDetector(this, PinchZoom())
        timeline.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                pinch.onTouchEvent(e); return e.pointerCount > 1
            }
            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) { pinch.onTouchEvent(e) }
        })

        findViewById<View>(R.id.open).setOnClickListener { pick.launch(arrayOf("video/*")) }
        markButton.setOnClickListener { mark() }
        exportButton.setOnClickListener { export() }
        FFmpegKitConfig.enableStatisticsCallback { s -> runOnUiThread { onStats(s.time.toLong()) } }

        val incoming = intent?.data ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (incoming != null) open(incoming) else pick.launch(arrayOf("video/*"))
        refresh()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }

    // ---- open + probe -------------------------------------------------------------------------

    private fun open(u: Uri) {
        uri = u
        clips.clear(); selection.clear(); multi = false; nextId = 1; pendingIn = null; durationMs = 0
        baseName = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }?.substringBeforeLast('.')?.replace(Regex("[^\\w.-]+"), "_") ?: "video"
        player.setMediaItem(MediaItem.fromUri(u))
        player.prepare()
        status.text = getString(R.string.probing)
        thread {
            val info = FFprobeKit.getMediaInformation(FFmpegKitConfig.getSafParameterForRead(this, u)).mediaInformation
            val v = info?.streams?.firstOrNull { it.type == "video" }
            runOnUiThread {
                durationMs = ((info?.duration?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                fps = v?.averageFrameRate?.split('/')?.let { (it[0].toDouble() / it.getOrElse(1) { "1" }.toDouble()) }
                    ?.takeIf { it.isFinite() && it > 0 } ?: 30.0
                shortSide = minOf(v?.width ?: 1080L, v?.height ?: 1080L)
                hwDecoder = v?.codec?.takeIf { it in setOf("h264", "hevc", "av1", "vp8", "vp9", "mpeg4") }?.let { "${it}_mediacodec" }
                refresh()
            }
        }
    }

    // ---- markers + clips ----------------------------------------------------------------------

    private fun mark() {
        val t = player.currentPosition
        val start = pendingIn
        if (start == null) {
            pendingIn = t
        } else if (t != start) {
            clips += Clip(nextId++, minOf(start, t), maxOf(start, t))
            pendingIn = null
        }
        refresh()
    }

    private fun tapClip(c: Clip) {
        if (multi) toggle(c.id)
        else if (selection == listOf(c.id)) selection.clear()
        else { selection.clear(); selection += c.id; player.seekTo(c.startMs) }
        refresh()
    }

    private fun toggle(id: Int) {
        if (!selection.remove(id)) selection += id
        if (selection.isEmpty()) multi = false
    }

    private fun refresh() {
        markButton.text = pendingIn?.let { getString(R.string.set_out, fmt(it, 1)) } ?: getString(R.string.set_in)
        markButton.isEnabled = uri != null
        clipsGroup.removeAllViews()
        for (c in clips) clipsGroup.addView(Chip(this).apply {
            val n = selection.indexOf(c.id)
            text = (if (multi && n >= 0) "${badge(n + 1)} " else "") + "#${c.id}  ${fmt(c.startMs, 1)} – ${fmt(c.endMs, 1)}"
            isCheckable = true
            isChecked = n >= 0
            isCloseIconVisible = true
            setOnClickListener { tapClip(c) }
            setOnLongClickListener {
                if (!multi) { multi = true; selection.clear() }
                toggle(c.id); refresh(); true
            }
            setOnCloseIconClickListener {
                clips.remove(c); selection.remove(c.id)
                if (selection.isEmpty()) multi = false
                refresh()
            }
        })
        exportButton.isEnabled = selection.isNotEmpty() && !exporting
        exportButton.text = if (selection.size > 1) getString(R.string.export_n, selection.size) else getString(R.string.export)
        if (!exporting) status.text = if (uri == null) getString(R.string.hint_open)
            else getString(R.string.zoom_label, fmt(step, 1), fmt(durationMs, 0))
        timeline.adapter?.notifyDataSetChanged()
    }

    // ---- export ---------------------------------------------------------------------------------

    private var progressBaseMs = 0L
    private var progressTotalMs = 1L

    private fun export() {
        val src = uri ?: return
        val chosen = selection.mapNotNull { id -> clips.find { it.id == id } }
        if (chosen.isEmpty()) return
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "crops").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val out = File(dir, "${baseName}_${stamp}_${chosen.joinToString("-") { "c${it.id}" }}.mp4")
        exporting = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        progressTotalMs = chosen.sumOf { it.endMs - it.startMs }.coerceAtLeast(1)
        progress.visibility = View.VISIBLE
        progress.setProgressCompat(0, false)
        status.text = getString(R.string.exporting, out.name)
        refresh()
        thread {
            val started = System.currentTimeMillis()
            val ok = runCatching { exportClips(src, chosen, out) }.getOrDefault(false)
            if (!ok) out.delete()
            val secs = (System.currentTimeMillis() - started) / 1000.0
            runOnUiThread {
                exporting = false
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                progress.visibility = View.GONE
                refresh()
                val msg = if (ok) getString(R.string.saved, "Download/crops/${out.name}", secs) else getString(R.string.failed)
                status.text = msg
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** One clip -> straight to the output. Several -> encode each, then concat demuxer with stream copy. */
    private fun exportClips(src: Uri, chosen: List<Clip>, out: File): Boolean {
        progressBaseMs = 0
        if (chosen.size == 1) return encode(src, chosen[0], out)
        val parts = chosen.mapIndexed { i, c ->
            File(cacheDir, "part$i.mp4").also { f ->
                if (!encode(src, c, f)) return false
                progressBaseMs += c.endMs - c.startMs
            }
        }
        val list = File(cacheDir, "parts.txt").apply { writeText(parts.joinToString("\n") { "file '${it.absolutePath}'" }) }
        val ok = ffmpeg("-f", "concat", "-safe", "0", "-i", list.absolutePath, "-c", "copy", "-movflags", "+faststart", out.absolutePath)
        parts.forEach { it.delete() }; list.delete()
        return ok
    }

    /** Hardware path first (MediaCodec decode + encode); if the device refuses, software libx264. */
    private fun encode(src: Uri, c: Clip, out: File): Boolean =
        encode(src, c, out, hardware = true) || encode(src, c, out, hardware = false)

    private fun encode(src: Uri, c: Clip, out: File, hardware: Boolean): Boolean {
        // YouTube recommended upload settings for SDR 1080p: H.264 High, AAC-LC 48 kHz stereo 384 kbps,
        // moov atom at the front, 8 Mbps (<=30 fps) / 12 Mbps (>30 fps). Never upscale.
        val high = fps > 31
        val outShort = minOf(shortSide, 1080L)
        val bitrate = when {
            outShort >= 1080 -> if (high) 12_000_000 else 8_000_000
            outShort >= 720 -> if (high) 7_500_000 else 5_000_000
            else -> if (high) 4_000_000 else 2_500_000
        }
        val gop = Math.round(fps).toInt().coerceAtLeast(1)
        val scale = "scale=w='if(gte(iw,ih),min(iw,1920),min(iw,1080))':h='if(gte(iw,ih),min(ih,1080),min(ih,1920))'" +
            ":force_original_aspect_ratio=decrease:force_divisible_by=2"
        val args = mutableListOf("-y", "-hide_banner")
        if (hardware && hwDecoder != null) args += listOf("-c:v", hwDecoder!!, "-ndk_codec", "1")
        args += listOf(
            // Samsung camera files are landscape-coded with a rotation flag (portrait = -90°). Keep the
            // flag instead of rotating pixels: no per-frame transpose, scale is a no-op for 1080p sources,
            // so MediaCodec decode feeds MediaCodec encode directly. Players and YouTube honour the flag.
            "-noautorotate",
            "-ss", sec(c.startMs), "-t", sec(c.endMs - c.startMs),
            "-i", FFmpegKitConfig.getSafParameterForRead(this, src),
            "-map", "0:v:0", "-map", "0:a:0?", "-sn", "-dn",
            "-vf", scale + if (hardware) ",format=nv12" else ",format=yuv420p",
            "-fps_mode", "passthrough",
        )
        args += if (hardware) listOf(
            "-c:v", "h264_mediacodec", "-ndk_codec", "1", "-profile:v", "high",
            "-bitrate_mode", "vbr", "-b:v", "$bitrate", "-g", "$gop",
        ) else listOf(
            "-c:v", "libx264", "-preset", "veryfast", "-profile:v", "high", "-crf", "20",
            "-maxrate", "$bitrate", "-bufsize", "${bitrate * 2}", "-g", "${(gop + 1) / 2}", "-bf", "2",
        )
        args += listOf("-c:a", "aac", "-b:a", "384k", "-ar", "48000", "-ac", "2", "-movflags", "+faststart", out.absolutePath)
        return ffmpeg(*args.toTypedArray())
    }

    private fun ffmpeg(vararg args: String): Boolean {
        val session = FFmpegKit.executeWithArguments(arrayOf(*args))
        if (!ReturnCode.isSuccess(session.returnCode)) android.util.Log.w("crops", session.allLogsAsString)
        return ReturnCode.isSuccess(session.returnCode)
    }

    private fun onStats(timeMs: Long) {
        if (exporting) progress.setProgressCompat(((progressBaseMs + timeMs) * 100 / progressTotalMs).toInt().coerceIn(0, 100), true)
    }

    // ---- timeline -------------------------------------------------------------------------------

    private inner class TileAdapter : RecyclerView.Adapter<TileHolder>() {
        override fun getItemCount() = if (uri == null || durationMs <= 0) 0 else ((durationMs - 1) / step + 1).toInt()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            TileHolder(LayoutInflater.from(parent.context).inflate(R.layout.tile, parent, false))

        override fun onBindViewHolder(h: TileHolder, position: Int) {
            val t = position * step
            h.image.load(uri) {
                videoFrameMillis(t)
                // Keyframe-only seeks are instant; when zoomed in we want the exact frame instead.
                videoFrameOption(if (step >= 2_000) OPTION_CLOSEST_SYNC else OPTION_CLOSEST)
            }
            val inPending = pendingIn?.let { it >= t && it < t + step } == true
            val inClip = clips.any { it.startMs < t + step && it.endMs > t }
            h.label.text = (if (inPending) "IN " else "") + fmt(t, if (step < 1_000) 3 else 0)
            h.itemView.foreground = when {
                inPending -> getDrawable(R.drawable.tile_pending)
                inClip -> getDrawable(R.drawable.tile_clip)
                else -> null
            }
            h.itemView.setOnClickListener { player.seekTo(t) }
        }
    }

    private class TileHolder(v: View) : RecyclerView.ViewHolder(v) {
        val image: ImageView = v.findViewById(R.id.thumb)
        val label: TextView = v.findViewById(R.id.time)
    }

    private inner class PinchZoom : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var acc = 1f
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { acc = 1f; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            acc *= d.scaleFactor
            val next = when {
                acc > 1.35f -> stepIdx + 1   // fingers apart -> zoom in -> finer time
                acc < 0.74f -> stepIdx - 1
                else -> return true
            }.coerceIn(0, steps.lastIndex)
            acc = 1f
            if (next == stepIdx) return true
            val anchor = timeline.findChildViewUnder(d.focusX, d.focusY)
            val anchorMs = anchor?.let { timeline.getChildAdapterPosition(it) * step } ?: player.currentPosition
            stepIdx = next
            refresh()
            val tileW = anchor?.width ?: 0
            (timeline.layoutManager as LinearLayoutManager)
                .scrollToPositionWithOffset((anchorMs / step).toInt(), (d.focusX - tileW / 2).toInt())
            return true
        }
    }

    // ---- formatting -----------------------------------------------------------------------------

    private fun sec(ms: Long) = String.format(Locale.US, "%.3f", ms / 1000.0)

    private fun fmt(ms: Long, decimals: Int): String {
        val h = ms / 3_600_000; val m = ms / 60_000 % 60; val s = ms / 1000 % 60
        val base = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
        return when (decimals) {
            0 -> base
            1 -> "$base.${ms % 1000 / 100}"
            else -> "$base.%03d".format(ms % 1000)
        }
    }

    /** ① ② ③ … ⑳, then (21) (22) … */
    private fun badge(n: Int) = if (n in 1..20) (0x2460 + n - 1).toChar().toString() else "($n)"
}
