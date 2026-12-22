package dev.crops

import android.content.Intent
import android.media.MediaCodecList
import android.os.Build
import android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.util.Log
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
import androidx.core.content.contentValuesOf
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.video.videoFrameMicros
import coil3.video.videoFrameOption
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/**
 * Glue only. Logic lives in Android-free classes (Export, Timeline, Session); FFmpeg is behind Engine.
 * Preview: Media3 ExoPlayer (scrubbing mode). Thumbnails: Coil video frames. Widgets: Material 3.
 */
class MainActivity : AppCompatActivity() {

    internal lateinit var player: ExoPlayer
    internal lateinit var strip: RecyclerView
    internal lateinit var wheel: ZoomWheel
    private lateinit var contextName: TextView
    private lateinit var contextPath: TextView
    private lateinit var clipsGroup: ChipGroup
    private lateinit var markButton: MaterialButton
    private lateinit var exportButton: MaterialButton
    private lateinit var status: TextView
    private lateinit var progress: LinearProgressIndicator
    internal lateinit var tabs: BottomNavigationView
    private lateinit var editor: View
    internal lateinit var library: RecyclerView
    internal val rows = Library.Adapter()
    internal lateinit var compressList: RecyclerView
    internal val presets = CompressList({ compress(it) }, { cancelCompress() })
    private lateinit var frameLog: FrameLog

    /** Current tab. Every tab works on the same one video ([uri]): the player always shows it. */
    internal var tab = R.id.tab_crops
    /** The strip with its marks is on screen: the Crops tab, and Studio's first step. */
    private val editing get() = tab == R.id.tab_crops || (tab == R.id.tab_studio && !arranging)

