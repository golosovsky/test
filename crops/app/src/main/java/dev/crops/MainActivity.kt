package dev.crops

import android.content.Intent
import android.os.Build
import android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.text.format.Formatter
import android.util.Log
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.media3.common.C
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
import coil3.video.videoFramePercent
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.snackbar.Snackbar
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The one screen, and glue only: the preview, the strip (what was filmed), the result (what will be saved), the shutter and
 * Save. Logic lives in Android-free classes (Export, Timeline, Studio); FFmpeg is behind Engine; files are made by [Work].
 * The preview shows one of two players: the strip's ([player]) or, once the result is touched, the result's ([resultPlayer]).
 */
class MainActivity : AppCompatActivity() {

    internal lateinit var player: ExoPlayer
    internal lateinit var strip: RecyclerView
    internal lateinit var wheel: ZoomWheel
    internal lateinit var result: ResultView
    internal lateinit var shutter: Shutter
    private lateinit var playerView: PlayerView
    private lateinit var frameLog: FrameLog
    private val stripLane by lazy { findViewById<View>(R.id.strip_lane) }
    private val projectName by lazy { findViewById<TextView>(R.id.project_name) }
    private val playButton by lazy { findViewById<View>(R.id.play) }
    private val playIcon by lazy { findViewById<ImageView>(R.id.play_icon) }
    private val time by lazy { findViewById<TextView>(R.id.time) }
    private val timeSub by lazy { findViewById<TextView>(R.id.time_sub) }
    private val undoButton by lazy { findViewById<View>(R.id.undo) }
    private val binButton by lazy { findViewById<View>(R.id.bin) }
    private val layersButton by lazy { findViewById<View>(R.id.layers) }
    private val madeButton by lazy { findViewById<View>(R.id.made) }
    private val madeThumb by lazy { findViewById<ShapeableImageView>(R.id.made_thumb) }
    private val lock by lazy { findViewById<View>(R.id.lock) }
    private val hint by lazy { findViewById<TextView>(R.id.hint) }
    private val saveButton by lazy { findViewById<View>(R.id.save) }
    private val saveTitle by lazy { findViewById<TextView>(R.id.save_title) }
    private val saveSub by lazy { findViewById<TextView>(R.id.save_sub) }
    private val note by lazy { findViewById<View>(R.id.note) }
    internal val ways by lazy { findViewById<SaveMenu>(R.id.ways) }
    internal val card by lazy { findViewById<JobCard>(R.id.job) }
    internal val cropper by lazy { findViewById<CropView>(R.id.crop_frame) }
    private val cropButton by lazy { findViewById<View>(R.id.crop) }
    private val addButton by lazy { findViewById<View>(R.id.add) }
    internal val files by lazy { findViewById<FileTabs>(R.id.files) }
    private val progress = Ring()
    internal val haptics by lazy { Haptics(strip) }

    private val engine get() = Engine.instance
    /** One of the project's videos, with everything read of it and where its strip was left: going to another reads nothing again. */
    internal class Video(val id: Int, val uri: Uri, var name: String, var frame: Int = 0) {
        val base get() = name.substringBeforeLast('.')
        var path: String? = null; var bytes = 0L
        var probe: Export.Probe? = null
        var timeline = Timeline(LongArray(0))
        var thumbs: Thumbs? = null; var wave: Wave? = null; var loudness: Loudness? = null
        val loading = mutableSetOf<String>()
    }
    /** Every video of the project by its number, removed ones too: Undo may bring them back. */
    private val known = LinkedHashMap<Int, Video>()
    /** The one on the strip. */
    internal var video: Video? = null
        private set
    /** The project's videos, in their order. */
    internal val videos get() = studio.reels.mapNotNull { known[it.id] }.ifEmpty { listOfNotNull(video) }
    private val several get() = studio.several
    private var shelf = Thumbs.Shelf()
    private val still = Timeline(LongArray(0))
    internal val uri get() = video?.uri
    internal val probe get() = video?.probe
    internal val timeline get() = video?.timeline ?: still
    internal val thumbs get() = video?.thumbs
    internal val wave get() = video?.wave
    internal val loudness get() = video?.loudness
    internal val lane by lazy { AudioLane() } // needs resources, so not before onCreate
    internal var lastInfo: String? = null
    private val pts get() = probe?.pts ?: LongArray(0)

    /** What will be saved: the clips cut so far. With none, it is the whole video. */
    internal var studio = Studio(LongArray(0))
        private set
    /** The picked clip: grips on the strip trim it, the bin removes it, Save saves it alone. */
    internal var picked: Int? = null
        private set
    /** The frame a clip was begun at, while it is being made. */
    internal var began: Int? = null
        private set
    /** The preview shows the result rather than the strip. */
    internal var onResult = false
        private set

    /** What [Work] is doing, whichever window began it. */
    internal val exporting get() = Work.running?.stage?.what == SavedSession.EXPORT
    internal val compressing get() = Work.running?.job?.preset?.let(Compress::preset)
    private var thumbErrors = 0
    internal val lastSaved get() = Work.state?.job?.stages?.lastOrNull { it.state == SavedSession.State.SAVED }?.file?.let(Uri::parse)

    private var userScrubbing = false
    /** A grip is being dragged: the preview shows the frame at it, the strip stays. */
    private var trimming = false
    private var openedAt = 0L
    private var scrubFrom = 0; private var scrubAt = 0L; private var scrubSeeks = 0
    private fun now() = System.nanoTime() / 1_000_000
    private fun sinceOpen() = "+${now() - openedAt} ms since open"
    /** Media3's own detailed player log (seeks, decoders, video size, dropped frames), tag "EventLogger". */
    private val playerLog = androidx.media3.exoplayer.util.EventLogger()
    private val tileWidth by lazy { resources.getDimensionPixelSize(R.dimen.tile_width) }
    private val d by lazy { resources.displayMetrics.density }

    /** What the picked videos are for: a new project, called [naming], or this one ([adding]), or the place of one that is gone ([relink]). Android may end the app behind the picker, so they are kept. */
    private var adding = false
    private var naming: String? = null
    private val pick = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { all ->
        val add = adding; adding = false
        val name = naming; naming = null
        val s = relink; relink = null
        if (all.isEmpty()) { again = null; return@registerForActivityResult }
        // Keep read access across restarts, so snapshots of this video's artifacts can go back to it.
        all.forEach(::keepAccess)
        if (s != null) { val (saved, gone) = s; restoreSession(saved.at(gone, all[0].toString()), picked = true) }
        else if (add) addVideos(all) else newProject(all, name)
    }
    private fun pickVideos() = pick.launch(arrayOf("video/*"))