    companion object {
        /** This run's log (Logcat lets an app read its own lines). Tests swap in Robolectric's log. */
        var liveLog: () -> String = { Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime")).inputStream.bufferedReader().readText() }
    }

    private val engine get() = Engine.instance
    internal var uri: Uri? = null
    private var baseName = "video"
    internal var probe: Export.Probe? = null
    internal var timeline = Timeline(LongArray(0))
    internal var thumbs: Thumbs? = null
    internal var wave: Wave? = null
    internal var loudness: Loudness? = null
    internal val lane by lazy { AudioLane() } // needs resources, so not before onCreate
    internal var lastInfo: String? = null
    internal var session = Session()
    internal var exporting = false
    /** Last thing that went wrong; stays on the status line until the next success. */
    internal var problem: String? = null
    private var thumbErrors = 0
    internal var lastExport: Uri? = null
    private val pts get() = probe?.pts ?: LongArray(0)

    private var userScrubbing = false
    private var openedAt = 0L
    private var scrubFrom = 0; private var scrubAt = 0L; private var scrubSeeks = 0
    private fun now() = System.nanoTime() / 1_000_000
    private fun sinceOpen() = "+${now() - openedAt} ms since open"
    /** Media3's own detailed player log (seeks, decoders, video size, dropped frames), tag "EventLogger". */
    private val playerLog = androidx.media3.exoplayer.util.EventLogger()
    private lateinit var playerView: PlayerView
    private val tileWidth by lazy { resources.getDimensionPixelSize(R.dimen.tile_width) }

    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) { // nothing picked, and nothing open: maybe an earlier edit is what's wanted
            relink = null; again = null
            if (uri == null && !sessions.isEmpty) tabs.selectedItemId = R.id.tab_sessions
            return@registerForActivityResult
        }
        // Keep read access across restarts, so snapshots of this video's artifacts can go back to it.
        keepAccess(u)
        val s = relink; relink = null
        open(u, s)
    }

    /** Ask Android to let Crops read [u] for good, and stay under the number of such permissions it allows. */
    private fun keepAccess(u: Uri) {
        runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onFailure { Log.w(TAG, "no lasting access to $u: $it") }
        Sessions.io.execute {
            val held = contentResolver.persistedUriPermissions
            if (held.size <= Access.MOST) return@execute
            val used = HashMap<String, Long>()
            sessions.list().forEach { used.merge(it.video, it.savedMs, ::maxOf) }
            Access.surplus(held.map { it.uri.toString() to it.persistedTime }, used, u.toString()).forEach {
                Log.i(TAG, "access to $it given up: ${held.size} held, ${if (it in used) "its project wasn't used for longest" else "no project uses it"}")
                runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(it), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
    }

    private val askToNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { Log.i(TAG, "notifications ${if (it) "allowed" else "refused: exports still run, without their progress in the shade"}") }

    /** Before an export or compression: keep it going when the app is minimized. False if one is still running, maybe from an earlier window. */
    private fun beginWork(title: String): Boolean {
        if (WorkService.title != null) { Toast.makeText(this, R.string.busy, Toast.LENGTH_SHORT).show(); return false }
        WorkService.start(applicationContext, title)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            askToNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        return true
    }

    /** [message] as a toast, or as a notification if nobody is looking. */
    private fun endWork(message: String) {
        val away = !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        Log.i(TAG, "background work: done, app ${if (away) "in the background" else "on screen"}")
        WorkService.finish(applicationContext, message, away)
        if (!away) Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onStop() {
        super.onStop()
        // The last moment Android promises: after this it may end the app without another word.
        keepSession("app minimized", wait = true)
        WorkService.title?.let { Log.i(TAG, "app minimized while working: $it") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logDevice()
        setContentView(R.layout.activity_main)
        frameLog = FrameLog(this)
        frameLog.set("tab", "crops")
        player = ExoPlayer.Builder(this).build()
        player.addAnalyticsListener(playerLog)
        playerView = findViewById(R.id.player)
        playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) frameLog.set("playback", "video") else { frameLog.clear("playback"); frameLog.flush() }
                if (!editing) return
                if (isPlaying) strip.postOnAnimation(followPlayback) else snapToFrame()
            }
            override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
                if (!editing) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK && !userScrubbing && !player.isPlaying) {
                    snapToFrame(); centerOn(currentFrame())
                }
                showPosition()
            }
            override fun onPlayerError(error: PlaybackException) = Log.e(TAG, "player: ${error.errorCodeName}", error).let {}
            override fun onRenderedFirstFrame() = Log.i(TAG, "player: first frame on screen, ${sinceOpen()}").let {}
        })
        strip = findViewById(R.id.timeline)
        clipsGroup = findViewById(R.id.clips)
        markButton = findViewById(R.id.mark)
        exportButton = findViewById(R.id.export)
        status = findViewById(R.id.status)
        progress = findViewById(R.id.progress)
        editor = findViewById(R.id.editor)
        library = findViewById(R.id.library)
        // Two columns: snapshots are big thumbnails side by side; every other row spans both.
        library.layoutManager = androidx.recyclerview.widget.GridLayoutManager(this, 2).apply {
            spanSizeLookup = object : androidx.recyclerview.widget.GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = if (rows.rows.getOrNull(position)?.image != null) 1 else 2
            }
        }
        library.adapter = rows
        contextName = findViewById(R.id.context_name)
        contextPath = findViewById(R.id.context_path)
        compressList = findViewById(R.id.compress_list)
        compressList.layoutManager = LinearLayoutManager(this)
        compressList.adapter = presets
        compressList.itemAnimator = null // FFmpeg's statistics line updates in place
        tabs = findViewById(R.id.tabs)
        tabs.itemIconTintList = null // the emoji keep their colours (the Expressive style re-applies a tint)
        tabs.setOnItemSelectedListener { showTab(it.itemId); true }

        setUpStrip()
        wheel = ZoomWheel(findViewById(R.id.zoom_wheel), Timeline.LEVELS.size) { zoomTo(it) }
        wheel.show(timeline.zoom)
        for (id in intArrayOf(R.id.zoom_wheel, R.id.studio_zoom)) findViewById<RecyclerView>(id).addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) frameLog.set("wheel", "turning")
                else if (state == RecyclerView.SCROLL_STATE_IDLE) {
                    val w = if (rv.id == R.id.zoom_wheel) wheel else studioWheel
                    Log.i(TAG, "zoom at %.2f, haptics so far %s".format(Locale.US, w.zoom, w.felt))
                    frameLog.clear("wheel"); frameLog.flush()
                }
            }
        })
        setUpStudio()
        findViewById<MaterialButton>(R.id.snapshot).apply { iconTint = null; setOnClickListener { snapshot() } }
        findViewById<View>(R.id.open).setOnClickListener { pick.launch(arrayOf("video/*")) }
        findViewById<View>(R.id.info).setOnClickListener { showInfo() }
        findViewById<View>(R.id.settings).setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        markButton.setOnClickListener { mark() }
        exportButton.setOnClickListener { if (tab == R.id.tab_studio) arrange() else export() }

        Log.i(TAG, "launch ${intent?.action} ${intent?.data}")
        val incoming = intent?.data ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        // Android ended the app in the background and the user came back to it: go on where they were.
        val left = savedInstanceState?.getString(SESSION)?.let(sessions::load)
        if (left != null) { Log.i(TAG, "session ${left.id}: Android had ended the app"); restoreSession(left) }
        else if (incoming != null) {
            if (intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) keepAccess(incoming)
            open(incoming)
        } else pick.launch(arrayOf("video/*"))
        refresh()
        Sessions.io.execute { // did the app end in the middle of an export?
            sessions.cutShort()?.let { s -> runOnUiThread {
                Log.w(TAG, "project ${s.id}: work on ${s.name} was cut short")
                if (tab != R.id.tab_sessions) tabs.getOrCreateBadge(R.id.tab_sessions)
                Toast.makeText(this, getString(R.string.cut_short, s.name), Toast.LENGTH_LONG).show()
            } }
        }
    }

    override fun onResume() {
        super.onResume()
        applyLaneStyle() // the lane's look may have changed in Settings
    }

    override fun onPause() {
        frameLog.flush() // frame timing so far, in case the app isn't coming back
        super.onPause()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        (sessionId ?: coming?.id)?.let { out.putString(SESSION, it) }
    }

    override fun onDestroy() {
        frameLog.stop()
        mixer.shutdown()
        mixRun++ // a mix still running throws its result away
        studioPlayer?.exo?.release()
        player.release()
        super.onDestroy()
    }

    // ---- open + probe -------------------------------------------------------------------------

    /** Open video [u], and once it is read put [saved]'s edit on it. */
    private fun open(u: Uri, saved: SavedSession? = null) {
        keepSession("another video opened")
        val run = ++openRun
        opening = true; coming = saved
        if (again?.first != saved?.id) again = null
        sessionId = null; sessionText = null; restoring = null; removed = null
        uri = u; probe = null; session = Session()
        resetStudio()
        presets.probe = null; timeline = Timeline(LongArray(0)); problem = null; thumbs = null; wave = null; loudness = null
        val fileName = runCatching { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } }.getOrNull() ?: u.lastPathSegment ?: "video"
        videoName = fileName
        baseName = fileName.substringBeforeLast('.') // MediaStore makes the final name file-system safe
        contextName.text = "🎬 $fileName"
        contextPath.visibility = View.GONE
        openedAt = now()
        Log.i(TAG, "open $u as '$baseName' (${contentResolver.getType(u)})")
        player.setMediaItem(MediaItem.fromUri(u))
        player.prepare()
        status.text = getString(R.string.probing)
        thread(name = "probe") {
            // A fresh input URL for each run: FFmpegKit's SAF ids are single-use.
            val p = runCatching {
                val streams = engine.ffprobe(Export.probeStreamsArgs(engine.input(this, u)))
                Log.i(TAG, "streams:\n$streams")
                Export.parseProbe(streams, engine.ffprobe(Export.probeFramesArgs(engine.input(this, u))))
            }.onFailure { Log.e(TAG, "probe", it) }.getOrNull()
            Log.i(TAG, (p?.run { "probe: ${pts.size} frames %.3f fps, short side $shortSide, $hwDecoder, audio=$hasAudio, rotation $rotation, %d..%d us".format(fps, pts.first(), pts.last()) +
                ", created ${creationUs?.let(Taken::iso) ?: "?"}${if (androidRecorder) " (camera stamp = stop; started ${Taken.start(this)?.let(Taken::iso)})" else ""} (UTC${utcOffsetMinutes?.let { "%+d min".format(it) } ?: " offset ?"})" +
                (origin?.let { o -> ", artifact: ${o.kind} of ${o.path ?: o.source}, clips ${o.clips.joinToString { "f${it.first}..f${it.last}" }}" } ?: "") } ?: "probe FAILED") + ", ${sinceOpen()}")
            val path = fullPath(u)
            p?.let { probes[u.toString()] = it }
            runOnUiThread {
                if (run != openRun) return@runOnUiThread
                contextPath.text = path ?: u.toString()
                contextPath.visibility = View.VISIBLE
                probe = p
                presets.probe = p
                timeline = Timeline(p?.pts ?: LongArray(0))
                // Tiny exact frames at half the tile's pixel size (even sizes for FFmpeg).
                thumbs = p?.let { Thumbs(engine, { engine.input(this, u) }, it, tileWidth / 4 * 2, strip.height.coerceAtLeast(2) / 4 * 2) {
                    runOnUiThread { if (thumbs != null) showNewThumbs() } } }
                if (p == null) problem = getString(R.string.failed_probe)
                strip.adapter?.notifyDataSetChanged()
                refresh()
                if (p != null) { centerOn(currentFrame()); strip.post { requestThumbs() } }
                applyLaneStyle()
                if (p != null && saved != null) resumeSession(saved, p)
                opening = false; coming = null
                keepSession("opened")
                again?.let { (id, job) -> again = null; if (id == sessionId) doJob(job) }
            }
        }
    }

    // ---- scrub strip --------------------------------------------------------------------------

    private fun setUpStrip() {
        strip.layoutManager = object : LinearLayoutManager(this, HORIZONTAL, false) {
            override fun measureChildWithMargins(child: View, widthUsed: Int, heightUsed: Int) { // the zoom sets the tiles' width
                child.layoutParams.width = tileWidth(getPosition(child))
                super.measureChildWithMargins(child, widthUsed, heightUsed)
            }
        }
        strip.adapter = TileAdapter()
        strip.itemAnimator = null // tiles are rebound as exact frames arrive; no cross-fades
        strip.addItemDecoration(lane) // under the marks
        strip.addItemDecoration(ruler)
        strip.addItemDecoration(Marks())
        // Half-width padding lets the first and last tiles reach the centre playhead.
        strip.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val pad = (r - l) / 2
            if (v.paddingLeft != pad) { v.setPadding(pad, 0, pad, 0); centerOn(currentFrame()) }
        }
        strip.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING && !userScrubbing) {
                    userScrubbing = true
                    frameLog.set("scrub", timeline.levelLabel())
                    scrubFrom = currentFrame(); scrubAt = now(); scrubSeeks = 0
                    player.pause()
                    player.removeAnalyticsListener(playerLog) // one summary line per scrub instead of every seek
                    player.isScrubbingModeEnabled = true // Media3's frame-by-frame scrubbing optimisations
                } else if (state == RecyclerView.SCROLL_STATE_IDLE && userScrubbing) {
                    userScrubbing = false
                    player.isScrubbingModeEnabled = false
                    frameUnderPlayhead()?.let { scrubTo(it); centerOn(it) }
                    player.addAnalyticsListener(playerLog)
                    Log.i(TAG, "scrub f$scrubFrom -> f${currentFrame()} in ${now() - scrubAt} ms, $scrubSeeks seeks")
                    frameLog.clear("scrub"); frameLog.flush()
                }
            }
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (userScrubbing) frameUnderPlayhead()?.let(::scrubTo)
                requestThumbs()
            }
        })
        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { pinchZoom(timeline.zoom, d.scaleFactor).let { zoomTo(it); wheel.follow(it) }; return true }
        })
        strip.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                pinch.onTouchEvent(e); return e.pointerCount > 1
            }
            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) { pinch.onTouchEvent(e) }
        })
    }

    internal fun currentFrame() = if (pts.isEmpty()) 0 else Export.frameAt(pts, player.currentPosition)

    /** The frame the centre playhead points at, from the strip's scroll position. */
    internal fun frameUnderPlayhead(): Int? {
        val cx = strip.width / 2f
        val child = strip.findChildViewUnder(cx, strip.height / 2f) ?: return null
        val tile = strip.getChildAdapterPosition(child).takeIf { it >= 0 } ?: return null
        return timeline.frameAt(tile, (cx - child.left) / child.width)
    }

    private fun scrubTo(frame: Int) {
        val target = Export.ms(pts, frame)
        if (target != player.currentPosition) { player.seekTo(target); scrubSeeks++ }
        showPosition()
    }

    /** Scroll the strip so [frame] sits under the playhead. */
    internal fun centerOn(frame: Int) {
        if (pts.isEmpty()) return
        val (tile, fraction) = timeline.positionOf(frame)
        (strip.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(tile, -(fraction * tilePx).roundToInt())
    }

    private val followPlayback = object : Runnable {
        override fun run() {
            if (!player.isPlaying || userScrubbing || !editing) return
            centerOn(currentFrame()); showPosition()
            strip.postOnAnimation(this)
        }
    }

    /** Park exactly on the frame on screen, so the frame you see is the frame you mark. */
    private fun snapToFrame() {
        if (pts.isEmpty() || !editing) return
        val target = Export.ms(pts, currentFrame())
        if (target != player.currentPosition) player.seekTo(target)
    }

    /** The strip's tile width at the current zoom, exact. Whole tiles differ by a pixel so that the strip stays exact. */
    private val tilePx get() = tileWidth * timeline.tileScale
    private fun tileWidth(i: Int) = Math.round((i + 1) * tilePx).toInt() - Math.round(i * tilePx).toInt()

    /** Screen x of the strip's position 0, from any tile on screen: position p is at this + p * [tilePx]. */
    private fun stripOrigin(rv: RecyclerView): Double? {
        val ref = rv.getChildAt(0) ?: return null
        val tile = rv.getChildAdapterPosition(ref).takeIf { it >= 0 } ?: return null
        return if (ref.width == 0 || timeline.tileCount == 0) null else ref.left - Math.round(tile * tilePx).toDouble()
    }

    /** The zoom after pinching by [factor] from [z]. */
    private fun pinchZoom(z: Float, factor: Float) = Export.frameUs(pts).let { Timeline.zoomFor(Timeline.tileUs(z, it) / factor, it) }

    /** Zoom the strip, a little on every frame while the ring turns. New tiles are only needed when the level changes. */
    internal fun zoomTo(z: Float) {
        if (pts.isEmpty()) { timeline.zoomTo(z); return }
        val f = currentFrame()
        val from = timeline.level
        if (timeline.zoomTo(z)) {
            Log.i(TAG, "zoom ${if (timeline.level > from) "in" else "out"}: 1 tile = ${timeline.levelLabel()} at f$f")
            strip.adapter?.notifyDataSetChanged()
            strip.post { requestThumbs() }
            showPosition()
        }
        centerOn(f)
    }

    // ---- audio lane ---------------------------------------------------------------------------

    /** The audio lane's look, chosen in Settings: [LANE_EVENTS] (default), [LANE_AREA] (loudness area), [LANE_BARS] or [LANE_LINE] (peak level). */
    internal fun laneStyle() = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getString(LANE_KEY, LANE_DEFAULT)!!

    private var laneLoading = mutableSetOf<String>()

    /** Load what the chosen lane needs (once per video, off the UI thread), then redraw the strip. */
    internal fun applyLaneStyle() {
        val u = uri ?: return
        if (probe?.hasAudio != true) return
        strip.invalidate()
        studioTimeline.plainLoudness = laneStyle() == LANE_AREA
        loadLane(u, if (laneStyle().let { it == LANE_AREA || it == LANE_EVENTS }) "loudness" else "peaks") // bars and line both draw the peaks
    }

    private fun loadLane(u: Uri, data: String) {
        if ((data == "peaks" && wave != null) || (data == "loudness" && loudness != null) || !laneLoading.add(data)) return
        thread(name = "lane-$data") {
            val started = now()
            if (data == "peaks") {
                // FFmpeg decodes the audio to PCM straight into memory; the peaks of every millisecond are kept.
                var w: Wave? = null
                val ok = engine.stream(Export.waveArgs(engine.input(this, u))) { w = Wave.read(it) }
                Log.i(TAG, "lane peaks: ${w?.lengthMs ?: 0} ms of audio in ${now() - started} ms" + if (!ok) " (FFmpeg failed)" else "")
                runOnUiThread { laneLoading.remove(data); if (uri == u && w != null) { wave = w; strip.invalidate() } }
            } else {
                // FFmpeg's EBU R128 meter: momentary loudness every 100 ms, as text through memory.
                var l: Loudness? = null
                val ok = engine.stream(Export.loudnessArgs(engine.input(this, u))) { l = Loudness.parse(it.bufferedReader().readText()) }
                val meter = now() - started
                l?.events // the events lane's baseline and scaling, here rather than on the UI thread
                Log.i(TAG, "lane loudness: ${l?.ms?.size ?: 0} points in $meter ms, events in ${now() - started - meter} ms" + if (!ok) " (FFmpeg failed)" else "")
                runOnUiThread { laneLoading.remove(data); if (uri == u && l != null) { loudness = l; strip.invalidate(); studioTimeline.loudness = l } }
            }
        }
    }

    /**
     * The audio lane along the bottom of the strip: a filled loudness area, mirrored bars of peak level,
     * or a pencil line of peak level. Every point is pinned to a moment of the video (a fixed time grid per zoom level, or the
     * meter's own 100 ms points), and only its x moves while scrolling, so the line slides with the
     * thumbnails without changing shape.
     */
    internal inner class AudioLane : RecyclerView.ItemDecoration() {
        private val d = resources.displayMetrics.density
        private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE; strokeWidth = 2 * d; color = 0xFFFFFFFF.toInt()
            strokeJoin = android.graphics.Paint.Join.ROUND; strokeCap = android.graphics.Paint.Cap.ROUND
            pathEffect = android.graphics.CornerPathEffect(6 * d) // pencil-smooth corners
        }
        private val areaLine = android.graphics.Paint(line).apply { strokeWidth = 1.5f * d; color = AMBER }
        private val areaFill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL; color = (AMBER and 0x00FFFFFF) or 0x70000000
            pathEffect = android.graphics.CornerPathEffect(6 * d)
        }
        private val scrim = android.graphics.Paint().apply { color = 0x5A000000 }
        private val bar = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xF0FFFFFF.toInt(); strokeWidth = 1.5f * d }
        private var bars = FloatArray(0)
        private val path = android.graphics.Path()
        private val fill = android.graphics.Path()
        /** The last drawing as (video ms, y) pairs, so tests can check it is pinned to time. */
        internal val drawn = ArrayList<Pair<Double, Float>>()

        override fun onDrawOver(c: android.graphics.Canvas, rv: RecyclerView, state: RecyclerView.State) {
            drawn.clear()
            val x0 = stripOrigin(rv) ?: return
            val tilePx = tilePx
            val top = rv.height * 0.5f; val bottom = rv.height * 0.8f // above the time labels
            val eventsTop = rv.height * 0.3f // events are mostly ground, so their spikes may reach higher
            fun xOf(ms: Double) = (x0 + timeline.posAtMs(ms) * tilePx).toFloat()
            fun msAtX(x: Float): Double {
                val pos = ((x - x0) / tilePx).coerceIn(0.0, timeline.tileCount - 0.001)
                return timeline.msAt(pos.toInt(), (pos - pos.toInt()).toFloat())
            }
            val t0 = msAtX(0f); val t1 = msAtX(rv.width.toFloat())
            val points = ArrayList<Pair<Double, Float>>()
            val style = laneStyle()
            val events = style == LANE_EVENTS
            val area = style == LANE_AREA || events
            if (style == LANE_BARS) { drawBars(c, rv, ::xOf, t0, t1, top, bottom); return }
            if (!area) {
                val w = wave ?: return
                // A time grid fixed per zoom level (~2 dp apart), so each point always measures the same audio.
                val step = gridStep(2 * d)
                val i0 = kotlin.math.floor(t0 / step).toLong() - 4; val i1 = kotlin.math.ceil(t1 / step).toLong() + 4
                val raw = (i0..i1).map { i -> if (i < 0 || i * step >= w.lengthMs) 0f else w.peak(i * step, (i + 1) * step).toFloat() / w.loudest }
                for (k in 2 until raw.size - 2) { // a light 5-point average: a pencil line, not a seismograph
                    val v = (raw[k - 2] + raw[k - 1] + raw[k] + raw[k + 1] + raw[k + 2]) / 5
                    val ms = (i0 + k) * step + step / 2
                    if (ms in 0.0..w.lengthMs.toDouble()) points += ms to bottom - v.coerceIn(0f, 1f) * (bottom - top)
                }
            } else {
                val l = loudness ?: return
                val lo = Loudness.FLOOR
                var lastX = Float.NEGATIVE_INFINITY
                for (i in l.ms.indices) {
                    val ms = l.ms[i]
                    if (ms < t0 - 400 || ms > t1 + 400) continue
                    val v = if (events) l.events[i] else ((l.lufs[i] - lo) / (l.loudest - lo)).coerceIn(0f, 1f)
                    val y = bottom - v * (bottom - (if (events) eventsTop else top))
                    val x = xOf(ms)
                    if (x - lastX < 1f && points.isNotEmpty()) { if (y < points.last().second) points[points.size - 1] = points.last().first to y; continue }
                    points += ms to y; lastX = x
                }
            }
            if (points.size < 2) return
            path.rewind()
            points.forEachIndexed { k, (ms, y) -> if (k == 0) path.moveTo(xOf(ms), y) else path.lineTo(xOf(ms), y) }
            if (area) {
                fill.rewind(); fill.addPath(path)
                fill.lineTo(xOf(points.last().first), bottom); fill.lineTo(xOf(points.first().first), bottom); fill.close()
                c.drawPath(fill, areaFill); c.drawPath(path, areaLine)
            } else {
                c.drawRect(maxOf(0f, xOf(0.0)), top - 2 * d, minOf(rv.width.toFloat(), xOf(wave!!.lengthMs.toDouble())), bottom + 2 * d, scrim)
                c.drawPath(path, line)
            }
            drawn += points
        }

        /** Milliseconds per [px] at this zoom level: the same at every scroll position, so a grid of it stays put. */
        private fun gridStep(px: Float): Double {
            val msPerTile = if (timeline.perFrame) Export.frameUs(this@MainActivity.pts) / 1000.0 else timeline.stepMs.toDouble()
            return maxOf(1.0, px * msPerTile / tilePx)
        }

        /** Mirrored bars, one per 3 dp of a fixed time grid: the classic waveform look, pinned like the line. */
        private fun drawBars(c: android.graphics.Canvas, rv: RecyclerView, xOf: (Double) -> Float, t0: Double, t1: Double, top: Float, bottom: Float) {
            val w = wave ?: return
            val step = gridStep(3 * d)
            val mid = (top + bottom) / 2; val half = (bottom - top) / 2
            c.drawRect(maxOf(0f, xOf(0.0)), top, minOf(rv.width.toFloat(), xOf(w.lengthMs.toDouble())), bottom, scrim)
            val i0 = maxOf(0L, kotlin.math.floor(t0 / step).toLong() - 1); val i1 = kotlin.math.ceil(t1 / step).toLong() + 1
            val count = (i1 - i0 + 1).toInt()
            if (bars.size < count * 4) bars = FloatArray(count * 4)
            var n = 0
            for (i in i0..i1) {
                val ms = i * step
                if (ms >= w.lengthMs) break
                val h = maxOf(0.5f, w.peak(ms, ms + step).toFloat() / w.loudest * half)
                val x = xOf(ms + step / 2)
                bars[n++] = x; bars[n++] = mid - h; bars[n++] = x; bars[n++] = mid + h
                drawn += (ms + step / 2) to mid - h
            }
            c.drawLines(bars, 0, n, bar)
        }
    }

    // ---- file info ------------------------------------------------------------------------------

    /** (i): full path, size and everything ffprobe reports for the video on screen (source or export). */
    private fun showInfo() {
        val u = uri ?: return
        thread(name = "info") {
            val rows = mutableListOf<Pair<String, String>>()
            rows += getString(R.string.path) to (fullPath(u) ?: u.toString())
            runCatching { contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null } }
                .getOrNull()?.let { rows += getString(R.string.file_size) to android.text.format.Formatter.formatFileSize(this, it) + " ($it bytes)" }
            runCatching { rows += Export.info(engine.ffprobe(Export.infoArgs(engine.input(this, u)))) }.onFailure { Log.e(TAG, "info", it) }
            val text = rows.joinToString("\n\n") { (k, v) -> "$k\n$v" }
            Log.i(TAG, "info: ${rows.size} rows for $u")
            runOnUiThread {
                lastInfo = text
                val name = displayName(u) ?: u.lastPathSegment ?: ""
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this).setTitle(name).setMessage(text)
                    .setPositiveButton(R.string.close, null)
                    .setNeutralButton(R.string.copy) { _, _ -> Library.copy(this, name, "$name\n\n$text") }
                    .show().findViewById<TextView>(android.R.id.message)?.apply { setTextIsSelectable(true); fontFeatureSettings = "tnum" }
            }
        }
    }

    /** The file's real path where Android tells it: MediaStore's DATA, external-storage document ids, file:// URIs. */
    private fun fullPath(u: Uri): String? = runCatching {
        when {
            u.scheme == "file" -> u.path
            android.provider.DocumentsContract.isDocumentUri(this, u) && u.authority == "com.android.externalstorage.documents" ->
                android.provider.DocumentsContract.getDocumentId(u).split(':', limit = 2).let { (vol, rel) ->
                    (if (vol == "primary") "/storage/emulated/0/" else "/storage/$vol/") + rel }
            else -> {
                val media = if (android.provider.DocumentsContract.isDocumentUri(this, u)) MediaStore.getMediaUri(this, u) else u
                contentResolver.query(media!!, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
            }
        }
    }.onFailure { Log.w(TAG, "path of $u: $it") }.getOrNull()

    // ---- marks + clips ------------------------------------------------------------------------

    internal fun mark() {
        if (pts.isEmpty()) return
        val f = currentFrame()
        // A felt click: a light tick for IN, a firmer confirm when OUT closes a clip.
        markButton.performHapticFeedback(if (session.pendingIn == null) android.view.HapticFeedbackConstants.CLOCK_TICK else android.view.HapticFeedbackConstants.CONFIRM)
        Log.i(TAG, session.mark(f)?.let { "OUT f$f: clip #${it.id} f${it.a}..f${it.b} (${it.b - it.a + 1} frames)" } ?: "IN f$f")
        val lasts = (if (f < pts.lastIndex) pts[f + 1] - pts[f] else 0) / 1000
        if (lasts > 3 * Export.frameUs(pts) / 1000) Log.i(TAG, "f$f stands still for $lasts ms in the original (the camera paused there)")
        refresh()
    }

    private fun refresh() {
        markButton.text = session.pendingIn?.let { getString(R.string.set_out, it) } ?: getString(R.string.set_in)
        markButton.isEnabled = pts.isNotEmpty()
        clipsGroup.removeAllViews()
        for (c in session.clips) clipsGroup.addView(Chip(this).apply {
            val n = session.pickNumber(c.id)
            text = getString(R.string.clip_chip, n?.let { "${badge(it)} " } ?: "", c.id,
                fmt(Export.ms(pts, c.a)), fmt(Export.ms(pts, c.b)), c.b - c.a + 1)
            chipIcon = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Studio.color(c.id)) }
            chipIconSize = 14 * resources.displayMetrics.density
            iconStartPadding = 6 * resources.displayMetrics.density
            isCheckable = true
            isChecked = c.id in session.selection
            fontFeatureSettings = "tnum" // timecodes in fixed-width digits, so they don't jitter
            setChipBackgroundColorResource(R.color.chip_background) // selected = green
            setTextColor(getColorStateList(R.color.chip_text))
            checkedIconTint = getColorStateList(R.color.chip_text)
            closeIconTint = getColorStateList(R.color.chip_text)
            isCloseIconVisible = true
            setOnClickListener { session.tap(c.id)?.let { centerOnClip(it) }; logSelection("tap #${c.id}"); refresh() }
            setOnLongClickListener { session.longPress(c.id); logSelection("long-press #${c.id}"); refresh(); true }
            setOnCloseIconClickListener { session.remove(c.id); logSelection("remove #${c.id}"); refresh() }
        })
        val selected = session.selection.size
        exportButton.isEnabled = selected > 0 && !exporting && compressing == null
        exportButton.text = if (selected > 1) getString(R.string.export_n, selected) else getString(R.string.export)
        studioExport.isEnabled = !exporting && compressing == null
        if (tab == R.id.tab_studio) { // the same editor, but its clips go to the timeline instead of a file
            exportButton.isEnabled = session.clips.isNotEmpty()
            exportButton.text = if (session.clips.isEmpty()) getString(R.string.next) else getString(R.string.next_n, studioClips().size)
        }
        strip.invalidateItemDecorations() // marks are drawn over the tiles; the tiles themselves don't change
        showPosition()
        keepSession("edited")
    }

    private fun logSelection(what: String) =
        Log.i(TAG, "$what: selected ${session.selection.joinToString { "#$it" }}${if (session.multi) " (multi, in pick order)" else ""}")

    private fun centerOnClip(c: Session.Clip) { player.seekTo(Export.ms(pts, c.a)) }

    private fun showPosition() {
        if (exporting || !editing) return
        status.text = when {
            problem != null -> problem
            uri == null -> getString(R.string.hint_open)
            pts.isEmpty() -> getString(R.string.probing)
            else -> currentFrame().let { f ->
                getString(R.string.position, f, pts.lastIndex, fmt(Export.ms(pts, f)), timeline.levelLabel())
            }
        }
    }

    // ---- export ---------------------------------------------------------------------------------

    /** Export: the picked clips, joined in pick order. */
    internal fun export() {
        val chosen = session.selectedClips().takeIf { it.isNotEmpty() } ?: return
        doJob(newJob(SavedSession.EXPORT, clips = chosen))
    }

    /** A new piece of work, with a copy of what it is about. */
    private fun newJob(what: String, preset: String? = null, clips: List<Session.Clip> = emptyList(), rows: List<Studio.Block> = emptyList()) =
        SavedSession.Job(newId(), System.currentTimeMillis(), preset, clips, rows, listOf(SavedSession.Stage(what)))

    /** Do [job] on the open video: a new one, or one of its project's that didn't end well. */
    private fun doJob(job: SavedSession.Job) = when {
        job.stages.first().what == SavedSession.COMPRESS -> compress(job)
        job.rows.isNotEmpty() -> exportStudio(job)
        else -> exportClips(job)
    }

    /** Write down in its project that [job] is under way. Returns the project: another one may be open by the time it ends. */
    private fun jobBegan(job: SavedSession.Job): String? {
        if (sessionId == null) { removed = null; keepSession("something is made of it") }
        val id = sessionId ?: return null
        Sessions.live = job.id
        Sessions.io.execute { runCatching { sessions.began(id, job) }.onFailure { Log.e(TAG, "project $id: job not written down", it) } }
        return id
    }

    private fun jobEnded(project: String?, job: SavedSession.Job, stage: SavedSession.Stage) {
        Log.i(TAG, "project $project: ${stage.what} ${stage.state}${stage.file?.let { " $it" } ?: ""}")
        if (project == null) { Sessions.live = null; return }
        Sessions.io.execute { runCatching { sessions.ended(project, job.with(stage)) }.onFailure { Sessions.live = null; Log.e(TAG, "project $project: result not written down", it) } }
    }

    private fun exportClips(job: SavedSession.Job) {
        val src = uri ?: return
        val p = probe ?: return
        val chosen = job.clips
        val name = Export.fileName(baseName, stamp(), chosen.map { it.id })
        Log.i(TAG, "export ${chosen.joinToString { "#${it.id} f${it.a}..f${it.b}" }} as $name")
        val clips = chosen.map { it.frames }
        // When it was filmed (one clip: the original's time + where the clip starts) and what it was cut from.
        val taken = Taken.ofExport(p, clips)
        runExport(job, "crops", name, if (chosen.size > 1) "join ${chosen.size}" else "1 clip", clips.sumOf { Export.window(p.pts, it.first, it.last).second / 1000 }, taken) { hw, scratch ->
            Export.exportJob({ engine.input(this, src) }, p, clips, hw, scratch, Export.metadataArgs(taken, Origin.of(Origin.EXPORT, src.toString(), fullPath(src), p, clips)))
        }
    }

    /** Studio's timeline, as it is now, into one new video in Download/crops/studio. Editing can go on meanwhile. */
    internal fun exportStudio() {
        val now = studio?.takeIf { it.blocks.isNotEmpty() && it.length > 0 } ?: return
        doJob(newJob(SavedSession.EXPORT, rows = now.blocks))
    }

    private fun exportStudio(job: SavedSession.Job) {
        val src = uri ?: return
        val p = probe ?: return
        val now = Studio(p.pts, job.rows, true)
        studioPlayer?.exo?.pause() // the phone's decoders are for the export
        val name = Export.studioName(baseName, stamp())
        val shots = now.shots()
        Log.i(TAG, "studio export: ${now.length / 1000} ms, ${shots.size} shots as $name: " +
            shots.joinToString { (it.frames?.let { f -> "f${f.first}..f${f.last}" } ?: "black") + " at ${it.from / 1000} ms" })
        // With no black in it, every frame is one of the source's: dates and snapshots can then go back to the original.
        val clips = shots.map { it.frames ?: IntRange.EMPTY }.takeIf { it.none(IntRange::isEmpty) }
        val taken = if (clips != null) Taken.ofExport(p, clips) else p.creationUs
        val meta = Export.metadataArgs(taken, clips?.let { Origin.of(Origin.STUDIO, src.toString(), fullPath(src), p, it) })
        runExport(job, STUDIO_FOLDER, name, "studio, ${shots.size} shots", now.length / 1000, taken) { hw, scratch -> now.exportJob({ engine.input(this, src) }, p, hw, scratch, meta) }
    }

    /** Run the [commands] of a [job] (for hardware or not, in a scratch folder) and save their result as [name] in Download/[folder]. */
    private fun runExport(job: SavedSession.Job, folder: String, name: String, what: String, ms: Long, taken: Long?, commands: (Boolean, String) -> Export.Job) {
        if (exporting || compressing != null || !beginWork(getString(R.string.exporting, name))) return
        val totalMs = ms.coerceAtLeast(1)
        val stage = SavedSession.Stage(SavedSession.EXPORT, SavedSession.State.RUNNING)
        val project = jobBegan(job.with(stage))
        problem = null
        exporting = true
        frameLog.set("export", what)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        progress.visibility = View.VISIBLE
        progress.setProgressCompat(0, false)
        status.text = getString(R.string.exporting, name)
        refresh()
        thread(name = "export") {
            val started = System.currentTimeMillis()
            // FFmpeg only writes into the app's private cache; the result is then saved as a new download.
            val scratch = File(cacheDir, "export").apply { deleteRecursively(); mkdirs() }
            Log.i(TAG, "export: creation time ${taken?.let(Taken::iso) ?: "unknown (the source has none)"}")
            var bytes = 0L; var error: String? = null
            val saved = runCatching {
                // MediaCodec hardware first; if the device refuses, the same job in software (libx264).
                val result = listOf(true, false).firstNotNullOfOrNull { hw ->
                    Log.i(TAG, "export: trying ${if (hw) "MediaCodec hardware" else "libx264 software"}")
                    val j = commands(hw, scratch.path)
                    j.texts.forEach { (path, text) -> File(path).writeText(text) }
                    File(j.result).takeIf {
                        j.commands.indices.all { i ->
                            timed("export: run ${i + 1} of ${j.commands.size}") {
                                engine.ffmpeg(j.commands[i]) { at -> ((j.startsMs[i] + at) * 100 / totalMs).toInt().coerceIn(0, 100).let { runOnUiThread { progress.setProgressCompat(it, true); WorkService.progress(applicationContext, it) } } }
                            }
                        }
                    }
                }
                if (result == null) error = engine.failure()
                result?.let { r -> bytes = r.length(); timed("export: copy ${r.length()} bytes to Download/$folder") { saveToDownloads(folder, name, "video/mp4", taken) { java.nio.file.Files.copy(r.toPath(), it) } } }
            }.onFailure { Log.e(TAG, "export", it); error = "$it" }.getOrNull()
            scratch.deleteRecursively()
            jobEnded(project, job, if (saved != null) stage.copy(state = SavedSession.State.SAVED, file = saved.toString(), name = displayName(saved) ?: name, bytes = bytes)
                else stage.copy(state = SavedSession.State.FAILED, error = error))
            val secs = (System.currentTimeMillis() - started) / 1000.0
            Log.i(TAG, "export ${if (saved != null) "saved $saved" else "FAILED"} after $secs s, %.1fx real time".format(Locale.US, totalMs / 1000.0 / secs.coerceAtLeast(0.001)))
            runOnUiThread {
                exporting = false
                frameLog.clear("export"); frameLog.flush()
                lastExport = saved
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                progress.visibility = View.GONE
                refresh()
                showStudioPosition()
                val msg = if (saved != null) getString(R.string.saved, "Download/$folder/${displayName(saved)}", secs) else getString(R.string.failed)
                problem = msg.takeIf { saved == null }
                if (tab == R.id.tab_crops || tab == R.id.tab_studio) status.text = msg
                endWork(msg)
                if (saved != null) newArtifact()
                if (tab == R.id.tab_sessions) showSessions()
            }
        }
    }

    /**
     * Save [file] as a NEW item in Download/[folder] through MediaStore. The OS only ever creates here:
     * insert() always makes a new entry, and if the name is taken MediaStore picks "name (1).mp4". The app
     * holds no storage permission, so it cannot modify or delete anything it did not create.
     */
    private fun saveToDownloads(folder: String, name: String, mime: String, takenUs: Long? = null, write: (OutputStream) -> Unit): Uri {
        val item = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValuesOf(
            MediaStore.Downloads.RELATIVE_PATH to "${Environment.DIRECTORY_DOWNLOADS}/$folder",
            MediaStore.Downloads.DISPLAY_NAME to name,
            MediaStore.Downloads.MIME_TYPE to mime,
        ).apply { takenUs?.let { put(MediaStore.MediaColumns.DATE_TAKEN, Math.floorDiv(it, 1000L)) } }) // Gallery's "date taken"
            ?: error("MediaStore refused $name")
        contentResolver.openOutputStream(item)!!.use(write)
        return item
    }

    // ---- log ----------------------------------------------------------------------------------------

    /** What a bug report needs: device, Android, FFmpeg build and the phone's H.264/HEVC codecs. */
    private fun logDevice() = runCatching {
        Log.i(TAG, "Crops ${packageManager.getPackageInfo(packageName, 0).versionName} on ${Build.MANUFACTURER} ${Build.MODEL} " +
            "(${Build.DEVICE}, SoC ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}), Android ${Build.VERSION.RELEASE} / SDK ${Build.VERSION.SDK_INT}, ${engine.version()}")
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { c -> c.supportedTypes.any { it == "video/avc" || it == "video/hevc" } }
            .forEach { Log.i(TAG, "codec ${if (it.isEncoder) "encoder" else "decoder"} ${it.name} ${it.supportedTypes.joinToString()} hw=${it.isHardwareAccelerated}, up to ${it.supportedTypes.maxOf { t -> it.getCapabilitiesForType(t).maxSupportedInstances }} at once") }
    }.onFailure { Log.e(TAG, "device info", it) }

    // ---- tabs: Crops / Studio / Compress / Artifacts / Sessions / Logs ------------------------------------------------------

    internal fun showTab(id: Int) {
        if (id == tab) return
        Log.i(TAG, "tab ${tabName(tab)} -> ${tabName(id)}")
        frameLog.flush(); frameLog.set("tab", tabName(id))
        player.pause()
        tab = id
        showStudioStep() // the editor, or Studio's timeline in its place
        library.visibility = if (id == R.id.tab_artifacts || id == R.id.tab_sessions || id == R.id.tab_logs) View.VISIBLE else View.GONE
        compressList.visibility = if (id == R.id.tab_compress) View.VISIBLE else View.GONE
        // The lists scroll inside the editor's space (it stays laid out, invisible), so the player keeps its size.
        if (id != R.id.tab_crops && editor.height > 0) for (l in listOf(compressList, library, studioPanel)) l.layoutParams = l.layoutParams.apply { height = editor.height }
        when (id) {
            R.id.tab_crops -> refresh()
            R.id.tab_studio -> if (arranging) showStudioPosition() else refresh()
            R.id.tab_compress -> showCompress()
            R.id.tab_artifacts -> { tabs.removeBadge(R.id.tab_artifacts); showArtifacts() }
            R.id.tab_sessions -> { tabs.removeBadge(R.id.tab_sessions); rows.rows = emptyList(); showSessions() }
            R.id.tab_logs -> showLogs()
        }
    }

    private fun tabName(id: Int) = when (id) { R.id.tab_studio -> "studio"; R.id.tab_compress -> "compress"; R.id.tab_artifacts -> "artifacts"; R.id.tab_sessions -> "sessions"; R.id.tab_logs -> "logs"; else -> "crops" }

    /** A new file in Artifacts: refresh it if it's on screen, else a badge on its tab. */
    private fun newArtifact() {
        if (tab == R.id.tab_artifacts) showArtifacts()
        else tabs.getOrCreateBadge(R.id.tab_artifacts).let { it.number = it.number + 1 }
    }

    /**
     * Artifacts: everything Crops made, newest first in sections: crops (exports, Download/crops), Studio videos, compressed
     * videos and snapshots (big thumbnails). Tapping a video makes it THE video the app works on; snapshots are images,
     * so they are only shown.
     */
    internal fun showArtifacts() {
        fun list(folder: String) = runCatching { Library.files(this, folder) }.onFailure { Log.e(TAG, "list $folder", it) }.getOrDefault(emptyList())
        val crops = list("crops")
        val studios = list(STUDIO_FOLDER)
        val compressed = list(Compress.FOLDER)
        val snapshots = list(SNAPSHOTS)
        fun videos(title: String, files: List<Library.Item>, empty: String, emptyDetails: String) =
            listOf(Library.Row(title, "", header = true)) +
                files.map { f -> Library.Row(f.name, Library.details(this, f), video = f.uri, key = f.uri) { openArtifact(f) } }
                    .ifEmpty { listOf(Library.Row(empty, emptyDetails)) }
        rows.rows = videos(getString(R.string.crops_section, crops.size), crops, getString(R.string.no_exports), getString(R.string.no_exports_details)) +
            (if (studios.isEmpty()) emptyList() else videos(getString(R.string.studio_section, studios.size), studios, "", "")) +
            videos(getString(R.string.compressed_section, compressed.size), compressed, getString(R.string.no_compressed), getString(R.string.no_compressed_artifacts)) +
            listOf(Library.Row(getString(R.string.snapshots_section, snapshots.size), "", header = true)) +
            snapshots.map { f -> Library.Row(f.name, Library.details(this, f), image = f.uri, key = f.uri) }
                .ifEmpty { listOf(Library.Row(getString(R.string.no_snapshots), getString(R.string.no_snapshots_details))) }
        rows.active = uri // the video the app is working on stays highlighted
        status.text = getString(R.string.artifacts_hint)
        Log.i(TAG, "artifacts: ${crops.size} crops, ${studios.size} from Studio, ${compressed.size} compressed, ${snapshots.size} snapshots")
    }

    /** Work on an artifact: the whole app switches to it (Crops tab, new strip, its own marks), like opening it. */
    internal fun openArtifact(f: Library.Item) {
        if (exporting || compressing != null) { Toast.makeText(this, R.string.busy, Toast.LENGTH_SHORT).show(); return }
        Log.i(TAG, "artifacts: open ${f.name}")
        tabs.selectedItemId = R.id.tab_crops
        open(f.uri)
        Toast.makeText(this, getString(R.string.opened_artifact, f.name), Toast.LENGTH_SHORT).show()
    }

    /** Logs: this run's live log, a button to save it as a file, and every saved log; tap copies. */
    internal fun showLogs() {
        val files = runCatching { Library.files(this, "crops/logs") }.onFailure { Log.e(TAG, "logs", it) }.getOrDefault(emptyList())
        rows.active = null
        rows.rows = listOf(
            Library.Row(getString(R.string.live_log), getString(R.string.live_log_details)) { copyLog(getString(R.string.live_log)) { liveLog() } },
            Library.Row(getString(R.string.save_log), getString(R.string.save_log_details)) { saveLog() },
        ) + files.map { f -> Library.Row(f.name, Library.details(this, f)) { copyLog(f.name) { contentResolver.openInputStream(f.uri)!!.bufferedReader().use { it.readText() } } } }
        status.text = getString(R.string.logs_hint)
    }

    /** Read off the main thread, then copy. Android 13+ confirms clipboard copies itself; the status line says what was copied. */
    private fun copyLog(name: String, read: () -> String) = thread(name = "copy-log") {
        val text = runCatching(read).onFailure { Log.e(TAG, "read log $name", it) }.getOrNull() ?: return@thread
        runOnUiThread {
            val cut = Library.copy(this, name, text)
            Log.i(TAG, "logs: copied $name, ${text.length} characters" + if (cut > 0) ", $cut left out" else "")
            status.text = getString(R.string.copied, name, android.text.format.Formatter.formatShortFileSize(this, text.length.toLong()))
        }
    }

    /** This run's log as a new file in Download/crops/logs. */
    private fun saveLog() = thread(name = "save-log") {
        runCatching {
            val text = liveLog()
            val name = "crops_${stamp()}.log"
            saveToDownloads("crops/logs", name, "text/plain") { it.write(text.toByteArray()) }
            Log.i(TAG, "logs: saved $name, ${text.length} characters")
            runOnUiThread { if (tab == R.id.tab_logs) { showLogs(); status.text = getString(R.string.log_saved, name) } }
        }.onFailure { Log.e(TAG, "save log", it) }
    }

    private fun displayName(item: Uri) =
        contentResolver.query(item, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    // ---- sessions ---------------------------------------------------------------------------------------

    internal val sessions by lazy { Sessions(File(filesDir, "sessions")) }
    /** The open project, from the moment its video is read; and its last saved text, so that nothing is written twice. */
    internal var sessionId: String? = null
        private set
    private var sessionText: String? = null
    private var videoName = ""
    /** A restored timeline's white line and zoom, until its first showing. */
    private var restoring: SavedSession.Edit? = null
    /** The session waiting for its video to be picked again. */
    private var relink: SavedSession? = null

    /** A video is being read, maybe for project [coming]: until that is done there is nothing to save. */
    private var opening = false
    private var openRun = 0
    private var coming: SavedSession? = null
    /** Work to try again once its project is open: the project's id and the job. */
    private var again: Pair<String, SavedSession.Job>? = null

    /** What was marked and arranged when the open project was removed: only a change to it starts a new one. */
    private var removed: Any? = null
    private fun work() = listOf(session.clips.toList(), session.pendingIn, studio?.blocks)

    /** The project as it is now, or null while there is none. */
    private fun sessionNow(): SavedSession? {
        val u = uri ?: return null; val p = probe ?: return null
        if (opening || (sessionId == null && work() == removed)) return null
        val id = sessionId ?: newId().also { sessionId = it }
        return SavedSession(id, 0, u.toString(), videoName, contextPath.text.toString(), p.pts.size, p.pts.last(),
            session.clips.toList(), session.selection.toList(), session.multi, session.pendingIn, session.nextId,
            currentFrame(), timeline.zoom, tab == R.id.tab_studio,
            studio?.let { s -> restoring?.copy(rows = s.blocks) ?: SavedSession.Edit(s.blocks, s.edited, studioTimeline.position, studioZoom, arranging) })
    }

    private fun newId() = stamp() + "-" + java.util.UUID.randomUUID().toString().take(4)

    /** Write the open project to its file if it changed: after every edit, and when the app leaves the screen ([wait]: before going on). */
    private fun keepSession(why: String, wait: Boolean = false) {
        val s = sessionNow() ?: return
        val text = s.encode()
        if (text != sessionText) {
            sessionText = text
            Sessions.io.execute {
                runCatching { val t = now(); val n = sessions.save(s.copy(savedMs = System.currentTimeMillis())); Log.i(TAG, "session ${s.id} saved ($why): ${s.clips.size} clips, $n bytes in ${now() - t} ms") }
                    .onFailure { Log.e(TAG, "session ${s.id} not saved", it) }
            }
        }
        if (wait) runCatching { Sessions.io.submit {}.get(2, java.util.concurrent.TimeUnit.SECONDS) }
    }

    /** Projects: every video opened, last used first. Tap goes on with it, hold removes it; under it, its last work if that didn't end well. */
    internal fun showSessions() {
        status.text = getString(R.string.sessions_hint)
        Sessions.io.execute { // after everything still being written
            val t = now()
            val all = runCatching { sessions.all() }.onFailure { Log.e(TAG, "projects", it) }.getOrNull() ?: return@execute
            Log.i(TAG, "projects: ${all.sessions.size}, ${all.unreadable.size} unreadable, read in ${now() - t} ms")
            all.unreadable.forEach { Log.w(TAG, "project ${it.id} can't be read: ${it.why}") }
            runOnUiThread { if (tab == R.id.tab_sessions) listSessions(all) }
        }
    }

    private fun listSessions(all: Sessions.All) {
        fun key(id: String) = Uri.parse("session:$id")
        rows.rows = all.unreadable.map { u ->
            Library.Row(getString(R.string.project_unreadable), getString(R.string.project_unreadable_details, "${u.id}.json", date(u.savedMs)), key = key(u.id), onHold = { removeSession(u.id, u.id) })
        } + all.sessions.flatMap { s ->
            val made = s.jobs.sumOf { j -> j.stages.count { it.state == SavedSession.State.SAVED } }
            val what = listOfNotNull(if (s.clips.isEmpty()) getString(R.string.session_uncut) else resources.getQuantityString(R.plurals.session_clips, s.clips.size, s.clips.size),
                getString(R.string.session_timeline).takeIf { s.studio != null }, getString(R.string.session_made, made).takeIf { made > 0 }, date(s.savedMs)).joinToString(" · ")
            listOfNotNull(Library.Row(s.name, what, video = Uri.parse(s.video), key = key(s.id), onHold = { removeSession(s.id, s.name) }) { restoreSession(s) }, retryRow(s))
        }.ifEmpty { if (all.unreadable.isEmpty()) listOf(Library.Row(getString(R.string.no_sessions), getString(R.string.no_sessions_details))) else emptyList() }
        rows.active = sessionId?.let(::key)
    }

    private fun date(ms: Long) = DateUtils.formatDateTime(this, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

    /** The last thing made of [s], if it failed or was cut short: tap to try it again, just as it was asked for then. */
    private fun retryRow(s: SavedSession): Library.Row? {
        val j = s.jobs.lastOrNull() ?: return null
        val how = when (j.state(Sessions.live)) {
            SavedSession.State.FAILED -> getString(R.string.job_failed); SavedSession.State.INTERRUPTED -> getString(R.string.job_interrupted); else -> return null
        }
        val what = when {
            j.preset != null -> getString(R.string.job_compress, Compress.PRESETS.firstOrNull { it.id == j.preset }?.name ?: return null)
            j.rows.isNotEmpty() -> getString(R.string.job_studio)
            else -> resources.getQuantityString(R.plurals.job_export, j.clips.size, j.clips.size)
        }
        return Library.Row(getString(R.string.try_again, what), listOfNotNull(how, date(j.atMs), j.at.error?.trim()?.lines()?.last()).joinToString(" · ")) { retry(s, j) }
    }

    /** Run [j] again with its own copy of the clips, opening its project first if need be. */
    private fun retry(s: SavedSession, j: SavedSession.Job) {
        if (exporting || compressing != null) { Toast.makeText(this, R.string.busy, Toast.LENGTH_SHORT).show(); return }
        val fresh = j.copy(atMs = System.currentTimeMillis(), stages = j.stages.map { if (it.state == SavedSession.State.SAVED) it else SavedSession.Stage(it.what) })
        Log.i(TAG, "project ${s.id}: trying again ${j.id}")
        if (s.id == sessionId) doJob(fresh) else { again = s.id to fresh; restoreSession(s) }
    }

    /** Take a project off the list, at once: Undo brings it back. */
    private fun removeSession(id: String, name: String) {
        if (Sessions.live != null && id == sessionId) { Toast.makeText(this, R.string.busy, Toast.LENGTH_SHORT).show(); return }
        Log.i(TAG, "project $id removed")
        Sessions.io.execute { sessions.remove(id) }
        val open = id == sessionId
        if (open) { sessionId = null; sessionText = null; removed = work() } // the open edit goes on; its next change starts a new project
        showSessions()
        com.google.android.material.snackbar.Snackbar.make(tabs, getString(R.string.session_removed, name), com.google.android.material.snackbar.Snackbar.LENGTH_LONG).setAnchorView(tabs)
            .setAction(R.string.undo) {
                Log.i(TAG, "project $id back")
                Sessions.io.execute { sessions.undo(id) }
                if (open && sessionId == null) { sessionId = id; removed = null }
                if (tab == R.id.tab_sessions) showSessions()
            }.show()
    }

    /** Go on with [s]: its video, clips and timeline, on the tab it was left on. */
    internal fun restoreSession(s: SavedSession) {
        if (exporting || compressing != null) { Toast.makeText(this, R.string.busy, Toast.LENGTH_SHORT).show(); return }
        val there = if (s.studioTab) R.id.tab_studio else R.id.tab_crops
        if (s.id == sessionId) { tabs.selectedItemId = there; return }
        val u = Uri.parse(s.video)
        val readable = runCatching { contentResolver.openFileDescriptor(u, "r")!!.close() }.onFailure { Log.w(TAG, "session ${s.id}: can't read $u: $it") }.isSuccess
        if (!readable) { // deleted, moved, or shared to Crops only for that one time: the user can point to it
            Toast.makeText(this, getString(R.string.session_find_video, s.name), Toast.LENGTH_LONG).show()
            relink = s
            pick.launch(arrayOf("video/*"))
            return
        }
        Log.i(TAG, "session ${s.id}: restoring ${s.clips.size} clips of ${s.name}")
        open(u, s)
        tabs.selectedItemId = there
    }

    /** The video is read: put the edit back, unless it is another video. */
    private fun resumeSession(s: SavedSession, p: Export.Probe) {
        if (!s.matches(p)) {
            Log.w(TAG, "session ${s.id}: another video: ${p.pts.size} frames to ${p.pts.last()} us, saved ${s.frames} to ${s.lastUs}")
            Toast.makeText(this, getString(R.string.session_other_video, s.name), Toast.LENGTH_LONG).show()
            return
        }
        sessionId = s.id
        session.restore(s)
        zoomTo(s.zoom); wheel.show(s.zoom)
        player.seekTo(Export.ms(pts, s.frame)); centerOn(s.frame)
        s.studio?.let { e -> studio = Studio(p.pts, e.rows, e.edited); restoring = e }
        tabs.selectedItemId = if (s.studioTab) R.id.tab_studio else R.id.tab_crops
        val timelineToo = s.studioTab && s.studio?.open == true
        if (timelineToo) arrange()
        refresh()
        Log.i(TAG, "session ${s.id}: restored ${s.clips.size} clips${if (s.pendingIn != null) " and an IN" else ""}, f${s.frame}${s.studio?.let { ", timeline of ${it.rows.size} rows" } ?: ""}, ${sinceOpen()}")
    }

    // ---- snapshot ---------------------------------------------------------------------------------------

    internal var snapshotting = false
    internal var lastSnapshot: Uri? = null
    /** Probes of videos read this run (the open one, and originals snapshots went back to), by URI. */
    private val probes = java.util.concurrent.ConcurrentHashMap<String, Export.Probe>()

    /** A source named by an artifact's origin, probed once; null if it is gone or not readable any more. */
    private fun probeSource(u: Uri): Export.Probe? = probes[u.toString()] ?: runCatching {
        Export.parseProbe(engine.ffprobe(Export.probeStreamsArgs(engine.input(this, u))), engine.ffprobe(Export.probeFramesArgs(engine.input(this, u))))
    }.onFailure { Log.w(TAG, "snapshot: can't read $u: $it") }.getOrNull()?.also { probes[u.toString()] = it }

    /**
     * 📷: the frame under the playhead, full size and upright, as a lossless PNG in Download/crops/snapshots.
     * For an artifact, the frame comes from its original when the origin recorded in the file still checks out
     * (best quality: no generation of compression in between); else from the artifact itself. Its EXIF date is when
     * that moment was filmed: the video's creation time + the frame's time ([Taken]).
     */
    internal fun snapshot() {
        val u = uri ?: return
        val p = probe ?: return
        if (snapshotting) return
        val f = currentFrame()
        snapshotting = true
        findViewById<View>(R.id.snapshot).performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM) // a shutter click
        val name = "${baseName}_snapshot_${stamp()}_f$f.png"
        Log.i(TAG, "snapshot f$f (${fmt(Export.ms(pts, f))}) of $baseName as $name")
        thread(name = "snapshot") {
            val started = now()
            val scratch = File(cacheDir, "snapshot").apply { deleteRecursively(); mkdirs() }
            val png = File(scratch, "frame.png")
            var pick = timed("snapshot: origin check") { Snapshot.resolve(u, p, f, Uri::parse, ::probeSource) }
            pick.steps.forEach { Log.i(TAG, "snapshot: $it") }
            var ok = engine.ffmpeg(Export.snapshotArgs(engine.input(this, pick.uri), pick.probe, pick.frame, png.path)) {}
            if (!ok && pick.uri != u) { // the original failed after all: the artifact's own frame
                Log.w(TAG, "snapshot: the original failed, using the artifact itself")
                pick = Snapshot.Pick(u, p, f, emptyList())
                ok = engine.ffmpeg(Export.snapshotArgs(engine.input(this, u), p, f, png.path)) {}
            }
            val taken = Taken.ofFrame(pick.probe, pick.frame)
            val saved = runCatching {
                check(ok && png.length() > 0) { "FFmpeg made no picture" }
                taken?.let { writeExif(png, it, pick.probe, "Frame ${pick.frame} of ${fullPath(pick.uri) ?: pick.uri} at ${fmt(Export.ms(pick.probe.pts, pick.frame))}") }
                saveToDownloads(SNAPSHOTS, name, "image/png", taken) { java.nio.file.Files.copy(png.toPath(), it) } to png.length()
            }.onFailure { Log.e(TAG, "snapshot", it) }.getOrNull()
            scratch.deleteRecursively()
            val fromOriginal = pick.uri != u
            Log.i(TAG, "snapshot " + (saved?.let { (s, bytes) -> "saved $s: $bytes bytes, frame ${pick.frame} of ${if (fromOriginal) "the original ${pick.uri}" else "the open video"}" } ?: "FAILED") +
                ", taken ${taken?.let(Taken::iso) ?: "unknown"}, in ${now() - started} ms")
            runOnUiThread {
                snapshotting = false
                lastSnapshot = saved?.first
                val msg = when {
                    saved == null -> getString(R.string.snapshot_failed)
                    fromOriginal -> getString(R.string.snapshot_from_original, name)
                    else -> getString(R.string.snapshot_saved, name)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                if (saved != null) newArtifact()
            }
        }
    }

    /** EXIF date and time the moment was filmed, with milliseconds and the camera's UTC offset; Gallery sorts by it. Jetpack's ExifInterface: same API as Android's, updated without OS updates, and measured 1.8× faster on a snapshot PNG (11 vs 20 ms). */
    private fun writeExif(png: File, takenUs: Long, p: Export.Probe, description: String) {
        val e = Taken.exif(takenUs, Taken.offsetFor(p, takenUs))
        androidx.exifinterface.media.ExifInterface(png.path).apply {
            for (tag in listOf(androidx.exifinterface.media.ExifInterface.TAG_DATETIME_ORIGINAL, androidx.exifinterface.media.ExifInterface.TAG_DATETIME_DIGITIZED, androidx.exifinterface.media.ExifInterface.TAG_DATETIME))
                setAttribute(tag, e.dateTime)
            for (tag in listOf(androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME_DIGITIZED, androidx.exifinterface.media.ExifInterface.TAG_SUBSEC_TIME))
                setAttribute(tag, e.subSec)
            for (tag in listOf(androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME_ORIGINAL, androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME_DIGITIZED, androidx.exifinterface.media.ExifInterface.TAG_OFFSET_TIME))
                setAttribute(tag, e.offset)
            setAttribute(androidx.exifinterface.media.ExifInterface.TAG_IMAGE_DESCRIPTION, description)
            setAttribute(androidx.exifinterface.media.ExifInterface.TAG_SOFTWARE, "Crops")
            saveAttributes()
        }
    }

    // ---- studio -----------------------------------------------------------------------------------------

    private lateinit var studioSteps: com.google.android.material.tabs.TabLayout
    private lateinit var studioPanel: View
    private lateinit var playButton: MaterialButton
    internal lateinit var studioTimeline: StudioTimeline
    internal lateinit var studioWheel: ZoomWheel
    private val studioExport by lazy { findViewById<View>(R.id.studio_export) }
    /** Studio's second step (the timeline) rather than its first (picking clips). */
    internal var arranging = false
        private set
    internal var studio: Studio? = null
        private set
    /** Made on the first visit, so the other tabs don't pay for a second player. */
    internal var studioPlayer: StudioPlayer? = null
        private set
    private var studioScrubbing = false
    private var studioSeeks = 0
    /** Counts mixes: only the newest one's result is used. */
    @Volatile private var mixRun = 0
    internal var mixed = false
        private set

    private fun setUpStudio() {
        File(cacheDir, "studio").deleteRecursively() // sound left by an earlier run
        studioSteps = findViewById(R.id.studio_steps)
        studioPanel = findViewById(R.id.studio_panel)
        studioTimeline = findViewById(R.id.studio_timeline)
        playButton = findViewById(R.id.studio_play)
        studioSteps.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(t: com.google.android.material.tabs.TabLayout.Tab) { if ((t.position == 1) != arranging) { if (t.position == 1) arrange() else pickClips() } }
            override fun onTabUnselected(t: com.google.android.material.tabs.TabLayout.Tab) {}
            override fun onTabReselected(t: com.google.android.material.tabs.TabLayout.Tab) {}
        })
        studioWheel = ZoomWheel(findViewById(R.id.studio_zoom), Timeline.LEVELS.size) { zoomStudio(it) }
        playButton.setOnClickListener { playStudio() }
        studioExport.setOnClickListener { exportStudio() }
        studioTimeline.onPinch = { factor -> pinchZoom(studioZoom, factor).let { zoomStudio(it); studioWheel.follow(it) } }
        studioTimeline.onEdited = ::studioEdited
        studioTimeline.onHandle = ::showSource
        studioTimeline.onPickUp = { studioPlayer?.exo?.pause() }
        studioTimeline.onTrimming = { on ->
            findViewById<View>(R.id.studio_trim).visibility = if (on) View.VISIBLE else View.GONE
            studioExport.visibility = if (on) View.GONE else View.VISIBLE
            backDiscards.isEnabled = on
        }
        findViewById<View>(R.id.studio_apply).setOnClickListener { studioTimeline.endTrim(true) }
        findViewById<View>(R.id.studio_discard).setOnClickListener { studioTimeline.endTrim(false) }
        onBackPressedDispatcher.addCallback(this, backDiscards)
        studioTimeline.onScrubStart = {
            studioScrubbing = true; studioSeeks = 0
            frameLog.set("studio", "scrub, ${studio?.blocks?.size} clips")
            studioPlayer?.exo?.run { pause(); isScrubbingModeEnabled = true }
        }
        studioTimeline.onScrub = { us -> if (studioPlayer?.seekTo(us) == true) studioSeeks++; showStudioPosition() }
        studioTimeline.onScrubEnd = {
            studioScrubbing = false
            studioPlayer?.run { exo.isScrubbingModeEnabled = false; seekTo(studioTimeline.position) }
            Log.i(TAG, "studio scrub to ${studioTimeline.position / 1000} ms, $studioSeeks seeks")
            frameLog.clear("studio"); frameLog.flush()
        }
    }

    /** Back leaves trimming before it leaves the app. */
    private val backDiscards = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = studioTimeline.endTrim(false)
    }

    /** The timeline was changed: play the new cuts at once, and their sound as soon as FFmpeg has mixed it. */
    private fun studioEdited(what: String) {
        val s = studio ?: return; val src = uri ?: return
        Log.i(TAG, "studio edit: $what; now ${s.length / 1000} ms, ${s.runs().size} runs: " +
            s.runs().joinToString { r -> (r.block?.let { "#${it.id}" } ?: "black") + " ${r.from / 1000}..${r.to / 1000}" })
        val started = now()
        val cuts = studioPlayer!!.load(src, s, studioTimeline.position)
        mixStudio(src, s, probe?.hasAudio == true)
        showStudioPosition()
        keepSession("timeline edited")
        Log.i(TAG, "studio edit: ${if (cuts) "new cuts loaded in ${now() - started} ms" else "same picture, not touched; new sound to come"}")
    }

    /** While a handle is dragged the preview shows the source's own frame there, from the Crops player; then Studio's again. */
    private var cropsAt = -1L
    private fun showSource(us: Long?) {
        if (us != null) {
            if (cropsAt < 0) { cropsAt = player.currentPosition; studioPlayer?.exo?.pause(); player.isScrubbingModeEnabled = true; playerView.player = player }
            val f = (Export.countBelow(pts, us + 1) - 1).coerceIn(0, pts.lastIndex)
            Export.ms(pts, f).let { if (it != player.currentPosition) player.seekTo(it) }
            status.text = getString(R.string.studio_source, f, fmt(us / 1000))
        } else if (cropsAt >= 0) {
            player.isScrubbingModeEnabled = false
            player.seekTo(cropsAt); cropsAt = -1
            if (arranging) playerView.player = studioPlayer?.exo
            showStudioPosition()
        }
    }

    /** The clips Next takes: the picked ones in pick order, else all of them in the order they were made. */
    private fun studioClips() = session.selectedClips().ifEmpty { session.clips.toList() }

    /** Next: the clips on their own timeline. An existing timeline is kept as long as the clips are the same. */
    internal fun arrange() {
        val src = uri ?: return
        val p = probe
        val clips = studioClips()
        if (p == null || clips.isEmpty()) {
            Toast.makeText(this, R.string.studio_empty, Toast.LENGTH_SHORT).show()
            studioSteps.post { studioSteps.getTabAt(0)?.select() }
            return
        }
        player.pause()
        arranging = true
        if (clips.map { it.id } != studioOrder) {
            studioOrder = clips.map { it.id }
            // Picks changed: a timeline already worked on keeps its edits, else it is laid out afresh.
            studioTimeline.endTrim(true)
            val kept = studio?.takeIf { it.edited }?.also { it.sync(clips) }
            val s = kept ?: Studio(p.pts, clips)
            studio = s
            Log.i(TAG, "studio: ${clips.joinToString { "#${it.id} f${it.a}..f${it.b}" }}, ${s.length / 1000} ms, ${s.runs().size} runs")
            if (studioPlayer == null) studioPlayer = StudioPlayer(this, ::onStudioPlaying)
            if (kept != null) Log.i(TAG, "studio: edits kept, rows ${s.blocks.joinToString { "#${it.id}" }}")
            val back = restoring; restoring = null
            val at = back?.at?.coerceIn(0, s.length) ?: 0
            studioTimeline.studio = s; studioTimeline.loudness = loudness; studioTimeline.show(at)
            // The finest zoom that still shows the whole new video at once.
            val span = (resources.displayMetrics.widthPixels / 2).toDouble()
            zoomStudio(back?.zoom ?: Timeline.zoomFor(s.length / span * tileWidth, Export.frameUs(p.pts)))
            studioPlayer!!.load(src, s, at)
            mixStudio(src, s, p.hasAudio)
            if (p.hasAudio) loadLane(src, "loudness") // the rows' sound curves
        }
        studioSteps.getTabAt(1)?.select()
        showStudioStep()
        studioWheel.show(studioZoom)
        showStudioPosition()
        keepSession("on the timeline")
    }

    private var studioOrder = emptyList<Int>()

    /** Back to picking clips. */
    private fun pickClips() {
        studioPlayer?.exo?.pause()
        arranging = false
        studioSteps.getTabAt(0)?.select()
        showStudioStep()
        refresh()
    }

    private fun resetStudio() {
        studio = null; studioOrder = emptyList(); mixRun++; mixed = false
        studioPlayer?.clear()
        studioTimeline.studio = null; studioTimeline.loudness = null
        if (arranging) pickClips()
    }

    /** What the current tab and step show: the strip editor or the timeline, and which player the picture comes from. */
    private fun showStudioStep() {
        val inStudio = tab == R.id.tab_studio
        val timelineOn = inStudio && arranging
        if (!timelineOn) studioPlayer?.exo?.pause()
        studioSteps.visibility = if (inStudio) View.VISIBLE else View.GONE
        if (timelineOn && editor.height > 0) studioPanel.layoutParams = studioPanel.layoutParams.apply { height = editor.height }
        studioPanel.visibility = if (timelineOn) View.VISIBLE else View.GONE
        editor.visibility = if (editing) View.VISIBLE else View.INVISIBLE // keeps its height: no jump
        val wanted = if (timelineOn) studioPlayer!!.exo else player
        playerView.setKeepContentOnPlayerReset(timelineOn) // an edit reloads the cuts: keep the last picture until the new one, not black
        if (playerView.player !== wanted) { playerView.player = wanted; playerView.useController = !timelineOn }
    }

    /** FFmpeg mixes every clip's sound through memory into one file; until then new cuts play silently, and a picture that didn't change plays on with its old sound. */
    private val mixer = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "studio-mix") }

    private fun mixStudio(src: Uri, s: Studio, hasAudio: Boolean) {
        val run = ++mixRun
        mixed = !hasAudio
        if (!hasAudio) return
        if (s.blocks.none { it.heard }) { mixed = true; studioPlayer!!.hear(null); Log.i(TAG, "studio mix: everything is muted"); return }
        val args = s.mixArgs { engine.input(this, src) } // of the timeline as it is now, before any further edit
        val length = s.length; val count = s.blocks.count { it.heard }
        mixer.execute {
            if (run != mixRun) { Log.i(TAG, "studio mix $run skipped: edited again"); return@execute }
            val started = now()
            val file = File(cacheDir, "studio/$run.pcm").apply { parentFile!!.mkdirs() }
            var pcm: java.nio.ByteBuffer? = null
            val ok = runCatching { engine.stream(args) { pcm = Studio.saveMix(length, it, file) } }
                .onFailure { Log.e(TAG, "studio mix", it) }.getOrDefault(false)
            val sound = pcm.takeIf { ok }
            Log.i(TAG, "studio mix $run ${if (sound != null) "ready" else "FAILED"}: $count sounds, ${length / 1000} ms in ${now() - started} ms")
            runOnUiThread {
                if (run != mixRun || isDestroyed) { file.delete(); return@runOnUiThread }
                mixed = true
                if (sound == null) Toast.makeText(this, R.string.studio_no_sound, Toast.LENGTH_LONG).show()
                studioPlayer!!.hear(sound)
                file.parentFile!!.listFiles()?.filter { it != file }?.forEach { it.delete() } // earlier mixes
                showStudioPosition()
            }
        }
    }

    internal var studioZoom = Timeline.DEFAULT_LEVEL.toFloat()
        private set

    /** The same ring as the strip's: how much video 56 dp cover. */
    private fun pxPerUs(z: Float) = tileWidth / Timeline.tileUs(z, Export.frameUs(pts))

    private fun zoomStudio(z: Float) {
        studioZoom = z
        studioTimeline.scale = pxPerUs(z)
    }

    private fun playStudio() {
        val sp = studioPlayer ?: return
        if (sp.exo.isPlaying) { sp.exo.pause(); return }
        if (sp.ended || studioTimeline.position >= (studio?.length ?: 0) - Export.frameUs(pts)) { studioTimeline.show(0); sp.seekTo(0) }
        sp.exo.play()
    }

    private fun onStudioPlaying(playing: Boolean) {
        playButton.setIconResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playButton.contentDescription = getString(if (playing) R.string.pause else R.string.play)
        if (playing) { frameLog.set("playback", "studio, ${studio?.blocks?.size} clips"); studioTimeline.postOnAnimation(followStudio) }
        else {
            frameLog.clear("playback"); frameLog.flush()
            if (studio != null && !studioScrubbing) { studioTimeline.show(if (studioPlayer!!.ended) studio!!.length else studioPlayer!!.position); showStudioPosition() }
        }
    }

    private val followStudio = object : Runnable {
        override fun run() {
            val sp = studioPlayer ?: return
            if (!sp.exo.isPlaying || studioScrubbing) return
            studioTimeline.show(sp.position); showStudioPosition()
            studioTimeline.postOnAnimation(this)
        }
    }

    private fun showStudioPosition() {
        val s = studio ?: return
        if (tab != R.id.tab_studio || !arranging || (exporting && !studioScrubbing && studioPlayer?.exo?.isPlaying != true)) return // an export's name stays until something moves
        val at = studioTimeline.position
        val b = s.runs().getOrNull(s.runIndexAt(at))?.block
        status.text = getString(R.string.studio_position, fmt(at / 1000), fmt(s.length / 1000), b?.let { "#${it.id} f${s.frameAt(at)!!.first}" } ?: getString(R.string.studio_black)) +
            if (mixed) "" else " · " + getString(R.string.studio_mixing)
    }

    // ---- compress ---------------------------------------------------------------------------------------

    internal var compressing: Compress.Preset? = null
    @Volatile private var compressCancelled = false
    internal var lastCompressed: Uri? = null

    /** Compress tab: the presets for the open video, then every compressed video (newest first); tap plays. */
    internal fun showCompress() {
        val files = runCatching { Library.files(this, Compress.FOLDER) }.onFailure { Log.e(TAG, "compressed", it) }.getOrDefault(emptyList())
        presets.rows = listOf(Library.Row(getString(R.string.compressed_videos), "")) +
            files.map { f -> Library.Row(f.name, Library.details(this, f), video = f.uri, key = f.uri) { openArtifact(f) } }
                .ifEmpty { listOf(Library.Row(getString(R.string.no_compressed), getString(R.string.no_compressed_details))) }
        presets.active = uri
        if (compressing == null) status.text = uri?.let { u ->
            getString(R.string.compress_hint, baseName, sourceSize(u)?.let { android.text.format.Formatter.formatShortFileSize(this, it) } ?: "?")
        } ?: getString(R.string.compress_no_video)
        Log.i(TAG, "compress tab: ${files.size} compressed videos")
    }

    private fun sourceSize(u: Uri) = runCatching {
        contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
    }.getOrNull() ?: runCatching { contentResolver.openFileDescriptor(u, "r")?.use { it.statSize.takeIf { s -> s >= 0 } } }.getOrNull()

    /**
     * Re-encode the whole open video with [preset] into Download/crops/compressed (a new file; the original is
     * only ever read). FFmpeg writes into the app's cache first, as for exports. Progress is FFmpeg's own
     * statistics (frame, fps, time, size, bitrate, speed), passed through unchanged.
     */
    internal fun compress(preset: Compress.Preset) = doJob(newJob(SavedSession.COMPRESS, preset.id))

    private fun compress(job: SavedSession.Job) {
        val preset = Compress.PRESETS.firstOrNull { it.id == job.preset } ?: return
        val src = uri ?: return
        val p = probe ?: return
        if (compressing != null || exporting || p.let(preset.unavailable) != null) return
        val name = Compress.fileName(baseName, stamp(), preset)
        if (!beginWork(getString(R.string.compressing, preset.name, name))) return
        val srcBytes = sourceSize(src)
        val totalMs = ((p.pts.last() - p.pts.first()) / 1000).coerceAtLeast(1)
        Log.i(TAG, "compress ${preset.id} (${preset.name}): ${p.pts.size} frames, %.3f fps, ${srcBytes ?: "?"} bytes, rotation ${p.rotation}, audio ${p.audioCodec.ifEmpty { "none" }}, hdr ${p.hdr} -> $name".format(p.fps))
        val stage = SavedSession.Stage(SavedSession.COMPRESS, SavedSession.State.RUNNING)
        val project = jobBegan(job.with(stage))
        tabs.selectedItemId = R.id.tab_compress // where Cancel is, also when tried again from Projects
        compressing = preset; compressCancelled = false
        presets.running = preset
        frameLog.set("compress", preset.id)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        progress.visibility = View.VISIBLE
        progress.setProgressCompat(0, false)
        status.text = getString(R.string.compressing, preset.name, name)
        refresh()
        thread(name = "compress") {
            val started = now()
            val scratch = File(cacheDir, "compress").apply { deleteRecursively(); mkdirs() }
            var last: Stats? = null
            var hwDecode = false
            var error: String? = null
            val saved = runCatching {
                val encoded = File(scratch, "encoded.mp4")
                // Same creation time as the original; the origin lets snapshots of it go back to the original.
                val meta = Export.metadataArgs(p.creationUs, Origin.of(Origin.COMPRESS, src.toString(), fullPath(src), p, listOf(0..p.pts.lastIndex)))
                // MediaCodec decodes first (the CPU stays free for the encoder); if the phone refuses, FFmpeg decodes.
                val ok = listOf(true, false).any { hw ->
                    if (compressCancelled) return@any false
                    hwDecode = hw
                    Log.i(TAG, "compress: trying ${if (hw) "MediaCodec" else "software"} decoding")
                    engine.ffmpegStats(Compress.args(engine.input(this, src), p, preset, hw, encoded.path, meta)) { s ->
                        last = s
                        runOnUiThread { if (compressing == preset) showCompressStats(s, totalMs, p.pts.size) }
                    }
                }
                if (!ok || compressCancelled) { error = engine.failure(); return@runCatching null }
                var result = encoded
                if (p.rotation != 0) { // a single-input encode keeps the camera's rotation flag; check, and restore it if not
                    val kept = Compress.rotationOf(engine.ffprobe(Export.probeStreamsArgs(encoded.path)))
                    if (kept != p.rotation) {
                        Log.w(TAG, "compress: rotation $kept after encoding, restoring ${p.rotation} (stream copy)")
                        val fixed = File(scratch, "final.mp4")
                        if (engine.ffmpeg(Compress.fixRotationArgs(encoded.path, p.rotation, fixed.path, meta)) {}) result = fixed
                    }
                }
                val bytes = result.length()
                timed("compress: copy $bytes bytes to Download/${Compress.FOLDER}") {
                    saveToDownloads(Compress.FOLDER, name, "video/mp4", p.creationUs) { java.nio.file.Files.copy(result.toPath(), it) }
                } to bytes
            }.onFailure { Log.e(TAG, "compress", it); error = "$it" }.getOrNull()
            scratch.deleteRecursively()
            jobEnded(project, job, when {
                saved != null -> stage.copy(state = SavedSession.State.SAVED, file = saved.first.toString(), name = displayName(saved.first) ?: name, bytes = saved.second)
                compressCancelled -> stage.copy(state = SavedSession.State.CANCELLED)
                else -> stage.copy(state = SavedSession.State.FAILED, error = error)
            })
            val ms = now() - started
            val s = last
            Log.i(TAG, "compress ${preset.id} " + (saved?.let { (u, bytes) ->
                "saved $u: ${srcBytes ?: "?"} -> $bytes bytes (${srcBytes?.let { bytes * 100 / it } ?: "?"}%)"
            } ?: if (compressCancelled) "CANCELLED" else "FAILED") +
                " after $ms ms, ${if (hwDecode) "MediaCodec" else "software"} decoding" +
                (s?.let { ", FFmpeg: frame ${it.frame}, %.1f fps, speed %.2fx".format(Locale.US, p.pts.size * 1000.0 / ms.coerceAtLeast(1), it.speed) } ?: ""))
            runOnUiThread {
                compressing = null
                presets.running = null
                frameLog.clear("compress"); frameLog.flush()
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                progress.visibility = View.GONE
                lastCompressed = saved?.first
                val fmt = { b: Long -> android.text.format.Formatter.formatShortFileSize(this, b) }
                val msg = when {
                    saved != null -> getString(R.string.compressed, displayName(saved.first) ?: name, srcBytes?.let(fmt) ?: "?", fmt(saved.second),
                        srcBytes?.let { (saved.second * 100 / it).toInt() } ?: 0, DateUtils.formatElapsedTime(ms / 1000))
                    compressCancelled -> getString(R.string.compress_cancelled)
                    else -> getString(R.string.compress_failed)
                }
                if (tab == R.id.tab_compress) { showCompress(); status.text = msg }
                if (saved != null) newArtifact() // listed in Artifacts too
                refresh()
                endWork(msg)
            }
        }
    }

    internal fun cancelCompress() {
        if (compressing == null) return
        Log.i(TAG, "compress: cancel requested")
        compressCancelled = true
        engine.cancel()
    }

    /**
     * FFmpeg's statistics line, as it reports it: frame, fps, position of total, size so far, bitrate, speed.
     * Progress counts FFmpeg's video frames, not its output time: FFmpeg 9.1's time follows whichever stream muxed
     * last, so with audio re-encoded it can run ahead and then step back (CompressTest caught 4.7 s → 2.6 s).
     */
    private fun showCompressStats(s: Stats, totalMs: Long, frames: Int) {
        val done = s.frame.coerceIn(0, frames.toLong())
        val atMs = done * totalMs / frames.coerceAtLeast(1)
        (done * 100 / frames.coerceAtLeast(1)).toInt().let { progress.setProgressCompat(it, true); WorkService.progress(applicationContext, it) }
        val left = if (s.fps > 0) ((frames - done) / s.fps).toLong() else null
        val line = "frame ${s.frame} · %.1f fps · %s / %s · %s · %.0f kbit/s · %.2f×".format(Locale.US, s.fps,
            DateUtils.formatElapsedTime(atMs / 1000), DateUtils.formatElapsedTime(totalMs / 1000),
            android.text.format.Formatter.formatShortFileSize(this, s.sizeBytes), s.kbps, s.speed) +
            (left?.let { " · ~${DateUtils.formatElapsedTime(it)} left" } ?: "")
        presets.live = line
        if (tab == R.id.tab_compress) status.text = line
    }

    // ---- tiles ----------------------------------------------------------------------------------

    private inner class TileAdapter : RecyclerView.Adapter<TileHolder>() {
        override fun getItemCount() = timeline.tileCount

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            TileHolder(LayoutInflater.from(parent.context).inflate(R.layout.tile, parent, false))

        override fun onBindViewHolder(h: TileHolder, position: Int) {
            val first = timeline.firstFrame(position)
            val exact = thumbs?.get(first)
            if (exact != null) {
                h.image.dispose(); h.image.setImageBitmap(exact)
            } else {
                strip.post { requestThumbs() } // a tile on screen without its exact frame asks for it
                h.image.load(uri) {
                // Until FFmpeg's exact frame is in memory: the nearest keyframe, which Android decodes instantly.
                videoFrameMicros(pts[first])
                videoFrameOption(OPTION_CLOSEST_SYNC)
                listener(onError = { _, r -> if (thumbErrors++ < 5) Log.e(TAG, "thumbnail at ${pts[first]} us", r.throwable) })
            } }
            h.itemView.setOnClickListener { player.seekTo(Export.ms(pts, first)) }
        }
    }

    /**
     * The time ruler along the bottom of the strip ([Ruler]): labelled ticks spaced for the zoom level, minutes down to
     * single frames. Drawn per frame while scrolling, so nothing is allocated here except a label the first time it shows.
     */
    internal val ruler by lazy { RulerMarks() }

    internal inner class RulerMarks : RecyclerView.ItemDecoration() {
        private val d = resources.displayMetrics.density
        private val band = android.graphics.Paint().apply { color = 0x8C000000.toInt() }
        private val tick = android.graphics.Paint().apply { color = 0xD9FFFFFF.toInt(); strokeWidth = d }
        private val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = 9.5f * resources.displayMetrics.scaledDensity; fontFeatureSettings = "tnum"
        }
        private var lines = FloatArray(256)
        private val labels = HashMap<Long, String>()
        private val minLabelPx = 64 * d
        private val height = 15 * d
        /** Labels on screen in the last drawing, for tests. */
        internal val drawn = ArrayList<String>()

        private fun label(ms: Long, decimals: Int): String {
            if (labels.size > 512) labels.clear()
            return labels.getOrPut(ms * 4 + decimals) { Ruler.label(ms, decimals) }
        }

        override fun onDrawOver(c: android.graphics.Canvas, rv: RecyclerView, state: RecyclerView.State) {
            drawn.clear()
            val x0 = stripOrigin(rv) ?: return
            val tilePx = tilePx
            val top = rv.height - height; val bottom = rv.height.toFloat(); val w = rv.width.toFloat()
            c.drawRect(0f, top, w, bottom, band)
            val baseline = bottom - 3 * d
            var n = 0
            fun line(x: Float, major: Boolean) {
                if (n + 4 > lines.size) lines = lines.copyOf(lines.size * 2)
                lines[n++] = x; lines[n++] = top; lines[n++] = x; lines[n++] = if (major) bottom else top + 4 * d
            }
            if (timeline.perFrame) { // one tick per frame; labels every few frames, at each frame's exact time
                val every = Ruler.framesPerLabel(tilePx.toFloat(), minLabelPx)
                for (i in 0 until rv.childCount) {
                    val v = rv.getChildAt(i); val frame = rv.getChildAdapterPosition(v).takeIf { it >= 0 } ?: continue
                    val x = v.left.toFloat(); val major = frame % every == 0
                    line(x, major)
                    if (major) label(Export.ms(pts, frame), 3).let { c.drawText(it, x + 3 * d, baseline, text); drawn += it }
                }
            } else {
                val step = timeline.stepMs
                val msPerPx = step / tilePx
                val major = Ruler.majorMs(msPerPx, minLabelPx); val minor = Ruler.minorMs(major); val decimals = Ruler.decimals(major)
                val endMs = (pts.last() + Export.frameUs(pts)) / 1000
                fun xOf(ms: Long) = (x0 + ms.toDouble() / step * tilePx).toFloat()
                val t0 = (-x0 / tilePx * step).toLong().coerceAtLeast(0)
                val t1 = minOf(endMs, ((w - x0) / tilePx * step).toLong() + minor)
                var t = t0 / minor * minor
                while (t <= t1) {
                    val x = xOf(t); val isMajor = t % major == 0L
                    line(x, isMajor)
                    if (isMajor) label(t, decimals).let { c.drawText(it, x + 3 * d, baseline, text); drawn += it }
                    t += minor
                }
            }
            c.drawLines(lines, 0, n, tick)
        }
    }

    /**
     * Clips and the pending IN, drawn over the strip at their exact frames (RecyclerView's own overlay
     * hook). All tiles are equally wide, so any visible tile gives the x of any strip position.
     */
    internal var inDrawn: Pair<Float, Float>? = null // where the pending IN was last drawn, for tests
    private inner class Marks : RecyclerView.ItemDecoration() {
        /** Each clip in its own colour; selected ones are stronger, with a white frame. */
        private val clipFill = android.graphics.Paint()
        private val frame = android.graphics.Paint().apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 2 * resources.displayMetrics.density; color = android.graphics.Color.WHITE }
        private val minWidth = 2 * resources.displayMetrics.density
        private val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 11 * resources.displayMetrics.scaledDensity
            setShadowLayer(3f, 0f, 0f, android.graphics.Color.BLACK)
        }

        override fun onDrawOver(c: android.graphics.Canvas, rv: RecyclerView, state: RecyclerView.State) {
            val x0 = stripOrigin(rv) ?: return
            val tilePx = tilePx
            fun x(p: Pair<Int, Float>) = (x0 + (p.first + p.second.toDouble()) * tilePx).toFloat()
            fun draw(a: Int, b: Int, text: String, paint: (Float, Float) -> Unit) {
                val l = x(timeline.edge(a)); val r = maxOf(x(timeline.edge(b + 1)), l + minWidth)
                if (r < 0 || l > rv.width) return
                paint(l, r)
                c.drawText(text, maxOf(l, 0f) + minWidth, label.textSize + minWidth, label)
            }
            for (clip in session.clips) {
                val selected = clip.id in session.selection
                draw(clip.a, clip.b, session.pickNumber(clip.id)?.let { "${badge(it)} #${clip.id}" } ?: "#${clip.id}") { l, r ->
                    clipFill.color = (Studio.color(clip.id) and 0xFFFFFF) or (if (selected) 0xA6000000.toInt() else 0x73000000)
                    c.drawRect(l, 0f, r, rv.height.toFloat(), clipFill)
                    if (selected) { val e = frame.strokeWidth / 2; c.drawRect(l + e, e, maxOf(r - e, l + e), rv.height - e, frame) }
                }
            }
            // The IN is a moment, in the colour its clip will get. Never wider than a normal frame: where the camera paused,
            // one frame can stay on screen for a second, and its whole span looked like a clip of its own.
            session.pendingIn?.let { f ->
                val usual = (if (timeline.perFrame) tilePx else Export.frameUs(pts) / 1000.0 / timeline.stepMs * tilePx).toFloat()
                draw(f, f, "IN") { l, r ->
                    clipFill.color = Studio.color(session.nextId)
                    val to = l + maxOf(minOf(r - l, usual), 1.5f * minWidth)
                    c.drawRect(l, 0f, to, rv.height.toFloat(), clipFill)
                    inDrawn = l to to
                }
            }
        }
    }

    /**
     * Ask FFmpeg for the exact frames around what is on screen (one screen-width either side, at most
     * 450 frames) when zoomed in to 1 s per tile or finer. Further out, tiles keep keyframe previews.
     */
    private fun requestThumbs() {
        val t = thumbs ?: return
        if (!timeline.perFrame && timeline.stepMs > 1_000) return
        // The tiles laid out now (LinearLayoutManager's "visible" checks exclude the strip's half-screen padding).
        val first = strip.getChildAt(0)?.let(strip::getChildAdapterPosition)?.takeIf { it >= 0 } ?: return
        val last = strip.getChildAdapterPosition(strip.getChildAt(strip.childCount - 1)).coerceAtLeast(first)
        val n = last - first + 1
        val from = timeline.firstFrame((first - n).coerceAtLeast(0))
        val to = timeline.lastFrame((last + n).coerceAtMost(timeline.tileCount - 1))
        val centre = currentFrame()
        t.request(maxOf(from, centre - 225)..minOf(to, centre + 225))
    }

    /** Rebind tiles so new exact frames show (RecyclerView only rebinds tiles that are on screen or cached). */
    private fun showNewThumbs() = strip.adapter?.notifyItemRangeChanged(0, timeline.tileCount)

    private class TileHolder(v: View) : RecyclerView.ViewHolder(v) {
        val image: ImageView = v.findViewById(R.id.thumb)
    }

    // ---- formatting -----------------------------------------------------------------------------

    /** Android's own "MM:SS" / "H:MM:SS", plus milliseconds when [withMs]. */
    private fun fmt(ms: Long, withMs: Boolean = true) =
        DateUtils.formatElapsedTime(ms / 1000) + if (withMs) ".%03d".format(ms % 1000) else ""

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** ① ② ③ … ⑳, then (21) (22) … */
    private fun badge(n: Int) = if (n in 1..20) (0x2460 + n - 1).toChar().toString() else "($n)"
}

/** Settings key and values for the audio lane's look. */
const val LANE_KEY = "audio_lane"
/** Snapshots' folder under Download. */
const val SNAPSHOTS = "crops/snapshots"
const val STUDIO_FOLDER = "crops/studio"
/** The open session's id, in what Android keeps when it ends the app. */
private const val SESSION = "session"
const val LANE_LINE = "line"
const val LANE_AREA = "area"
const val LANE_BARS = "bars"
const val LANE_EVENTS = "events"
const val LANE_DEFAULT = LANE_EVENTS
private const val AMBER = 0xFFFFD65A.toInt()