    private val pickSong = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) addSong(u) }

    /** Ask Android to let Crops read [u] for good, and stay under the number of such permissions it allows. */
    private fun keepAccess(u: Uri) {
        runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.onFailure { Log.w(TAG, "access: none that lasts to $u: $it") }
        Sessions.io.execute {
            val held = contentResolver.persistedUriPermissions
            if (held.size <= Access.MOST) return@execute
            val used = HashMap<String, Long>()
            sessions.list().forEach { s -> s.all.forEach { used.merge(it.video, s.savedMs, ::maxOf) } }
            Access.surplus(held.map { it.uri.toString() to it.persistedTime }, used, u.toString()).forEach {
                Log.i(TAG, "access: to $it given up: ${held.size} held, ${if (it in used) "its project wasn't used for longest" else "no project uses it"}")
                runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(it), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
    }

    private val askToNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { Log.i(TAG, "app: notifications ${if (it) "allowed" else "refused: exports still run, without their progress in the shade"}") }

    override fun onStart() { super.onStart(); Work.watched = true }

    override fun onStop() {
        super.onStop()
        Work.watched = false
        pause() // out of sight it must not be heard either
        // The last moment Android promises: after this it may end the app without another word.
        keepSession("app minimized", wait = true)
        Work.running?.let { Log.i(TAG, "app: minimized while working: ${it.stage.name}") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        runCatching { Device.log(this, engine) }.onFailure { Log.e(TAG, "app: device", it) }
        setContentView(R.layout.activity_main)
        frameLog = FrameLog(this)
        frameLog.set("on", "strip")
        // The picture goes up to the very top; what can be touched stays clear of the status and navigation bars.
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.screen)) { v, all ->
            val bars = all.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.updatePadding(left = bars.left, right = bars.right, bottom = bars.bottom)
            for (id in intArrayOf(R.id.project, R.id.undo, R.id.gear)) findViewById<View>(id).updateLayoutParams<ViewGroup.MarginLayoutParams> { topMargin = bars.top + (4 * d).toInt() }
            cropper.above = bars.top + (48 * d).toInt()
            WindowInsetsCompat.CONSUMED
        }
        player = ExoPlayer.Builder(this).build()
        player.addAnalyticsListener(playerLog)
        player.setVideoFrameMetadataListener { us, _, _, _ -> handed = us }
        playerView = findViewById(R.id.player)
        playerView.player = player
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) frameLog.set("playback", "video") else { frameLog.clear("playback"); frameLog.flush() }
                if (isPlaying && heldAt > 0) { Log.i(TAG, "shutter: playing ${now() - heldAt} ms after the clip began, ${now() - pressedAt} ms after the press"); heldAt = 0 }
                if (onResult) return
                showPlaying(isPlaying)
                if (isPlaying) { Log.i(TAG, "play: strip from ${player.currentPosition} ms, f${currentFrame()}"); strip.postOnAnimation(followPlayback) } else if (!trimming) rest()
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state != Player.STATE_ENDED) return
                if (began != null && !onResult) endClip()
                player.pause() // or it goes on by itself after the next seek: resting on the last frame then played that frame over and over
            }
            override fun onPositionDiscontinuity(o: Player.PositionInfo, n: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) jumps++
                if (onResult || trimming) return
                if (reason == Player.DISCONTINUITY_REASON_SEEK && !userScrubbing && !player.isPlaying) {
                    snapToFrame(); centerOn(currentFrame())
                }
                showPosition()
            }
            override fun onPlayerError(error: PlaybackException) = Log.e(TAG, "player: ${error.errorCodeName}", error).let {}
            override fun onRenderedFirstFrame() {
                Log.i(TAG, "player: first frame on screen, ${sinceOpen()}")
                playerView.setKeepContentOnPlayerReset(true) // from here on, going between the strip and the result never shows black
            }
        })
        strip = findViewById(R.id.timeline)
        result = findViewById(R.id.result)
        shutter = findViewById(R.id.shutter)

        setUpStrip()
        wheel = ZoomWheel(findViewById(R.id.zoom_wheel), Timeline.LEVELS.size) { zoomTo(it) }
        wheel.show(timeline.zoom)
        findViewById<RecyclerView>(R.id.zoom_wheel).addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING) frameLog.set("wheel", "turning")
                else if (state == RecyclerView.SCROLL_STATE_IDLE) {
                    Log.i(TAG, "zoom: at %.2f, haptics so far %s".format(Locale.US, wheel.zoom, wheel.felt))
                    frameLog.clear("wheel"); frameLog.flush()
                }
            }
        })
        setUpResult()
        setUpShutter()
        setUpCrop()
        madeButton.foreground = progress
        for (v in listOf<View>(playerView, playButton, cropper)) v.setOnClickListener { play() }
        findViewById<View>(R.id.project).run {
            setOnClickListener { showProjects() }
            setOnLongClickListener { showInfo(); true }
        }
        madeButton.setOnClickListener { showMade() }
        undoButton.setOnClickListener { undo() }
        findViewById<View>(R.id.gear).setOnClickListener { haptics.play(Feel.DETENT); openSettings() }
        addButton.setOnClickListener { askToAdd() }
        files.onAdd = ::askToAdd; files.onTab = ::tapTab
        binButton.setOnClickListener { removeClip() }
        layersButton.setOnClickListener { haptics.play(Feel.DETENT); result.layers = !result.layers; focus(true); refresh() }
        ways.haptics = haptics; ways.onChange = { refresh() }
        ways.hold(saveButton, ::waysToSave)
        saveButton.setOnClickListener { if (!stopWork()) waysToSave()?.let { ways.open(saveButton, it) } }
        card.onRetry = { s -> s.project?.let { tryAgain(it, s.job) } }
        card.onShare = { s -> share(Uri.parse(s.file), "video/mp4") }
        onBackPressedDispatcher.addCallback(this, back)
        Work.listener = showWork
        Work.running?.let(showWork)

        Log.i(TAG, "app: launch ${intent?.action} ${intent?.data}")
        val incoming = if (intent?.action == Intent.ACTION_SEND_MULTIPLE) IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else listOfNotNull(intent?.data ?: IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        savedInstanceState?.let { adding = it.getBoolean(ADDING); naming = it.getString(NAMING) }
        // Android ended the app in the background and the user came back to it: go on where they were.
        val left = savedInstanceState?.getString(SESSION)?.let(sessions::load) ?: Work.running?.project?.takeIf { incoming.isEmpty() }?.let(sessions::load) // or the window was closed over its work
        if (left != null) { Log.i(TAG, "project: ${left.id} Android had ended the app"); restoreSession(left) }
        else if (incoming.isNotEmpty()) {
            if (intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) incoming.forEach(::keepAccess)
            newProject(incoming, null)
        } else showStart()
        refresh()
        showNewest()
        Sessions.io.execute { // did the app end in the middle of an export?
            if (Work.running == null) Work.clean(this)
            sessions.cutShort()?.let { s -> runOnUiThread {
                Log.w(TAG, "project: ${s.id} work on ${s.name} was cut short")
                say(getString(R.string.cut_short, s.name))
            } }
            if (!songsTidied) { songsTidied = true; runCatching { sessions.tidySongs(songs) }.onFailure { Log.w(TAG, "song: not tidied: $it") } }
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
        out.putBoolean(ADDING, adding); out.putString(NAMING, naming)
    }

    override fun onDestroy() {
        if (Work.listener === showWork) Work.listener = null
        frameLog.stop()
        mixer.shutdown(); lanes.shutdown()
        mixRun++; openRun++ // a mix or a probe still running throws its result away
        resultPlayer?.exo?.release()
        player.release()
        super.onDestroy()
    }

    // ---- open + probe -------------------------------------------------------------------------

    /** A new project of the videos [all], the first one on screen at once and the others as soon as they are read. */
    private fun newProject(all: List<Uri>, name: String?) { toAdd = all.drop(1); open(all[0], title = name) }

    /** Open a project: a new one of the video [u], or [saved], and once its videos are read put its edit on them. */
    private fun open(u: Uri?, saved: SavedSession? = null, title: String? = null) {
        keepSession("another project opened")
        hideStart()
        val run = ++openRun
        opening = true; coming = saved
        if (again?.first != saved?.id) again = null
        sessionId = null; sessionText = null; removed = null
        createdMs = saved?.createdMs ?: System.currentTimeMillis()
        this.title = if (saved != null) saved.title else title?.trim()?.ifEmpty { null } ?: whenMade(createdMs)
        known.clear(); shelf = Thumbs.Shelf()
        if (saved != null) saved.all.forEach { known[it.id] = Video(it.id, Uri.parse(it.video), it.name, it.frame) } else known[0] = Video(0, u!!, "video")
        val first = known[saved?.open] ?: known.values.first()
        video = first
        playerView.setKeepContentOnPlayerReset(false) // the last video's picture goes
        result.whole = 0; result.loudness = emptyMap()
        show(Studio(LongArray(0)))
        note.isVisible = false
        known.values.forEach { v -> nameOf(v.uri)?.let { v.name = it } } // MediaStore makes the final name file-system safe
        showName()
        openedAt = now()
        Log.i(TAG, "video: open ${first.uri} as '${first.base}' (${contentResolver.getType(first.uri)})${if (known.size > 1) ", one of ${known.size}" else ""}")
        load(first, null)
        refresh()
        thread(name = "probe") {
            // The others at the same time: a project of several is there when the slowest is read.
            val others = known.values.filter { it !== first }.map { v -> v to java.util.concurrent.FutureTask { read(v.uri) }.also { thread(name = "probe-${Tints.letter(v.id)}") { it.run() } } }
            val reads = listOf(first to read(first.uri)) + others.map { (v, r) -> v to r.get() }
            runOnUiThread {
                if (run != openRun) return@runOnUiThread
                reads.forEach { (v, r) -> v.take(r) }
                val p = first.probe
                if (saved != null && saved.all.size > 1 && saved.all.any { f -> known.getValue(f.id).probe?.let(f::matches) != true }) { // cut from another video, its clips would be wrong
                    val bad = saved.all.first { f -> known.getValue(f.id).probe?.let(f::matches) != true }
                    Log.w(TAG, "project: ${saved.id} left alone: ${bad.name} is not the video it was")
                    closeProject(); say(getString(R.string.session_other_video, bad.name))
                    return@runOnUiThread
                }
                if (p == null) say(getString(R.string.failed_probe))
                else { result.whole = p.pts.last() + Export.frameUs(p.pts); show(Studio(listOf(Studio.Reel(first.id, p.pts)))) }
                first.timeline.zoomTo(wheel.zoom)
                strip.adapter?.notifyDataSetChanged()
                if (p != null) { result.scale = pxPerUs(timeline.zoom); makeThumbs(first) }
                refresh()
                if (p != null) { centerOn(currentFrame()); strip.post { requestThumbs() } }
                applyLaneStyle()
                if (p != null && saved != null) resumeSession(saved, p)
                opening = false; coming = null
                keepSession("opened")
                toAdd.let { all -> toAdd = emptyList(); if (p != null && all.isNotEmpty()) addVideos(all, stay = true) }
                songToAdd?.let { songToAdd = null; if (p != null) addSong(it) }
                again?.let { (id, job) -> again = null; if (id == sessionId) doJob(job) }
            }
        }
    }

    private fun nameOf(u: Uri): String? = runCatching { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } }.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/')

    /** What is read of a video, off the main thread. */
    private class Read(val probe: Export.Probe?, val path: String?, val bytes: Long)
    private fun read(u: Uri): Read {
        // A fresh input URL for each run: FFmpegKit's SAF ids are single-use.
        val p = runCatching {
            val streams = engine.ffprobe(Export.probeStreamsArgs(engine.input(this, u)))
            Log.i(TAG, "video: streams\n$streams")
            Export.parseProbe(streams, engine.ffprobe(Export.probeFramesArgs(engine.input(this, u))))
        }.onFailure { Log.e(TAG, "probe: failed", it) }.getOrNull()
        Log.i(TAG, (p?.run { "probe: ${pts.size} frames %.3f fps, short side $shortSide, $hwDecoder, audio=$hasAudio, rotation $rotation, %d..%d us".format(fps, pts.first(), pts.last()) +
            ", created ${creationUs?.let(Taken::iso) ?: "?"}${if (androidRecorder) " (camera stamp = stop; started ${Taken.start(this)?.let(Taken::iso)})" else ""} (UTC${utcOffsetMinutes?.let { "%+d min".format(it) } ?: " offset ?"})" +
            (origin?.let { o -> ", artifact: ${o.kind} of ${o.path ?: o.source}, clips ${o.clips.joinToString { "f${it.first}..f${it.last}" }}" } ?: "") } ?: "probe FAILED") + ", ${sinceOpen()}")
        p?.let { probes[u.toString()] = it }
        return Read(p, fullPath(u), Library.sizeOf(this, u, 0))
    }
    private fun Video.take(r: Read) { probe = r.probe; path = r.path; bytes = r.bytes; timeline = Timeline(r.probe?.pts ?: LongArray(0)) }

    /** Tiny exact frames at half the tile's pixel size (even sizes for FFmpeg), for video [v] once it is on the strip. */
    private fun makeThumbs(v: Video) {
        val p = v.probe ?: return
        if (v.thumbs != null) return
        fun make() { v.thumbs = Thumbs(engine, { engine.input(this, v.uri) }, p, tileWidth / 4 * 2, strip.height / 4 * 2, shelf, v.id) { runOnUiThread { if (video === v) showNewThumbs() } } }
        // Read before the screen was first laid out (a dark or locked phone): only then is it known how high they are.
        if (strip.height > 0) make() else strip.doOnNextLayout { if (video === v && v.thumbs == null) { make(); strip.post { requestThumbs() } } }
    }

    /** No project is open: back to all of them. */
    private fun closeProject() {
        openRun++; opening = false; coming = null; sessionId = null; sessionText = null; removed = null; toAdd = emptyList()
        video = null; known.clear(); result.whole = 0; result.loudness = emptyMap(); loaded = null
        show(Studio(LongArray(0))); player.stop(); player.clearMediaItems(); strip.adapter?.notifyDataSetChanged(); refresh()
        showStart()
    }

    // ---- several videos -----------------------------------------------------------------------

    /** Picked while the project was still being read. */
    private var toAdd: List<Uri> = emptyList()

    private fun askToAdd() { if (began != null) return; haptics.play(Feel.DETENT); pause(); adding = true; pickVideos() }

    /** More videos for this project: they are on the row as soon as all are read, and the first of them on the strip, unless it is to [stay]. One that is in it already is only gone to. */
    internal fun addVideos(all: List<Uri>, stay: Boolean = false) {
        if (opening || probe == null) { toAdd = toAdd + all; return }
        val run = openRun; val started = now()
        val new = all.distinct().filter { u -> videos.none { it.uri == u } }
        if (new.isEmpty()) { switchTo(videos.first { it.uri == all[0] }); return }
        thread(name = "add") {
            val reads = new.map { u -> u to java.util.concurrent.FutureTask { read(u) }.also { thread(name = "probe-more") { it.run() } } }.map { (u, r) -> Triple(u, nameOf(u) ?: "video", r.get()) }
            runOnUiThread {
                if (run != openRun || isDestroyed) return@runOnUiThread
                val hdr = videos.first().probe!!.hdr; var first: Video? = null; val added = mutableListOf<String>()
                for ((u, name, r) in reads) {
                    val p = r.probe
                    if (p == null || p.pts.isEmpty()) { haptics.play(Feel.FAILED); say(getString(R.string.video_unreadable, name)); continue }
                    if (p.hdr != hdr) { haptics.play(Feel.FAILED); say(getString(if (p.hdr) R.string.video_hdr else R.string.video_not_hdr, name)); continue } // their colours would have to be converted
                    val v = Video((known.keys.maxOrNull() ?: -1) + 1, u, name); v.take(r); known[v.id] = v
                    studio.addReel(Studio.Reel(v.id, p.pts)); added += "${Tints.letter(v.id)} $name"
                    if (first == null) first = v
                }
                Log.i(TAG, "video: ${added.size} of ${new.size} added in ${now() - started} ms: ${added.joinToString()}")
                if (first == null) return@runOnUiThread
                haptics.play(Feel.DETENT)
                if (began == null && !stay) switchTo(first!!)
                edited("${added.size} videos added")
                applyLaneStyle()
            }
        }
    }

    /** A tab was tapped: to that video, or if it is there already, everything about it. */
    private fun tapTab(id: Int) {
        val v = known[id] ?: return
        if (began != null) { haptics.play(Feel.STOP); return } // a clip is of one video
        if (v === video && !onResult) showDetails(v) else { haptics.play(Feel.RIDGE); if (v === video) showDetails(v) else switchTo(v) }
    }

    /** Video [v] on the strip and in the preview, where it was left. */
    internal fun switchTo(v: Video) {
        picked?.let { id -> if (studio.rows.firstOrNull { it.id == id }?.let { it.file != v.id } == true) { picked = null; result.picked = null } }
        focus(false, v)
        go(v)
    }

    /**
     * The strip goes to [v], at [frame] or where it was left there. While the result is looked at the strip only follows: its own player,
     * unseen, stays until it is needed ([parkPlayer]).
     */
    private fun go(v: Video, frame: Int? = null) {
        if (v === video) { frame?.let { if (!onResult) player.seekTo(Export.ms(pts, it)); centerOn(it) }; return }
        val started = System.nanoTime()
        val zoom = timeline.zoom
        video?.let { it.frame = stripFrame() }
        strip.stopScroll()
        video = v
        v.timeline.zoomTo(zoom)
        val f = (frame ?: v.frame).coerceIn(0, v.timeline.last)
        if (!onResult) { load(v, f); result.scale = pxPerUs(zoom) }
        strip.adapter?.notifyDataSetChanged()
        makeThumbs(v)
        centerOn(f); strip.post { requestThumbs() }
        applyLaneStyle()
        refresh(keep = !onResult)
        Log.i(TAG, "view: video ${Tints.letter(v.id)} at f$f, %.1f ms%s".format(Locale.US, (System.nanoTime() - started) / 1e6, if (onResult) ", with the result" else ""))
    }

    /** What [player] plays, at [frame] if it is known. */
    private var loaded: Video? = null
    private fun load(v: Video, frame: Int?) {
        loaded = v
        val item = MediaItem.fromUri(v.uri)
        if (frame == null) player.setMediaItem(item) else player.setMediaItem(item, Export.ms(v.probe!!.pts, frame))
        player.prepare()
    }

    /** Take [v] out of the project, with its clips. */
    private fun removeVideo(v: Video) {
        if (!several || began != null) return
        haptics.play(Feel.GONE)
        picked = null; result.picked = null
        focus(false)
        studio.removeReel(v.id)
        if (video === v) go(videos.first())
        result.show(0)
        edited("video ${Tints.letter(v.id)} removed")
        say(getString(R.string.video_removed, v.name))
    }

    /** All of [v] as one clip at the end. */
    private fun useAll(v: Video) {
        if (began != null) return
        haptics.play(Feel.CUT)
        val id = studio.add(0, v.probe!!.pts.lastIndex, v.id)
        result.show(studio.start(studio.block(id)))
        edited("${studio.label(studio.block(id))} cut, all of it")
    }

    // ---- where the app starts ------------------------------------------------------------------

    private var start: View? = null
    internal val starting get() = start?.isVisible == true

    /** The projects, over everything: what Crops opens on. */
    private fun showStart() {
        val v = start ?: findViewById<android.view.ViewStub>(R.id.start_stub).inflate().also { s ->
            start = s
            ViewCompat.setOnApplyWindowInsetsListener(s) { _, all ->
                val bars = all.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
                s.updatePadding(bars.left, bars.top, bars.right, bars.bottom); all
            }
            s.findViewById<RecyclerView>(R.id.start_list).run {
                layoutManager = LinearLayoutManager(context); adapter = rows; addItemDecoration(lines()); itemAnimator = null
            }
            s.findViewById<View>(R.id.start_settings).setOnClickListener { openSettings() }
            val name = s.findViewById<android.widget.EditText>(R.id.start_name)
            fun begin() { naming = name.text.toString(); pickVideos() }
            s.findViewById<View>(R.id.start_new).setOnClickListener { begin() }
            name.setOnEditorActionListener { _, _, _ -> begin(); true }
            ViewCompat.requestApplyInsets(s)
        }
        v.isVisible = true
        findViewById<View>(R.id.screen).visibility = View.INVISIBLE // nothing of it is drawn
        v.findViewById<TextView>(R.id.start_name).hint = getString(R.string.name_or, whenMade(System.currentTimeMillis()))
        listProjects()
    }

    private fun hideStart() {
        val v = start?.takeIf { it.isVisible } ?: return
        v.isVisible = false
        v.findViewById<TextView>(R.id.start_name).run { text = ""; clearFocus(); getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0) }
        findViewById<View>(R.id.screen).visibility = View.VISIBLE
    }

    private fun lines() = com.google.android.material.divider.MaterialDividerItemDecoration(this, RecyclerView.VERTICAL).apply {
        dividerColor = getColor(R.color.raised); isLastItemDecorated = false; dividerInsetStart = (16 * d).toInt(); dividerInsetEnd = dividerInsetStart
    }

    /** Another result on screen: of a video just opened, or of a project taken up again. */
    private fun show(s: Studio) {
        cropper.show(0, 0, null, open = false); cropButton.isSelected = false
        studio = s; picked = null; began = null; shutter.state = Shutter.State.READY
        mixRun++; mixed = false; mix = null
        resultPlayer?.clear()
        focus(false)
        result.studio = s; result.picked = null; result.growing = null; result.layers = false; result.adding = null; result.show(0)
        showSong()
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
            if (v.paddingLeft != pad) { v.setPadding(pad, 0, pad, 0); centerOn(stripFrame()) }
        }
        strip.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_DRAGGING && !userScrubbing) {
                    userScrubbing = true // first: the strip is the finger's now, no player's
                    focus(false)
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
                    Log.i(TAG, "scrub: strip f$scrubFrom -> f${currentFrame()} in ${now() - scrubAt} ms, $scrubSeeks seeks")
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
        val taps = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent) = tapStrip(e.x)
        }).apply { setOnDoubleTapListener(null) } // two quick taps are two taps
        strip.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                pinch.onTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_DOWN && takeGrip(e.x)) return true
                return taps.onTouchEvent(e) || e.pointerCount > 1
            }
            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) { if (grip != null) dragGrip(e) else pinch.onTouchEvent(e) }
        })
    }

    internal fun currentFrame() = if (pts.isEmpty()) 0 else Export.frameAt(pts, player.currentPosition)

    /** The frame the strip stands at. It follows the result while that is looked at; [player] then waits elsewhere, unseen. */
    internal fun stripFrame() = if (onResult) centred else currentFrame()
    private var centred = 0
    /** The result's frame that the strip last went to. */
    private var followed: Int? = null

    /** The strip shows where in the videos the result is: along a clip, and with a jump at each cut, maybe to another video. Over black it stays. */
    private fun followStrip() {
        val f = frameSeen() ?: return; val file = studio.fileAt(resultTime())
        if (f == followed && file == video?.id) return
        followed = f
        if (file == video?.id) centerOn(f) else known[file]?.let { go(it, f) }
    }
    private fun resultTime() = result.position.coerceAtMost(studio.length - 1)

    /** The strip's player goes where the strip is, so that it can take over from there. */
    private fun parkPlayer() { video?.let { if (loaded !== it && it.probe != null) { load(it, centred); return } }; if (pts.isNotEmpty() && currentFrame() != centred) player.seekTo(Export.ms(pts, centred)) }

    /** The frame the centre playhead points at, from the strip's scroll position. */
    internal fun frameUnderPlayhead(): Int? {
        val cx = strip.width / 2f
        val child = strip.findChildViewUnder(cx, strip.height / 2f) ?: return null
        val tile = strip.getChildAdapterPosition(child).takeIf { it >= 0 } ?: return null
        return timeline.frameAt(tile, ((cx - child.left) / tilePx).toFloat())
    }

    private fun scrubTo(frame: Int) {
        val target = Export.ms(pts, frame)
        if (target != player.currentPosition) { player.seekTo(target); scrubSeeks++ }
        showPosition()
    }

    /** Scroll the strip so [frame] sits under the playhead. */
    internal fun centerOn(frame: Int) {
        if (pts.isEmpty()) return
        centred = frame
        val (tile, fraction) = timeline.positionOf(frame)
        (strip.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(tile, -(fraction * tilePx).roundToInt())
    }

    private val followPlayback = object : Runnable {
        override fun run() {
            if (!player.isPlaying || userScrubbing || onResult) return
            centerOn(currentFrame()); showPosition()
            strip.postOnAnimation(this)
        }
    }

    /** The time of the last frame [player] handed to the screen; written on its playback thread. */
    @Volatile internal var handed = C.TIME_UNSET
        private set
    private var jumps = 0

    /**
     * Paused: park on the frame the picture stops at, which is a little ahead of the clock ([Export.restingFrame]); going to the
     * clock's frame was a visible step back. The playback thread may hand over one more before it hears of the pause: ask behind it.
     */
    private fun rest() {
        if (player.playWhenReady) return snapToFrame() // not paused: waiting for data after a jump
        val jump = jumps
        player.settled {
            if (isDestroyed || pts.isEmpty() || player.isPlaying || onResult || trimming || userScrubbing || jump != jumps) return@settled
            val f = Export.restingFrame(pts, player.currentPosition, handed); val target = Export.ms(pts, f)
            Log.i(TAG, "pause: strip ${player.currentPosition} ms, f${currentFrame()} by the clock, f$f on screen")
            if (target != player.currentPosition) player.seekTo(target)
        }
    }

    /** Park exactly on the frame on screen, so the frame you see is the frame you mark. */
    private fun snapToFrame() {
        if (pts.isEmpty() || onResult) return
        val target = Export.ms(pts, currentFrame())
        if (target != player.currentPosition) player.seekTo(target)
    }

    /** The strip's tile width at the current zoom, exact. Whole tiles differ by a pixel so that the strip stays exact. */
    private val tilePx get() = tileWidth * timeline.tileScale
    private fun tileWidth(i: Int): Int {
        val left = Math.round(i * tilePx).toInt()
        if (i < timeline.tileCount - 1) return Math.round((i + 1) * tilePx).toInt() - left
        // The last one is only as wide as what was filmed: the strip ends where the video does, and can't be dragged past it.
        val end = timeline.edge(pts.size).let { it.first + it.second.toDouble() }
        return (Math.round(end * tilePx).toInt() - left).coerceAtLeast(1)
    }

    /** Screen x of the strip's position 0, from any tile on screen: position p is at this + p * [tilePx]. */
    private fun stripOrigin(rv: RecyclerView): Double? {
        val ref = rv.getChildAt(0) ?: return null
        val tile = rv.getChildAdapterPosition(ref).takeIf { it >= 0 } ?: return null
        return if (ref.width == 0 || timeline.tileCount == 0) null else ref.left - Math.round(tile * tilePx).toDouble()
    }

    /** The result's scale: the same as the strip's, one ring turns both. */
    private fun pxPerUs(z: Float) = tileWidth / Timeline.tileUs(z.coerceIn(0f, Timeline.LEVELS.lastIndex.toFloat()), Export.frameUs(pts))

    /** The zoom after pinching by [factor] from [z]. */
    private fun pinchZoom(z: Float, factor: Float) = Export.frameUs(pts).let { Timeline.zoomFor(Timeline.tileUs(z, it) / factor, it) }

    /** Zoom the strip, a little on every frame while the ring turns. New tiles are only needed when the level changes. */
    internal fun zoomTo(z: Float) {
        if (pts.isEmpty()) { timeline.zoomTo(z); return }
        val f = stripFrame()
        val from = timeline.level
        result.scale = pxPerUs(z)
        if (timeline.zoomTo(z)) {
            Log.i(TAG, "zoom: ${if (timeline.level > from) "in" else "out"}: 1 tile = ${timeline.levelLabel()} at f$f")
            strip.adapter?.notifyDataSetChanged()
            strip.post { requestThumbs() }
        }
        centerOn(f)
    }

    // ---- audio lane ---------------------------------------------------------------------------

    /** The audio lane's look, chosen in Settings: [LANE_EVENTS] (default), [LANE_AREA] (loudness area), [LANE_BARS] or [LANE_LINE] (peak level). */
    internal fun laneStyle() = androidx.preference.PreferenceManager.getDefaultSharedPreferences(this).getString(LANE_KEY, LANE_DEFAULT)!!

    /** Load what the chosen lane needs (once per video, off the UI thread), then redraw the strip. */
    internal fun applyLaneStyle() {
        val now = video ?: return
        strip.invalidate()
        result.plainLoudness = laneStyle() == LANE_AREA
        val data = if (laneStyle().let { it == LANE_AREA || it == LANE_EVENTS }) "loudness" else "peaks" // bars and line both draw the peaks
        loadLane(now, data)
        if (data == "loudness") for (v in videos) loadLane(v, data) // the result shows theirs too
    }

    /** One video's sound is read at a time, that of the one on the strip first. */
    private val lanes = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "lane") }

    private fun loadLane(v: Video, data: String) {
        if (v.probe?.hasAudio != true || (data == "peaks" && v.wave != null) || (data == "loudness" && v.loudness != null) || !v.loading.add(data)) return
        val u = v.uri; val run = openRun
        lanes.execute {
            if (run != openRun) return@execute
            val started = now()
            if (data == "peaks") {
                // FFmpeg decodes the audio to PCM straight into memory; the peaks of every millisecond are kept.
                var w: Wave? = null
                val ok = engine.stream(Export.waveArgs(engine.input(this, u))) { w = Wave.read(it) }
                Log.i(TAG, "lane: peaks, ${w?.lengthMs ?: 0} ms of audio in ${now() - started} ms" + if (!ok) " (FFmpeg failed)" else "")
                runOnUiThread { v.loading.remove(data); if (w != null) { v.wave = w; strip.invalidate() } }
            } else {
                // FFmpeg's EBU R128 meter: momentary loudness every 100 ms, as text through memory.
                var l: Loudness? = null
                val ok = engine.stream(Export.loudnessArgs(engine.input(this, u))) { l = Loudness.parse(it.bufferedReader().readText()) }
                val meter = now() - started
                l?.events // the events lane's baseline and scaling, here rather than on the UI thread
                Log.i(TAG, "lane: loudness, ${l?.ms?.size ?: 0} points in $meter ms, events in ${now() - started - meter} ms" + if (!ok) " (FFmpeg failed)" else "")
                runOnUiThread { v.loading.remove(data); if (l != null) { v.loudness = l; strip.invalidate(); if (known[v.id] === v) result.loudness += v.id to l!! } }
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

    /** Hold the file name: full path, size and everything ffprobe reports for the video on screen (source or export). */
    private fun showInfo() {
        val u = uri ?: return
        thread(name = "info") {
            val rows = mutableListOf<Pair<String, String>>()
            rows += getString(R.string.path) to (fullPath(u) ?: u.toString())
            runCatching { contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null } }
                .getOrNull()?.let { rows += getString(R.string.file_size) to android.text.format.Formatter.formatFileSize(this, it) + " ($it bytes)" }
            runCatching { rows += Export.info(engine.ffprobe(Export.infoArgs(engine.input(this, u)))) }.onFailure { Log.e(TAG, "info: failed", it) }
            val text = rows.joinToString("\n\n") { (k, v) -> "$k\n$v" }
            Log.i(TAG, "info: ${rows.size} rows for $u")
            runOnUiThread {
                lastInfo = text
                val name = Library.name(this, u) ?: u.lastPathSegment ?: ""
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
    }.onFailure { Log.w(TAG, "video: path of $u: $it") }.getOrNull()

    // ---- the shutter, clips -------------------------------------------------------------------

    /** The strip's frame and the frame on screen when the shutter was pressed: what you saw is what you get. */
    private var pressed = 0
    private var pressedSeen: Int? = 0
    private var pressedOf: Video? = null
    private var pressedAt = 0L
    private var heldAt = 0L

    private fun setUpShutter() {
        shutter.onPress = {
            haptics.play(Feel.PRESS)
            strip.stopScroll() // a strip still gliding stops on the frame it shows
            pressed = stripFrame(); pressedSeen = frameSeen(); pressedOf = video; pressedAt = now()
            if (onResult) parkPlayer() // if it becomes a clip, the video has a head start
        }
        shutter.onPhoto = { photo() }
        shutter.onBegin = { beginClip() }
        shutter.onLock = { haptics.play(Feel.LOCK); player.pause(); Log.i(TAG, "shutter: locked"); refresh() }
        shutter.onEnd = { endClip() }
    }

    /** The source's frame in the preview; null over black. */
    private fun frameSeen(): Int? = if (onResult) studio.frameAt(resultTime())?.first else currentFrame()

    private fun photo() {
        val f = pressedSeen ?: return
        haptics.play(Feel.PHOTO)
        findViewById<View>(R.id.flash).run { alpha = 0.9f; animate().alpha(0f).setDuration(180) }
        snapshot(f, pressedOf ?: return)
    }

    /** The shutter is held: a clip begins at the frame that was there, and the video plays into it. */
    private fun beginClip() {
        haptics.play(Feel.BEGIN)
        heldAt = now()
        if (cropper.open) cropping(false)
        focus(false)
        pressedOf?.let { if (it !== video) go(it, pressed) } // the result went on to another video meanwhile
        picked = null; result.picked = null
        began = pressed; result.growingOf = video!!.id
        Log.i(TAG, "clip: #${studio.nextId} begun at f$pressed")
        if (!player.isPlaying) player.play() else heldAt = 0
        refresh()
    }

    /** The clip ends at the frame on screen; that may as well lie before the one it began at. */
    internal fun endClip() {
        val from = began ?: return
        val to = if (player.isPlaying) Export.restingFrame(pts, player.currentPosition, handed) else currentFrame()
        began = null; result.growing = null; shutter.state = Shutter.State.READY
        player.pause()
        if (to == from) {
            haptics.play(Feel.STOP); say(getString(R.string.too_short))
            Log.i(TAG, "clip: dropped, f$from only")
            refresh()
            return
        }
        haptics.play(Feel.CUT)
        player.seekTo(Export.ms(pts, to))
        val id = studio.add(from, to, video!!.id)
        result.show(studio.length)
        edited("${studio.label(studio.block(id))} cut, f${minOf(from, to)}..f${maxOf(from, to)} (${abs(to - from) + 1} frames)")
    }

    /** Pick clip [id], or with null let the picked one go. */
    internal fun pick(id: Int?) {
        if (id == picked || began != null) return
        haptics.play(Feel.RIDGE)
        picked = id; result.picked = id
        Log.i(TAG, "clip: picked ${id?.let { i -> studio.rows.find { it.id == i }?.let(studio::label) ?: "#$i" } ?: "nothing"}")
        refresh()
    }

    /** Its grips should be there to take: bring the strip to a clip of which neither end is in sight. */
    private fun bringToStrip(id: Int) {
        val b = studio.rows.firstOrNull { it.id == id } ?: return // the song isn't on it
        if (b.file != video?.id) { // of another video: that comes on the strip, and the white line goes to the clip
            result.show(studio.start(b))
            if (onResult) { resultPlayer?.seekTo(result.position); showPosition() } else go(known.getValue(b.file), b.video.first)
            return
        }
        if (id <= Studio.WHOLE) return
        val v = b.video; val x0 = stripOrigin(strip) ?: return
        if (edgeX(x0, v.first) in 0f..strip.width.toFloat() || edgeX(x0, v.last + 1) in 0f..strip.width.toFloat()) return
        player.seekTo(Export.ms(pts, v.first)); centerOn(v.first)
    }

    private fun removeClip() {
        val id = picked ?: return; val song = id == studio.music?.id
        if (id <= Studio.WHOLE) return
        val called = if (song) "song" else studio.label(studio.block(id))
        haptics.play(Feel.GONE)
        if (song) studio.removeMusic() else studio.remove(id)
        picked = null; result.picked = null; result.show(if (song) result.position else 0)
        edited("$called removed")
    }

    // ---- the crop: what is kept of the picture ---------------------------------------------------------

    private fun setUpCrop() {
        cropper.picture = playerView; cropper.below = (56 * d).toInt()
        cropButton.setOnClickListener { haptics.play(Feel.DETENT); cropping(!cropper.open) }
        cropper.onBegin = { studio.remember() }
        cropper.onChange = { c, caught -> video?.let { studio.crop(it.id, c) }; if (caught) haptics.play(Feel.DETENT); showPosition() }
        cropper.onEnd = {
            studio.forget()
            Log.i(TAG, "crop: ${probe?.cropped(crop)?.frame ?: "none"}, ${cropper.size()}")
            refresh()
        }
    }

    /** What is kept of the video on the strip. */
    private val crop get() = video?.let { studio.crops[it.id] }
    /** The result's shape, width by height, for a video that isn't the first: cropped to it, it leaves no black. */
    private fun shapeWanted() = videos.first().takeIf { it !== video }?.probe?.let { p -> p.upright.let { (w, h) -> (studio.crop ?: Crop.ALL).let { it.w * w / (it.h * h) } } }

    /** Unfold the frame, or fold it away: then the preview shows what will be saved. */
    private fun cropping(on: Boolean) {
        val (w, h) = probe?.upright ?: return
        cropButton.isSelected = on
        cropper.also = shapeWanted(); cropper.show(w, h, crop, on)
        refresh()
    }

    /** "1080 × 1350" and "4:5". */
    private fun cropSize() = cropper.size().let { (w, h) -> getString(R.string.crop_size, w, h) to Crop.shape(w, h) }

    private fun undo() {
        if (!studio.undo()) return
        haptics.play(Feel.GONE)
        picked = null; result.picked = null; result.show(result.position)
        if (video !in videos) { focus(false); go(videos.first()) }
        edited("undone")
    }

    /** Back first lets go of what is held: a clip begun, or picked. */
    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (ways.isVisible) { ways.close(); return }
            if (result.fold()) return
            if (cropper.open) { cropping(false); return }
            if (began == null) { pick(null); return }
            Log.i(TAG, "clip: dropped, back")
            began = null; result.growing = null; shutter.state = Shutter.State.READY; player.pause()
            refresh()
        }
    }

    // ---- trimming: the picked clip's grips on the strip --------------------------------------------

    /** The grip under the finger: true for the clip's first frame, false for its last. */
    internal var grip: Boolean? = null
        private set
    private var gripGrab = 0f; private var gripX = 0f; private var gripDown = 0f
    private var gripHome = 0; private var gripRolled = false; private var gripMoved = false
    private var gripFelt = 0L; private var gripCaught = false; private var gripBefore: Studio.Block? = null

    /** Screen x of the strip's frame edge [f], where frame f begins and the one before it ends. */
    private fun edgeX(x0: Double, f: Int) = timeline.edge(f).let { (x0 + (it.first + it.second.toDouble()) * tilePx).toFloat() }

    private fun takeGrip(x: Float): Boolean {
        val v = studio.blocks.firstOrNull { it.id == picked && it.file == video?.id }?.video ?: return false
        val x0 = stripOrigin(strip) ?: return false
        val l = edgeX(x0, v.first); val r = edgeX(x0, v.last + 1)
        val left = x < (l + r) / 2; val at = if (left) l else r
        if (abs(x - at) > 22 * d) return false
        grip = left; gripGrab = x - at; gripX = x; gripDown = x; gripMoved = false; gripRolled = false; gripCaught = false; gripBefore = studio.block(picked!!)
        return true
    }

    private fun dragGrip(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                gripX = e.x
                if (!gripMoved) {
                    if (abs(e.x - gripDown) < 4 * d) return
                    gripMoved = true
                    haptics.play(Feel.GRAB)
                    focus(false); player.pause(); strip.stopScroll()
                    gripHome = currentFrame(); trimming = true
                    player.isScrubbingModeEnabled = true
                    studio.remember()
                    gripRoll.run()
                }
                trimHere()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> letGripGo()
        }
    }

    /** The picked clip's end follows the finger, frame by frame; it catches on the white line. */
    private fun trimHere() {
        val left = grip ?: return; val id = picked ?: return
        val x0 = stripOrigin(strip) ?: return
        val x = gripX - gripGrab; val white = strip.width / 2f
        val caught = abs(x - white) < 7 * d
        val under = frameUnderPlayhead()
        val f = if (caught && under != null) under else {
            val pos = ((x - x0) / tilePx).coerceIn(0.0, timeline.tileCount - 0.001)
            val at = timeline.frameAt(pos.toInt(), (pos - pos.toInt()).toFloat())
            val edge = if (abs(edgeX(x0, at + 1) - x) < abs(edgeX(x0, at) - x)) at + 1 else at // the frame edge nearest to the finger
            if (left) edge.coerceAtMost(pts.lastIndex) else (edge - 1).coerceAtLeast(0)
        }
        val was = studio.block(id).video
        studio.trim(id, left, f)
        val now = studio.block(id).video; val end = if (left) now.first else now.last
        if (now != was) {
            val t = android.os.SystemClock.uptimeMillis()
            if (caught && !gripCaught) haptics.play(Feel.DETENT) else if (t - gripFelt >= 12) { gripFelt = t; haptics.play(Feel.RIDGE) }
            Export.ms(pts, end).let { if (it != player.currentPosition) player.seekTo(it) }
            strip.invalidateItemDecorations(); result.invalidate()
        }
        gripCaught = caught
        showTime(Export.ms(pts, end), "f$end")
    }

    /** A grip held near the side of the strip rolls it on, faster further out. */
    private val gripRoll = object : Runnable {
        var at = 0L
        override fun run() {
            if (!trimming) return
            val t = android.os.SystemClock.uptimeMillis(); val dt = (t - at).coerceIn(0, 50); at = t
            val zone = 44 * d; val w = strip.width
            val push = if (gripX < zone) (gripX - zone) / zone else if (gripX > w - zone) (gripX - w + zone) / zone else 0f
            val px = (push.coerceIn(-1f, 1f) * 900 * d * dt / 1000).toInt()
            if (px != 0) { gripRolled = true; strip.scrollBy(px, 0); trimHere() }
            strip.postOnAnimation(this)
        }
    }

    private fun letGripGo() {
        val left = grip
        grip = null
        if (!gripMoved) return
        strip.removeCallbacks(gripRoll)
        player.isScrubbingModeEnabled = false
        val home = if (gripRolled) frameUnderPlayhead() ?: gripHome else gripHome
        player.seekTo(Export.ms(pts, home)); centerOn(home)
        trimming = false
        studio.settle()
        val now = studio.block(picked!!); val was = gripBefore!!
        if (now.video == was.video) { studio.forget(); refresh(); return }
        result.show(result.position)
        edited("${studio.label(now)} ${if (left == true) "start" else "end"} trimmed, f${was.video.first}..f${was.video.last} to f${now.video.first}..f${now.video.last}")
    }

    /** A tap on a clip's mark picks it; where marks lie over each other, the next one each time. Elsewhere the strip goes to the tile. */
    private fun tapStrip(x: Float): Boolean {
        if (began != null) return false
        val x0 = stripOrigin(strip) ?: return false
        val here = studio.blocks.filter { it.file == video?.id && x >= edgeX(x0, it.video.first) && x <= edgeX(x0, it.video.last + 1) }.map { it.id }.reversed()
        if (here.isEmpty()) { focus(false); return false }
        pick(here.getOrNull(here.indexOf(picked) + 1))
        return true
    }

    // ---- what the screen says --------------------------------------------------------------------

    /** Everything around the preview, after any change. */
    private fun refresh(keep: Boolean = true) {
        val one = pickedRow(); val n = studio.blocks.size; val busy = Work.running != null; val asFilmed = studio.rows.isEmpty() && studio.crops.isEmpty()
        probe?.upright?.let { (w, h) -> cropper.also = shapeWanted(); cropper.show(w, h, crop, animate = keep) }
        files.isVisible = several
        if (several) files.show(videos.map { FileTabs.Tab(it.id, it.uri, it.base) }, video!!.id)
        addButton.isVisible = !several && pts.isNotEmpty() && began == null
        cropButton.isVisible = pts.isNotEmpty() && began == null
        undoButton.isVisible = studio.canUndo && began == null
        binButton.isVisible = (picked ?: 0) > Studio.WHOLE; madeButton.isVisible = !binButton.isVisible
        layersButton.isVisible = pts.isNotEmpty()
        shutter.isEnabled = pts.isNotEmpty(); shutter.colour = studio.colour(studio.nextId, video?.id ?: 0)
        lock.isVisible = shutter.state == Shutter.State.HELD
        hint.text = when {
            pts.isEmpty() -> ""
            shutter.state == Shutter.State.HELD -> getString(R.string.hint_held)
            shutter.state == Shutter.State.LOCKED -> getString(R.string.hint_locked)
            n == 0 -> getString(R.string.hint_start)
            else -> ""
        }
        saveTitle.text = when { busy -> getString(R.string.saving); asFilmed -> getString(R.string.compress); one != null -> getString(R.string.save_one, if (one.id > Studio.WHOLE) studio.label(one) else Tints.letter(one.file)); else -> getString(R.string.save) }
        fun seconds(us: Long) = getString(R.string.seconds, us / 1e6)
        saveSub.text = when {
            busy -> getString(R.string.tap_to_cancel)
            asFilmed -> video?.bytes?.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(this, it) } ?: ""
            one != null -> seconds(studio.end(one) - studio.start(one))
            n == 0 && several -> getString(R.string.videos_seconds, resources.getQuantityString(R.plurals.videos, videos.size, videos.size), studio.length / 1e6)
            studio.rows.isEmpty() -> cropSize().let { (size, shape) -> shape ?: size }
            n <= 1 -> seconds(studio.length)
            else -> getString(R.string.clips_seconds, n, studio.length / 1e6)
        }
        saveButton.isEnabled = busy || (pts.isNotEmpty() && began == null)
        saveButton.alpha = if (saveButton.isEnabled) 1f else 0.4f
        back.isEnabled = picked != null || began != null || ways.isVisible || result.level != null || cropper.open
        strip.invalidateItemDecorations() // marks are drawn over the tiles; the tiles themselves don't change
        result.invalidate()
        showPosition()
        if (keep) keepSession("edited")
    }
    /** The picked clip, or whole video; not the song. */
    private fun pickedRow() = picked?.let { id -> studio.rows.firstOrNull { it.id == id } }

    private fun showPosition() {
        if (trimming) return
        if (pts.isEmpty()) { showTime(0, ""); return }
        if (cropper.open) cropSize().let { (size, shape) -> show(time, size, "0000 × 0000"); show(timeSub, shape ?: getString(R.string.crop_free), "00:00") }
        if (onResult) { followStrip(); showTime(result.position / 1000, getString(R.string.of, fmt(studio.length / 1000))); return }
        val f = currentFrame()
        val from = began
        if (from != null) result.growing = pts[maxOf(from, f)] - pts[minOf(from, f)]
        else if (studio.blocks.isEmpty()) result.show((studio.wholes.firstOrNull { it.file == video?.id }?.offset ?: 0) + player.currentPosition * 1000)
        showTime(Export.ms(pts, f), "f$f", "f${pts.lastIndex}")
    }

    /** Digits are all as wide as each other, and each field has room for the longest it can get: the text changes on every frame without a new layout. */
    private fun showTime(ms: Long, sub: String, longest: String = sub) {
        if (cropper.open) return // the pill says the crop's size
        val end = maxOf(ms, pts.lastOrNull()?.div(1000) ?: 0, studio.length / 1000)
        show(time, fmt(ms), fmt(end)); show(timeSub, sub, longest)
    }

    private val DIGIT = Regex("\\d") // as wide as each other, but some sit closer to the point: room for the widest
    private fun show(v: TextView, text: String, room: String) {
        if (v.tag != room.length) { v.tag = room.length; v.updateLayoutParams { width = kotlin.math.ceil(v.paint.measureText(room.replace(DIGIT, "0"))).toInt() } }
        if (!v.text.contentEquals(text)) v.text = text
    }

    private val quiet = Runnable { note.isVisible = false }

    /** Tell [text] over the preview for a while, with a way to share the file it is about. */
    internal fun say(text: String, file: Uri? = null, type: String = "video/mp4") {
        Log.i(TAG, "says: $text")
        if (starting) { Snackbar.make(start!!, text, Snackbar.LENGTH_LONG).setAnchorView(R.id.start_name).show(); return }
        findViewById<TextView>(R.id.note_text).run { this.text = text; requestLayout() }
        findViewById<View>(R.id.note_share).run { isVisible = file != null; setOnClickListener { share(file!!, type) } }
        note.isVisible = true
        note.removeCallbacks(quiet)
        note.postDelayed(quiet, if (file != null || text.length > 40) 5000 else 2000)
    }

    /** Look at a file in another app, picked in Android's own list; Crops, which has its own button, isn't in it. The address leads that app to the file, its name and its full path. */
    private fun openElsewhere(f: Library.Item, type: String) {
        Log.i(TAG, "made: ${f.name} to another app")
        startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(f.uri, type).putExtra(Intent.EXTRA_TITLE, f.name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(componentName)))
    }

    private fun share(file: Uri, type: String) = startActivity(Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, file).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))

    // ---- save ---------------------------------------------------------------------------------

    /**
     * Save the picked clip without the song, else the whole result; with nothing cut and no song, a smaller copy of the video. With [preset] it
     * is made small in the same run. Editing can go on meanwhile.
     */
    internal fun save(preset: Compress.Preset? = null) {
        val one = pickedRow()
        doJob(when {
            one != null && one.id <= Studio.WHOLE && one.heard && one.volume == Studio.FULL -> { // one of several whole videos: as if it were alone
                if (preset != null) newJob(preset, of = one.file) else if (studio.crops[one.file] != null) newJob(null, clips = listOf(Clip(1, one.video.first, one.video.last, one.file))) else return
            }
            one != null && studio.whole(one) && one.heard && one.volume == Studio.FULL -> newJob(preset, clips = studio.clips.filter { it.id == one.id })
            one != null -> newJob(preset, rows = listOf(one.copy(offset = one.offset - studio.start(one), seen = true)))
            studio.rows.isEmpty() -> if (preset != null) newJob(preset) else if (studio.crop != null) newJob(null, clips = listOf(Clip(1, 0, pts.lastIndex))) else return // one clip: all of it
            studio.plain && studio.blocks.isNotEmpty() -> newJob(preset, clips = studio.clips)
            else -> newJob(preset, rows = studio.rows, music = studio.music)
        })
    }

    /** A new piece of work, with a copy of what it is about: an export of [clips] or [rows], small if there is a [preset]; with neither, the whole video with [preset]. */
    private fun newJob(preset: Compress.Preset?, clips: List<Clip> = emptyList(), rows: List<Studio.Block> = emptyList(), music: Studio.Music? = null, of: Int? = null): SavedSession.Job {
        val used = (clips.map { it.file } + rows.map { it.file } + listOfNotNull(of)).toSet()
        // Of several videos it keeps which: the first of those gives the shape. Made of one of them, it is called after that one.
        val films = if (!several && videos.first().id == 0) emptyList() else videos.filter { !several || it.id in used }.map(::film)
        return SavedSession.Job(newId(), System.currentTimeMillis(), preset?.id, clips, rows,
            listOf(SavedSession.Stage(if (clips.isNotEmpty() || rows.isNotEmpty()) SavedSession.EXPORT else SavedSession.COMPRESS)), music, studio.crop, films, if (films.size > 1) projectTitle() else null)
    }
    private fun film(v: Video) = v.probe!!.pts.let { SavedSession.Film(v.id, v.uri.toString(), v.name, v.path, it.size, it.last(), studio.crops[v.id], if (v === video) stripFrame() else v.frame) }

    /** Do [job] on the open video: a new one, or one of its project's that didn't end well. */
    private fun doJob(job: SavedSession.Job) {
        // An old job may need a video that was taken out since: it is read again.
        val all = job.films.ifEmpty { listOf(film(videos.firstOrNull { it.probe != null } ?: return)) }.map { f ->
            known[f.id]?.takeIf { v -> v.probe?.let(f::matches) == true } ?: Video(f.id, Uri.parse(f.video), f.name).also { it.take(read(it.uri)); if (it.probe?.let(f::matches) != true) { say(getString(R.string.session_other_video, f.name)); return } }
        }
        if (job.preset?.let { x -> all.any { Compress.preset(x).unavailable(it.probe!!) != null } } == true) return
        if (sessionId == null) { removed = null; keepSession("something is made of it") }
        startWork(sessionId, job, all.map { Work.Source(it.uri, it.path, it.base, it.probe!!, it.id) })
    }

    private fun startWork(project: String?, job: SavedSession.Job, source: List<Work.Source>) {
        pause() // the phone's decoders are for the work
        if (!Work.start(this, project, job, source)) { say(getString(R.string.busy)); return }
        startedAt = now()
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            askToNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    private var startedAt = 0L

    /** Save cancels while something is being made. False if nothing is; the second half of a double tap doesn't count. */
    private fun stopWork(): Boolean {
        if (Work.running == null) return false
        if (now() - startedAt > 500) { haptics.play(Feel.GONE); Work.cancel() }
        return true
    }

    /**
     * What Save offers: the original, and the presets switched on in Settings, biggest file first; with nothing cut only those, for the
     * whole video. One that can't take this video, or adds nothing, says why;
     * one that ran before says how long it will take.
     */
    private fun waysToSave(): List<SaveMenu.Way>? {
        if (probe == null) return null
        if (Work.running != null) return null // then the button cancels
        val one = pickedRow(); val whole = one != null && one.id <= Studio.WHOLE && one.heard && one.volume == Studio.FULL
        val from = (if (one != null) listOf(known.getValue(one.file)) else videos.filter { v -> !several || studio.rows.any { it.file == v.id } }).map { it.probe!!.cropped(studio.crops[it.id]) }
        val p = from.first() // it gives the shape
        val changed = if (whole) p.crop != null else studio.rows.isNotEmpty() || p.crop != null; val cut = studio.blocks.isNotEmpty() || several || p.crop != null
        val us = when { one != null -> studio.end(one) - studio.start(one); studio.rows.isNotEmpty() -> studio.length; else -> Taken.durationUs(p.pts) }
        // Whole, with other sound, it keeps the camera's own picture.
        val export = if (cut) Export.bytes(p, us) else video!!.bytes
        val on = Compress.on(this).map { x -> x to x.size(p, us) }.sortedByDescending { it.second }
        return listOfNotNull(SaveMenu.Way(getString(R.string.original), getString(R.string.original_about), export) { save() }.takeIf { changed }) +
            on.map { (x, bytes) -> SaveMenu.Way(x.name, Compress.pace(this, x)?.let { "${x.about.substringBefore(',')} · ${howLong(it * us / 1e6)}" } ?: x.about, bytes, from.firstNotNullOfOrNull { x.refused(it, whole = !changed) }) { save(x) } }
                .ifEmpty { listOf(SaveMenu.Way(getString(R.string.pick_presets), getString(R.string.pick_presets_about), null) { openSettings() }) }
    }

    /** "20 sec", "4 min", as Android writes it: a promise to the nearest five seconds, or minute. */
    private fun howLong(s: Double): String = android.icu.text.MeasureFormat.getInstance(Locale.getDefault(), android.icu.text.MeasureFormat.FormatWidth.SHORT).format(
        if (s < 57) android.icu.util.Measure((Math.ceil(s / 5) * 5).toInt().coerceAtLeast(5), android.icu.util.MeasureUnit.SECOND) else android.icu.util.Measure(Math.round(s / 60).toInt(), android.icu.util.MeasureUnit.MINUTE))

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    /** What is on screen of [Work]: which job and stage, how many of its files are saved. */
    private var shownWork: Any? = null
    private var shownSaved = "" to 0

    private val showWork: (Work.State) -> Unit = { s ->
        val stage = s.stage; val saved = s.job.stages.count { it.state == SavedSession.State.SAVED }
        if (shownWork != listOf(s.job, s.running)) { // another stage, or the end
            shownWork = listOf(s.job, s.running)
            if (s.running) { frameLog.set("work", stage.what); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            else { frameLog.clear("work"); frameLog.flush(); window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            refresh()
        }
        // Every file is news as soon as it is saved, also with the next stage still running.
        if (saved > (if (shownSaved.first == s.job.id) shownSaved.second else if (s.running) saved else 0)) newFile()
        shownSaved = s.job.id to saved
        progress.percent = if (s.running) s.percent else null
        if (s.running) note.isVisible = false
        card.show(s)
        if (!s.running) {
            if (stage.state == SavedSession.State.SAVED) haptics.play(Feel.SAVED) else if (stage.state == SavedSession.State.FAILED) haptics.play(Feel.FAILED)
            if (stage.state == SavedSession.State.CANCELLED) say(getString(R.string.cancelled))
            if (sheetOf == R.string.tab_sessions || starting) listProjects()
        }
    }

    /** How far the work is, around the button with what was made: a white line that closes. */
    private inner class Ring : android.graphics.drawable.Drawable() {
        var percent: Int? = null
            set(v) { if (field != v) { field = v; invalidateSelf() } }
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE }
        private val whole = android.graphics.Path(); private val part = android.graphics.Path()
        private val measure = android.graphics.PathMeasure()
        override fun onBoundsChange(b: android.graphics.Rect) {
            val w = 3 * d; paint.strokeWidth = w
            val l = b.left + w / 2; val t = b.top + w / 2; val r = b.right - w / 2; val e = b.bottom - w / 2; val c = 2 * 17 * d
            whole.rewind() // clockwise from the middle of the top
            whole.moveTo((l + r) / 2, t); whole.arcTo(r - c, t, r, t + c, -90f, 90f, false); whole.arcTo(r - c, e - c, r, e, 0f, 90f, false)
            whole.arcTo(l, e - c, l + c, e, 90f, 90f, false); whole.arcTo(l, t, l + c, t + c, 180f, 90f, false); whole.close()
            measure.setPath(whole, false)
        }
        override fun draw(c: android.graphics.Canvas) {
            val p = percent ?: return
            paint.color = getColor(R.color.line); c.drawPath(whole, paint)
            part.rewind(); measure.getSegment(0f, measure.length * p / 100, part, true)
            paint.color = getColor(R.color.ink); c.drawPath(part, paint)
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    // ---- log ----------------------------------------------------------------------------------------

    // ---- sheets: what was made, the projects --------------------------------------------------------

    internal val rows = ProjectRows()
    internal val tiles = MadeTiles(::showPicked)
    internal var sheet: BottomSheetDialog? = null
        private set
    /** The title of the sheet that is open, 0 for none. */
    internal var sheetOf = 0
        private set

    private fun openSheet(title: Int) {
        closeSheet()
        pause()
        rows.rows = emptyList(); tiles.rows = emptyList(); tiles.pick(null)
        sheetOf = title
        sheet = BottomSheetDialog(this).apply {
            setContentView(R.layout.sheet)
            findViewById<TextView>(R.id.sheet_title)!!.setText(title)
            val list = findViewById<RecyclerView>(R.id.list)!!
            if (title == R.string.made) {
                list.layoutManager = androidx.recyclerview.widget.GridLayoutManager(context, 3)
                val p = (13 * d).toInt(); list.setPadding(p, 0, p, p) // the tiles' own margins make it 16
                list.adapter = tiles
                buttons(false)
            } else {
                list.layoutManager = LinearLayoutManager(context)
                if (title == R.string.tab_sessions) {
                    list.addItemDecoration(lines())
                    list.adapter = rows; list.itemAnimator = null
                    findViewById<View>(R.id.sheet_quiet)!!.isVisible = false
                    button(R.id.sheet_loud, R.string.new_project) { closeSheet(); pickVideos() }
                } else list.adapter = details
            }
            behavior.skipCollapsed = true; behavior.state = BottomSheetBehavior.STATE_EXPANDED
            setOnDismissListener { if (sheet === it) { sheet = null; sheetOf = 0 } }
            show()
        }
    }

    private fun BottomSheetDialog.button(id: Int, text: Int, go: () -> Unit) = findViewById<TextView>(id)!!.run { setText(text); setOnClickListener { go() } }
    private fun BottomSheetDialog.buttons(shown: Boolean) { findViewById<View>(R.id.sheet_buttons)!!.isVisible = shown; findViewById<View>(R.id.sheet_about)!!.isVisible = shown }
    /** The list is there: if it is empty, say [why]. */
    private fun listed(empty: Boolean, why: Int) = sheet?.findViewById<TextView>(R.id.sheet_empty)?.run { isVisible = empty; setText(why) }

    /** What is known about a video, in its sheet. */
    internal val details = DetailRows()

    /** Everything about video [v]: from what is read already, and of its sound a moment later. */
    internal fun showDetails(v: Video) {
        val p = v.probe ?: return
        haptics.play(Feel.RIDGE)
        openSheet(R.string.about)
        val s = sheet!!; val name = if (several) "${Tints.letter(v.id)} ${v.base}" else v.base
        s.findViewById<TextView>(R.id.sheet_title)!!.text = name
        fun rows(sound: String) = listOfNotNull(
            getString(R.string.path) to (v.path ?: v.uri.toString()),
            getString(R.string.file_size) to getString(R.string.bytes, Formatter.formatShortFileSize(this, v.bytes), v.bytes),
            getString(R.string.length) to "%.3f s".format(Locale.US, Taken.durationUs(p.pts) / 1e6).let { if (Taken.durationUs(p.pts) >= 60_000_000) "${Ruler.label(Taken.durationUs(p.pts) / 1000, 3)} ($it)" else it },
            Taken.start(p)?.let { getString(R.string.filmed) to whenMade(it / 1000) },
            getString(R.string.picture) to listOfNotNull(codec(p.hwDecoder.removeSuffix("_mediacodec")) + if (p.hdr) " HDR" else "", getString(R.string.crop_size, p.width, p.height), getString(R.string.portrait).takeIf { p.upright.let { (w, h) -> h > w } },
                "${"%.2f".format(Locale.US, p.fps).trimEnd('0').trimEnd('.')} fps", p.bitRate?.let { "%.1f Mbit/s".format(Locale.US, it / 1e6) }).joinToString(", "),
            getString(R.string.sound) to sound)
        details.rows = rows(if (p.hasAudio) codec(p.audioCodec) else getString(R.string.no_sound))
        if (p.hasAudio) thread(name = "info") {
            val all = runCatching { Export.sound(engine.ffprobe(Export.infoArgs(engine.input(this, v.uri)))) }.onFailure { Log.e(TAG, "info: failed", it) }.getOrNull() ?: return@thread
            runOnUiThread { if (sheet === s) details.rows = rows((listOf(codec(p.audioCodec)) + all).joinToString(", ")) }
        }
        s.findViewById<View>(R.id.sheet_quiet)!!.isVisible = several
        s.button(R.id.sheet_quiet, R.string.remove) { closeSheet(); removeVideo(v) }
        s.findViewById<View>(R.id.sheet_mid)!!.isVisible = true
        s.button(R.id.sheet_mid, R.string.copy) { Library.copy(this, name, details.rows.joinToString("\n\n") { (k, x) -> "$k\n$x" }); haptics.play(Feel.DETENT) }
        s.findViewById<View>(R.id.sheet_loud)!!.isVisible = several
        s.button(R.id.sheet_loud, R.string.use_all) { closeSheet(); useAll(v) }
        Log.i(TAG, "info: ${v.path ?: v.uri}")
    }
    private fun codec(c: String) = when (c) { "h264" -> "H.264"; "" -> "?"; else -> c.uppercase(Locale.US) }

    internal fun closeSheet() { val s = sheet; sheet = null; sheetOf = 0; s?.dismiss() }

    /** The folders Crops saves into, below Download. */
    private val folders = listOf("crops", STUDIO_FOLDER, Compress.FOLDER, SNAPSHOTS)

    /** There is a new file: on the button, and in the list if it is open. */
    private fun newFile() {
        showNewest()
        if (sheetOf == R.string.made) listMade()
    }

    /** The button shows the last thing made. */
    private fun showNewest() = thread(name = "newest") {
        val all = folders.flatMap { f -> runCatching { Library.files(this, f) }.getOrDefault(emptyList()).take(1).map { f to it } }
        val (folder, item) = all.maxByOrNull { it.second.addedMs } ?: (null to null)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (item == null) { madeThumb.scaleType = ImageView.ScaleType.CENTER; madeThumb.setImageResource(R.drawable.ic_made); return@runOnUiThread }
            madeThumb.scaleType = ImageView.ScaleType.CENTER_CROP
            if (folder == SNAPSHOTS) madeThumb.load(item.uri) else madeThumb.load(item.uri) { videoFramePercent(0.5) }
        }
    }

    /** Everything Crops made, newest first. A tap picks one, to work on it, look at it in another app or share it. */
    internal fun showMade() {
        openSheet(R.string.made)
        listMade()
    }

    private fun listMade() {
        val all = folders.flatMap { folder ->
            runCatching { Library.files(this, folder) }.onFailure { Log.e(TAG, "made: list $folder", it) }.getOrDefault(emptyList()).map { f -> Made(f, tag(folder, f), folder == SNAPSHOTS) }
        }.sortedWith(compareByDescending<Made> { it.file.addedMs }.thenByDescending { android.content.ContentUris.parseId(it.file.uri) })
        tiles.rows = all
        listed(all.isEmpty(), R.string.nothing_made)
        Log.i(TAG, "made: ${all.size} files, ${all.count { it.photo }} photos")
    }

    /** How long a video is, or its size until Android's scanner has read it; and the preset it was made with. */
    private fun tag(folder: String, f: Library.Item): String {
        if (folder == SNAPSHOTS) return getString(R.string.photo)
        val length = when { f.durationMs <= 0 -> Formatter.formatShortFileSize(this, f.size); f.durationMs < 60_000 -> getString(R.string.seconds, f.durationMs / 1000f); else -> DateUtils.formatElapsedTime(f.durationMs / 1000) }
        val preset = if (folder == Compress.FOLDER) Compress.PRESETS.firstOrNull { "_${it.id}" in f.name.substringAfterLast("_compressed_") }?.name else null
        return listOfNotNull(length, preset).joinToString(" · ")
    }

    private fun showPicked(m: Made?) {
        val s = sheet?.takeIf { sheetOf == R.string.made } ?: return
        haptics.play(Feel.RIDGE)
        s.buttons(m != null)
        if (m == null) return
        s.findViewById<TextView>(R.id.sheet_about)!!.text = "${m.file.name}\n${Library.details(this, m.file)}"
        s.findViewById<View>(R.id.sheet_quiet)!!.isVisible = !m.photo
        s.button(R.id.sheet_quiet, R.string.open_in_crops) { openArtifact(m.file) }
        val type = if (m.photo) "image/png" else "video/mp4"
        s.findViewById<View>(R.id.sheet_mid)!!.isVisible = true
        s.button(R.id.sheet_mid, R.string.open_file) { openElsewhere(m.file, type) }
        s.button(R.id.sheet_loud, R.string.share) { share(m.file.uri, type) }
    }

    /** Work on something Crops made, like opening any video. */
    internal fun openArtifact(f: Library.Item) {
        if (Work.running != null) { say(getString(R.string.busy)); return }
        Log.i(TAG, "made: open ${f.name}")
        closeSheet()
        newProject(listOf(f.uri), null)
    }

    // ---- the result ---------------------------------------------------------------------------------

    /** Made when the result is first touched, so that cutting doesn't pay for a second player. */
    internal var resultPlayer: StudioPlayer? = null
        private set
    private var resultScrubbing = false
    /** Counts mixes: only the newest one's result is used. */
    @Volatile private var mixRun = 0
    /** The result's sound as FFmpeg mixed it; null is silence. [mixed]: it is the present result's. */
    private var mix: java.nio.ByteBuffer? = null
    internal var mixed = false
        private set

    private fun setUpResult() {
        File(cacheDir, "studio").deleteRecursively() // sound left by an earlier run
        result.onPinch = { factor -> pinchZoom(timeline.zoom, factor).let { zoomTo(it); wheel.follow(it) } }
        result.onEdited = ::edited
        result.onLevel = { back.isEnabled = back.isEnabled || result.level != null }
        result.onAddSong = { pickSong.launch(arrayOf("audio/*", "application/ogg")) }
        result.onPick = { id -> pick(id); if (id != null) bringToStrip(id) }
        result.onPickUp = { id -> pause(); picked = id; result.picked = id; refresh() }
        result.onScrubStart = {
            focus(true)
            frameLog.set("result", "scrub, ${studio.blocks.size} clips")
            if (onResult) { resultScrubbing = true; resultPlayer!!.exo.run { pause(); isScrubbingModeEnabled = true } }
            else { userScrubbing = true; player.pause(); player.isScrubbingModeEnabled = true } // nothing cut: it is the strip that moves
        }
        result.onScrub = { us ->
            if (onResult) { resultPlayer?.seekTo(us); showPosition() }
            else if (began == null && pts.isNotEmpty()) Export.frameAt(pts, us / 1000).let { scrubTo(it); centerOn(it) }
        }
        result.onScrubEnd = {
            if (onResult) { resultScrubbing = false; resultPlayer?.run { exo.isScrubbingModeEnabled = false; seekTo(result.position) }; requestThumbs() }
            else { userScrubbing = false; player.isScrubbingModeEnabled = false; centerOn(currentFrame()) }
            Log.i(TAG, "scrub: result to ${result.position / 1000} ms")
            frameLog.clear("result"); frameLog.flush()
        }
    }

    /** Preview the result, or the strip, that of [v]. The strip dims and follows the result, so back on the strip the video goes on from the same moment. */
    internal fun focus(toResult: Boolean, v: Video? = null) {
        if (toResult == onResult || (toResult && (studio.rows.isEmpty() || began != null))) return
        pause()
        if (toResult) strip.stopScroll() // still gliding: it stops where it is, and then follows
        onResult = toResult
        frameLog.set("on", if (toResult) "result" else "strip")
        followed = null
        stripLane.alpha = if (toResult) 0.55f else 1f
        if (toResult) {
            val p = resultPlayer ?: StudioPlayer(this, ::onResultPlaying).also { resultPlayer = it }
            loadResult()
            playerView.player = p.exo
            if (mixLater) mixResult()
        } else { if (v != null) go(v); parkPlayer(); playerView.player = player; requestThumbs() }
        Log.i(TAG, "view: the ${if (toResult) "result" else "strip"}")
        showPosition()
    }

    /** Give the player the result's cuts, and their sound if it is there. True if it had to load. */
    private fun loadResult(): Boolean {
        val p = resultPlayer ?: return false
        if (uri == null) return false
        val news = p.load({ known.getValue(it).uri }, studio, result.position)
        if (news && mixed) p.hear(mix)
        return news
    }

    /** The result was changed: play the new cuts at once if they are being looked at, and their sound as soon as FFmpeg has mixed it. */
    internal fun edited(what: String) {
        Log.i(TAG, "result: $what; now ${studio.length / 1000} ms, ${studio.runs().joinToString { r -> (r.block?.let(studio::label) ?: "black") + " ${r.from / 1000}..${r.to / 1000}" }}")
        if (studio.rows.isEmpty()) focus(false)
        showSong()
        val started = now()
        if (onResult) Log.i(TAG, "result: ${if (loadResult()) "new cuts loaded in ${now() - started} ms" else "same picture, not touched"}")
        mixResult()
        refresh()
    }

    private fun pause() { player.pause(); resultPlayer?.exo?.pause() }

    /** The preview was tapped: play what it shows, or pause; from the end, start over. */
    internal fun play() {
        if (pts.isEmpty()) return
        if (cropper.open) cropping(false)
        haptics.play(Feel.RIDGE)
        if (!onResult) {
            if (player.isPlaying) { player.pause(); return }
            if (began == null && currentFrame() == pts.lastIndex) player.seekTo(0)
            player.play()
            return
        }
        val p = resultPlayer ?: return
        if (p.exo.isPlaying) { p.exo.pause(); return }
        if (p.ended || result.position >= studio.length - Export.frameUs(pts)) { result.show(0); p.seekTo(0) }
        p.exo.play()
    }

    private fun showPlaying(playing: Boolean) {
        playIcon.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playButton.contentDescription = getString(if (playing) R.string.pause else R.string.play)
    }

    private fun onResultPlaying(playing: Boolean) {
        if (playing) frameLog.set("playback", "result, ${studio.blocks.size} clips") else { frameLog.clear("playback"); frameLog.flush() }
        if (!onResult) return
        showPlaying(playing)
        if (playing) { Log.i(TAG, "play: result from ${resultPlayer!!.position / 1000} ms"); result.postOnAnimation(followResult) }
        else if (!resultScrubbing) {
            val p = resultPlayer!!
            result.show(if (p.ended) studio.length else p.position); showPosition(); requestThumbs()
            p.rest { if (!isDestroyed && onResult && !resultScrubbing) { result.show(it); showPosition() } }
        }
    }

    private val followResult = object : Runnable {
        override fun run() {
            val p = resultPlayer ?: return
            if (!p.exo.isPlaying || resultScrubbing || !onResult) return
            result.show(p.position); showPosition()
            result.postOnAnimation(this)
        }
    }

    /** FFmpeg mixes every clip's sound through memory into one file; until then new cuts play silently, and a picture that didn't change plays on with its old sound. */
    private val mixer = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "studio-mix") }

    private var mixLater = false

    private fun mixResult() {
        if (uri == null) return
        val s = studio
        val run = ++mixRun
        // Whole videos one after another: that is a lot of sound, for when it is first played.
        mixLater = s.blocks.isEmpty() && s.several && !onResult
        if (mixLater) { mixed = false; mix = null; return }
        fun done(sound: java.nio.ByteBuffer?) { mix = sound; mixed = true; resultPlayer?.hear(sound) }
        mixed = false
        val filmed = { f: Int -> known[f]?.probe?.hasAudio == true }; val count = s.soundCount(filmed)
        if (count == 0) { done(null); return }
        val args = s.mixArgs(filmed) { engine.input(this, known.getValue(it).uri) } // of the result as it is now, before any further edit
        val length = s.length
        mixer.execute {
            if (run != mixRun) { Log.i(TAG, "sound: mix $run skipped: edited again"); return@execute }
            val started = now()
            val file = File(cacheDir, "studio/$run.pcm").apply { parentFile!!.mkdirs() }
            var pcm: java.nio.ByteBuffer? = null
            val ok = runCatching { engine.stream(args) { pcm = Studio.saveMix(length, it, file) } }
                .onFailure { Log.e(TAG, "sound: mix", it) }.getOrDefault(false)
            val sound = pcm.takeIf { ok }
            Log.i(TAG, "sound: mix $run ${if (sound != null) "ready" else "FAILED"}: $count sounds, ${length / 1000} ms in ${now() - started} ms")
            runOnUiThread {
                if (run != mixRun || isDestroyed) { file.delete(); return@runOnUiThread }
                if (sound == null) say(getString(R.string.studio_no_sound))
                done(sound)
                file.parentFile!!.listFiles()?.filter { it != file }?.forEach { it.delete() } // earlier mixes
            }
        }
    }

    // ---- the song ---------------------------------------------------------------------------------------

    /** Songs are copied here: the file picked may be gone, or not readable any more, the next time its project is opened. */
    private val songs by lazy { File(filesDir, "music") }
    /** One picked while its video was still being read: Android had ended the app behind the picker. */
    private var songToAdd: Uri? = null
    /** The curve of the song in this file; null while it is being read. */
    private var songCurve: Pair<String, Loudness?>? = null

    /** Put the sound file [u] under the result. It can be edited and heard as soon as it is copied; its curve comes a moment later. */
    internal fun addSong(u: Uri) {
        if (opening || probe == null) { songToAdd = u; return }
        val run = openRun; val started = now()
        result.adding = getString(R.string.adding_sound)
        thread(name = "song") {
            var called = u.lastPathSegment?.substringAfterLast('/') ?: "sound"; var file: File? = null
            val song = runCatching {
                contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0)?.let { n -> called = n } }
                val f = File(songs, newId() + called.substringAfterLast('.', "").filter { it.isLetterOrDigit() }.take(5).let { if (it.isEmpty()) "" else ".$it" })
                file = f; songs.mkdirs()
                contentResolver.openInputStream(u)!!.use { from -> f.outputStream().use { from.copyTo(it, 1 shl 16) } }
                Export.parseSong(engine.ffprobe(Export.songArgs(f.path)))
            }.onFailure { Log.e(TAG, "song: $u", it) }.getOrNull()
            Log.i(TAG, "song: '$called' ${song?.let { "${it.second / 1000} ms, ${file!!.length()} bytes" } ?: "can't be used"}, in ${now() - started} ms")
            runOnUiThread {
                if (run == openRun) result.adding = null
                if (run != openRun || isDestroyed || song == null) {
                    file?.delete()
                    if (run == openRun && !isDestroyed) { haptics.play(Feel.FAILED); say(getString(R.string.no_sound_in, called)) }
                    return@runOnUiThread
                }
                studio.addMusic(file!!.path, song.first ?: called.substringBeforeLast('.'), song.second)
                haptics.play(Feel.DETENT)
                edited("song added")
                focus(true) // the preview plays it now
            }
        }
    }

    /** The result has another song, or none: make room for it, and have FFmpeg's loudness meter read its curve. */
    private fun showSong() {
        result.sync()
        val path = studio.music?.file
        if (path == null) { result.song = null; return }
        if (songCurve?.first == path) { result.song = songCurve!!.second; return }
        songCurve = path to null; result.song = null
        thread(name = "song-curve") {
            val started = now()
            var l: Loudness? = null
            val ok = engine.stream(Export.loudnessArgs(path)) { l = Loudness.parse(it.bufferedReader().readText()) }
            l?.song // reckoned here rather than while drawing
            Log.i(TAG, "song: curve, ${l?.ms?.size ?: 0} points in ${now() - started} ms" + if (!ok) " (FFmpeg failed)" else "")
            runOnUiThread { if (songCurve?.first == path) { songCurve = path to l; if (studio.music?.file == path) result.song = l } }
        }
    }

    // ---- sessions ---------------------------------------------------------------------------------------

    internal val sessions by lazy { Sessions(File(filesDir, "sessions")) }
    /** The open project, from the moment its video is read; and its last saved text, so that nothing is written twice. */
    internal var sessionId: String? = null
        private set
    private var sessionText: String? = null
    /** The project's name, or null if it has only its video's: one from before 0.25.0. */
    private var title: String? = null
    internal var createdMs = 0L
    private fun projectTitle() = title ?: known.values.firstOrNull()?.base ?: ""
    private fun showName() { projectName.text = projectTitle(); projectName.requestLayout() } // its width follows the name
    /** "23 Dec 2026, 14:05", as the phone writes it. */
    internal fun whenMade(ms: Long): String = DateUtils.formatDateTime(this, ms, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME)
    /** The session waiting for one of its videos, by number, to be picked again. */
    private var relink: Pair<SavedSession, Int>? = null

    /** A video is being read, maybe for project [coming]: until that is done there is nothing to save. */
    private var opening = false
    private var openRun = 0
    private var coming: SavedSession? = null
    /** Work to try again once its project is open: the project's id and the job. */
    private var again: Pair<String, SavedSession.Job>? = null

    /** What was cut and arranged when the open project was removed: only a change to it starts a new one. */
    private var removed: Any? = null
    private fun work() = listOf(studio.blocks, studio.wholes, studio.music, began, studio.crops, title)

    /** The project as it is now, or null while there is none. */
    private fun sessionNow(): SavedSession? {
        if (probe == null || opening || trimming || (sessionId == null && work() == removed)) return null
        val id = sessionId ?: newId().also { sessionId = it }
        val all = videos.map(::film); val f = all[0]
        return SavedSession(id, 0, f.video, f.name, f.path, f.frames, f.lastUs, studio.clips, listOfNotNull(picked), began, studio.nextId,
            f.frame, timeline.zoom, onResult,
            if (studio.blocks.isEmpty() && studio.music == null && studio.rows == studio.wholes && studio.wholes.all { it.heard && it.volume == Studio.FULL }) null
            else if (studio.rows.isEmpty()) null else SavedSession.Edit(studio.rows, studio.edited, result.position, result.layers, studio.music), crop = f.crop,
            title = title, createdMs = createdMs, films = if (all.size == 1 && f.id == 0) emptyList() else all, open = video!!.id)
    }

    private fun newId() = stamp() + "-" + java.util.UUID.randomUUID().toString().take(4)

    /** Write the open project to its file if it changed: after every edit, and when the app leaves the screen ([wait]: before going on). */
    private fun keepSession(why: String, wait: Boolean = false) {
        val s = sessionNow() ?: return
        val text = s.encode()
        if (text != sessionText) {
            sessionText = text
            Sessions.io.execute {
                runCatching { val t = now(); val n = sessions.save(s.copy(savedMs = System.currentTimeMillis())); Log.i(TAG, "project: ${s.id} saved ($why): ${s.clips.size} clips, $n bytes in ${now() - t} ms") }
                    .onFailure { Log.e(TAG, "project: ${s.id} not saved", it) }
            }
        }
        if (wait) runCatching { Sessions.io.submit {}.get(2, java.util.concurrent.TimeUnit.SECONDS) }
    }

    /** Projects: the open one unfolded, then the others, last used first. Tap goes on with one, hold removes it; Try Again if its last work didn't end well. */
    internal fun showProjects() {
        if (starting) return
        openSheet(R.string.tab_sessions)
        listProjects()
    }

    private fun listProjects() {
        Sessions.io.execute { // after everything still being written
            val t = now()
            val all = runCatching { sessions.all() }.onFailure { Log.e(TAG, "projects: failed", it) }.getOrNull() ?: return@execute
            Log.i(TAG, "projects: ${all.sessions.size}, ${all.unreadable.size} unreadable, read in ${now() - t} ms")
            all.unreadable.forEach { Log.w(TAG, "project: ${it.id} can't be read: ${it.why}") }
            runOnUiThread { if (sheetOf == R.string.tab_sessions || starting) listSessions(all) }
        }
    }

    private fun listSessions(all: Sessions.All) {
        rows.rows = all.unreadable.map { u ->
            ProjectRow(getString(R.string.project_unreadable), getString(R.string.project_unreadable_details, "${u.id}.json", day(u.savedMs)), onHold = { removeSession(u.id, u.id) })
        } + all.sessions.sortedByDescending { it.id == sessionId }.map { s ->
            val last = s.jobs.lastOrNull(); val state = last?.state(Sessions.live); val open = s.id == sessionId && !starting; val name = s.title ?: s.name.substringBeforeLast('.')
            val broken = state == SavedSession.State.FAILED || state == SavedSession.State.INTERRUPTED
            ProjectRow(name, getString(R.string.made_on, whenMade(s.createdMs)) + "\n" + if (broken) howItEnded(last, state) else whatIsIn(s),
                s.all.take(3).map { Uri.parse(it.video) }, open, if (broken) {{ closeSheet(); tryAgain(s.id, last) }} else null,
                if (open) videos.map { v -> FileRow(if (several) "${Tints.letter(v.id)} ${v.base}" else v.base, listOfNotNull(v.probe?.let { getString(R.string.seconds, Taken.durationUs(it.pts) / 1e6) }, Formatter.formatShortFileSize(this, v.bytes)).joinToString(" · "), v.uri, if (several) Tints.base(v.id) else null) { showDetails(v) } } else emptyList(),
                whenMade(s.createdMs), ::rename, { removeSession(s.id, name) }) { restoreSession(s) }
        }
        if (starting) start!!.findViewById<View>(R.id.start_empty).isVisible = rows.rows.isEmpty() else listed(rows.rows.isEmpty(), R.string.no_sessions)
    }

    /** The open project is called [name] now; with none, after the moment it was made. */
    internal fun rename(name: String) {
        title = name.trim().ifEmpty { whenMade(createdMs) }
        showName(); keepSession("renamed")
    }

    /** "Today", "Yesterday", "3 days ago", "Dec 12". */
    private fun day(ms: Long) = DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)

    private fun whatIsIn(s: SavedSession): String {
        val made = s.jobs.sumOf { j -> j.stages.count { it.state == SavedSession.State.SAVED } }
        val clips = if (s.clips.isEmpty()) null else resources.getQuantityString(R.plurals.session_clips, s.clips.size, s.clips.size) + if (s.studio?.edited == true) getString(R.string.with_layers) else ""
        val many = s.all.size.takeIf { it > 1 }?.let { resources.getQuantityString(R.plurals.videos, it, it) }
        return listOfNotNull(many, clips, s.studio?.music?.let { getString(R.string.with_music) }, if (s.all.any { it.crop != null }) getString(R.string.with_crop) else null, if (made > 0) resources.getQuantityString(R.plurals.files_saved, made, made) else null).joinToString(" · ").ifEmpty { getString(R.string.session_uncut) }
    }

    /** "Light failed". */
    private fun howItEnded(j: SavedSession.Job, state: SavedSession.State): String {
        val what = j.preset?.let { Compress.preset(it).name } ?: getString(R.string.export)
        return getString(if (state == SavedSession.State.FAILED) R.string.stage_failed else R.string.stage_cut_short, what)
    }

    /** Run [j] of project [id] again with its own copy of the clips, opening the project first if need be. */
    private fun tryAgain(id: String, j: SavedSession.Job) {
        if (Work.running != null) { say(getString(R.string.busy)); return }
        // Before 0.23 a cut and its compression were two stages: now the first does both.
        val fresh = j.copy(atMs = System.currentTimeMillis(), stages = listOf(SavedSession.Stage(j.stages.first().what)))
        Log.i(TAG, "project: $id trying again ${j.id}")
        if (id == sessionId) doJob(fresh)
        else sessions.load(id)?.let { again = id to fresh; restoreSession(it) }
    }

    /** Take a project off the list, at once: Undo brings it back. */
    private fun removeSession(id: String, name: String) {
        if (Sessions.live != null && id == sessionId) { say(getString(R.string.busy)); return }
        Log.i(TAG, "project: $id removed")
        Sessions.io.execute { sessions.remove(id) }
        val open = id == sessionId
        if (open) { sessionId = null; sessionText = null; removed = work() } // the open edit goes on; its next change starts a new project
        listProjects()
        Snackbar.make(sheet?.findViewById(R.id.sheet) ?: start?.takeIf { it.isVisible } ?: strip, getString(R.string.session_removed, name), Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) {
                Log.i(TAG, "project: $id back")
                Sessions.io.execute { sessions.undo(id) }
                if (open && sessionId == null) { sessionId = id; removed = null }
                if (sheetOf == R.string.tab_sessions || starting) listProjects()
            }.show()
    }

    /** [this] project with its video number [file] at [uri]. */
    private fun SavedSession.at(file: Int, uri: String) = if (films.isEmpty()) copy(video = uri) else copy(video = if (films[0].id == file) uri else video, films = films.map { if (it.id == file) it.copy(video = uri) else it })

    /** Go on with [s], just as it was left. [picked]: one of its videos was just pointed to. */
    internal fun restoreSession(s: SavedSession, picked: Boolean = false) {
        if (Work.running.let { it != null && it.project != s.id }) { say(getString(R.string.busy)); return }
        closeSheet()
        if (s.id == sessionId) return
        val gone = s.all.firstOrNull { f ->
            val u = Uri.parse(f.video)
            runCatching { contentResolver.openFileDescriptor(u, "r")!!.close() }.onFailure { Log.w(TAG, "project: ${s.id} can't read $u: $it") }.isFailure
        }
        if (gone != null) { // deleted, moved, or shared to Crops only for that one time: the user can point to it
            say(getString(R.string.session_find_video, gone.name))
            relink = s to gone.id
            pickVideos()
            return
        }
        Log.i(TAG, "project: ${s.id} restoring ${s.clips.size} clips of ${s.all.joinToString { it.name }}${if (picked) ", picked again" else ""}")
        open(null, s)
    }

    /** The video is read: put the edit back, unless it is another video. */
    private fun resumeSession(saved: SavedSession, p: Export.Probe) {
        var s = saved
        if (s.films.isEmpty() && !s.matches(p)) {
            Log.w(TAG, "project: ${s.id} another video: ${p.pts.size} frames to ${p.pts.last()} us, saved ${s.frames} to ${s.lastUs}")
            say(getString(R.string.session_other_video, s.name))
            createdMs = System.currentTimeMillis(); title = whenMade(createdMs); showName() // a project of its own
            return
        }
        sessionId = s.id
        s.studio?.music?.takeIf { !File(it.file).exists() }?.let { m -> // cleared by hand, or a project from another phone
            s = s.copy(studio = s.studio!!.copy(music = null)); say(getString(R.string.song_gone, m.name))
        }
        show(if (s.films.isEmpty()) s.result(p.pts) else s.result(s.films.map { Studio.Reel(it.id, known.getValue(it.id).probe!!.pts) }))
        if (several) applyLaneStyle() // the others' sound too
        val at = video!!.frame.coerceIn(0, pts.lastIndex)
        zoomTo(s.zoom); wheel.show(s.zoom)
        player.seekTo(Export.ms(pts, at)); centerOn(at)
        s.studio?.let { result.layers = it.layers; result.show(it.at) }
        s.picks.singleOrNull()?.let { id -> if (studio.rows.any { it.id == id } || studio.music?.id == id) { picked = id; result.picked = id } }
        s.pendingIn?.let { began = it; result.growingOf = video!!.id; shutter.colour = studio.colour(studio.nextId, video!!.id); shutter.state = Shutter.State.LOCKED }
        mixResult()
        if (s.onResult) focus(true)
        refresh()
        Log.i(TAG, "project: ${s.id} restored ${s.clips.size} clips${if (s.pendingIn != null) " and one begun" else ""}, f$at${if (studio.edited) ", placed by hand" else ""}, ${sinceOpen()}")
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
     * A photo: frame [f] of the open video, full size and upright, as a lossless PNG in Download/crops/snapshots.
     * For an artifact, the frame comes from its original when the origin recorded in the file still checks out
     * (best quality: no generation of compression in between); else from the artifact itself. Its EXIF date is when
     * that moment was filmed: the video's creation time + the frame's time ([Taken]).
     */
    internal fun snapshot(f: Int, v: Video) {
        val u = v.uri
        val p = v.probe ?: return
        if (snapshotting) return
        snapshotting = true
        val crop = studio.crops[v.id] // what is seen is what the photo shows
        val name = "${v.base}_snapshot_${stamp()}_f$f.png"
        Log.i(TAG, "snapshot: f$f (${fmt(Export.ms(p.pts, f))}) of ${v.base} as $name")
        thread(name = "snapshot") {
            val started = now()
            val scratch = File(cacheDir, "snapshot").apply { deleteRecursively(); mkdirs() }
            val png = File(scratch, "frame.png")
            var pick = timed("snapshot: origin check") { Snapshot.resolve(u, p, f, Uri::parse, ::probeSource, crop = crop) }
            pick.steps.forEach { Log.i(TAG, "snapshot: $it") }
            var ok = engine.ffmpeg(Export.snapshotArgs(engine.input(this, pick.uri), pick.probe.cropped(pick.crop), pick.frame, png.path)) {}
            if (!ok && pick.uri != u) { // the original failed after all: the artifact's own frame
                Log.w(TAG, "snapshot: the original failed, using the artifact itself")
                pick = Snapshot.Pick(u, p, f, emptyList(), crop)
                ok = engine.ffmpeg(Export.snapshotArgs(engine.input(this, u), p.cropped(crop), f, png.path)) {}
            }
            val taken = Taken.ofFrame(pick.probe, pick.frame)
            val saved = runCatching {
                check(ok && png.length() > 0) { "FFmpeg made no picture" }
                taken?.let { writeExif(png, it, pick.probe, "Frame ${pick.frame} of ${fullPath(pick.uri) ?: pick.uri} at ${fmt(Export.ms(pick.probe.pts, pick.frame))}") }
                Library.save(this, SNAPSHOTS, name, "image/png", taken) { java.nio.file.Files.copy(png.toPath(), it) } to png.length()
            }.onFailure { Log.e(TAG, "snapshot: failed", it) }.getOrNull()
            scratch.deleteRecursively()
            val fromOriginal = pick.uri != u
            Log.i(TAG, "snapshot: " + (saved?.let { (s, bytes) -> "saved $s: $bytes bytes, frame ${pick.frame} of ${if (fromOriginal) "the original ${pick.uri}" else "the open video"}" } ?: "FAILED") +
                ", taken ${taken?.let(Taken::iso) ?: "unknown"}, in ${now() - started} ms")
            runOnUiThread {
                snapshotting = false
                lastSnapshot = saved?.first
                val msg = when {
                    saved == null -> getString(R.string.snapshot_failed)
                    else -> getString(if (fromOriginal) R.string.snapshot_from_original else R.string.snapshot_saved)
                }
                say(msg, saved?.first, "image/png")
                if (saved != null) newFile()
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
                listener(onError = { _, r -> if (thumbErrors++ < 5) Log.e(TAG, "thumbs: keyframe at ${pts[first]} us", r.throwable) })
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
     * The clips, drawn over the strip at their exact frames (RecyclerView's own overlay hook), the one being made too. All
     * tiles but the last are equally wide, so any visible tile gives the x of any strip position. The picked clip has a white frame and grips.
     */
    private inner class Marks : RecyclerView.ItemDecoration() {
        private val fill = android.graphics.Paint()
        private val frame = android.graphics.Paint().apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = 2 * resources.displayMetrics.density; color = android.graphics.Color.WHITE }
        private val white = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
        private val groove = android.graphics.Paint().apply { color = getColor(R.color.on_ink); strokeWidth = 1.5f * resources.displayMetrics.density }
        private val minWidth = 2 * resources.displayMetrics.density
        private val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 11 * resources.displayMetrics.scaledDensity
            typeface = resources.getFont(R.font.geist)
            setShadowLayer(3f, 0f, 0f, android.graphics.Color.BLACK)
        }

        override fun onDrawOver(c: android.graphics.Canvas, rv: RecyclerView, state: RecyclerView.State) {
            val x0 = stripOrigin(rv) ?: return
            val h = rv.height.toFloat()
            fun mark(a: Int, b: Int, id: Int, alpha: Int): Pair<Float, Float>? {
                val l = edgeX(x0, a); val r = maxOf(edgeX(x0, b + 1), l + minWidth)
                if (r < -minWidth * 12 || l > rv.width + minWidth * 12) return null
                fill.color = (studio.colour(id, video!!.id) and 0xFFFFFF) or (alpha shl 24)
                c.drawRect(l, 0f, r, h, fill)
                return l to r
            }
            fun name(l: Float, b: Studio.Block) = c.drawText(studio.label(b), maxOf(l, 0f) + 5 * d, label.textSize + minWidth, label)
            for (b in studio.blocks.asReversed()) if (b.id != picked && b.file == video?.id) mark(b.video.first, b.video.last, b.id, 0x73)?.let { name(it.first, b) }
            studio.blocks.firstOrNull { it.id == picked && it.file == video?.id }?.let { b ->
                val (l, r) = mark(b.video.first, b.video.last, b.id, 0xA6) ?: return@let
                name(l + 6 * d, b)
                val e = frame.strokeWidth / 2; c.drawRect(l + e, e, maxOf(r - e, l + e), h - e, frame)
                val mid = (h - 15 * d) / 2 // clear of the time ruler
                for (x in floatArrayOf(l, r)) {
                    c.drawRoundRect(x - 5 * d, mid - 22 * d, x + 5 * d, mid + 22 * d, 5 * d, 5 * d, white)
                    c.drawLine(x, mid - 11 * d, x, mid + 11 * d, groove)
                }
            }
            // The clip being made, from where it began to the white line, whichever way that is.
            began?.let { a ->
                val now = currentFrame(); val id = studio.nextId
                mark(minOf(a, now), maxOf(a, now) - 1, id, 0x8C)
                val x = edgeX(x0, a)
                fill.color = studio.colour(id, video!!.id); c.drawRect(x, 0f, x + 3 * d, h, fill)
            }
        }
    }

    /**
     * Ask FFmpeg for the exact frames around what is on screen (one screen-width either side, at most
     * 450 frames) when zoomed in to 1 s per tile or finer. Further out, tiles keep keyframe previews.
     */
    private fun requestThumbs() {
        val t = thumbs ?: return
        if (onResult && (resultScrubbing || resultPlayer?.exo?.isPlaying == true)) return // the decoders are the result's; keyframes will do till it stands
        if (!timeline.perFrame && timeline.stepMs > 1_000) return
        // The tiles laid out now (LinearLayoutManager's "visible" checks exclude the strip's half-screen padding).
        val first = strip.getChildAt(0)?.let(strip::getChildAdapterPosition)?.takeIf { it >= 0 } ?: return
        val last = strip.getChildAdapterPosition(strip.getChildAt(strip.childCount - 1)).coerceAtLeast(first)
        val n = last - first + 1
        val from = timeline.firstFrame((first - n).coerceAtLeast(0))
        val to = timeline.lastFrame((last + n).coerceAtMost(timeline.tileCount - 1))
        val centre = stripFrame()
        t.request(maxOf(from, centre - 225)..minOf(to, centre + 225))
    }

    /** Rebind tiles so new exact frames show (RecyclerView only rebinds tiles that are on screen or cached). */
    private fun showNewThumbs() = strip.adapter?.notifyItemRangeChanged(0, timeline.tileCount)

    private class TileHolder(v: View) : RecyclerView.ViewHolder(v) {
        val image: ImageView = v.findViewById(R.id.thumb)
    }

    // ---- formatting -----------------------------------------------------------------------------

    /** "0:01.200": to the millisecond, as the ruler writes it. */
    private fun fmt(ms: Long) = Ruler.label(ms, 3)

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}

/** Settings key and values for the audio lane's look. */
const val LANE_KEY = "audio_lane"
/** Snapshots' folder under Download. */
const val SNAPSHOTS = "crops/snapshots"
const val STUDIO_FOLDER = "crops/studio"
/** The open session's id, in what Android keeps when it ends the app. */
private const val SESSION = "session"
/** And what the picker was opened for. */
private const val ADDING = "adding"
private const val NAMING = "naming"
const val LANE_LINE = "line"
const val LANE_AREA = "area"
const val LANE_BARS = "bars"
const val LANE_EVENTS = "events"
const val LANE_DEFAULT = LANE_EVENTS
private const val AMBER = 0xFFFFD65A.toInt()

/** Once per run of the app: throw away songs no project uses. */
private var songsTidied = false
