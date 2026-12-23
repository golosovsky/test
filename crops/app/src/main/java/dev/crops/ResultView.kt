package dev.crops

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The result: what will be saved, under the strip that shows what was filmed. Every clip is a block in its own colour, its
 * picture over its sound, and the white line is where the result is played. All clips share one row, following each other;
 * with [layers] each has its own row, the top one seen, with an eye and a speaker to hide its picture or mute its sound.
 * Dragging scrubs, a tap picks a clip, holding one picks it up: to another place in the row, or in layers anywhere along the
 * result and to another row. With nothing cut, the result is the whole video. Under the rows lies the song: a thin line of its
 * curve, or with [layers] a row like the others; while there is none, that row is the button that adds one. Holding a speaker
 * unfolds how loud its row is. Taps, drags, flings and pinches are recognised
 * by Android (GestureDetector, OverScroller, ScaleGestureDetector); only what is on screen is drawn.
 */
class ResultView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** Dragging sideways: start, each new time (µs), end. */
    var onScrubStart: () -> Unit = {}
    var onScrub: (Long) -> Unit = {}
    var onScrubEnd: () -> Unit = {}
    /** A pinch zooms by this factor. */
    var onPinch: (Float) -> Unit = {}
    /** A clip was tapped, or an empty spot (null). */
    var onPick: (Int?) -> Unit = {}
    /** A clip was picked up. */
    var onPickUp: (Int) -> Unit = {}
    /** The result was changed here: a line for the log saying how. */
    var onEdited: (String) -> Unit = {}
    /** The empty row was tapped: a song is wanted. */
    var onAddSong: () -> Unit = {}

    var studio: Studio? = null
        set(v) { field = v; follow?.cancel(); rowScroll = 0; shown = -1; level = null; sync() }
    /** The length of the whole video (µs): the result while nothing is cut. */
    var whole = 0L
        set(v) { field = v; invalidate() }
    /** The length of a clip being made: it grows at the end, in the colour it will get. */
    var growing: Long? = null
        set(v) { if (field != v) { field = v; if (v != null) position = length; invalidate() } }
    /** The video that clip is of. */
    var growingOf = 0
    var picked: Int? = null
        set(v) { field = v; invalidate() }
    /** One row per clip. */
    var layers = false
        set(v) { if (field != v) { field = v; rowScroll = 0; shown = -1; level = null; requestLayout(); invalidate() } }
    /** The song's curve, once FFmpeg has read it. */
    var song: Loudness? = null
        set(v) { if (field !== v) { field = v; invalidate() } }
    /** A song is being fetched: what its row says meanwhile. */
    var adding: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }
    /** The row whose loudness is unfolded: a clip's number, the song's, or a whole video's ([Studio.WHOLE] and below). */
    var level: Int? = null
        private set(v) { if (field != v) { field = v; invalidate(); onLevel() } }
    var onLevel: () -> Unit = {}
    /** What the sound halves draw, the same as the strip's audio lane: where something happens, or (Settings) plain [loudness]; by video. */
    var loudness: Map<Int, Loudness> = emptyMap()
        set(v) { field = v; invalidate() }
    var plainLoudness = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** The result's time under the white line. */
    var position = 0L
        private set
    /** Screen px per µs of video. */
    var scale = 147 / 1e6
        set(v) { field = v; invalidate() }
    var rowScroll = 0
        private set

    /** The clips; with none cut of several videos, each whole one, until a clip is being made. */
    private val blocks get() = studio?.run { blocks.ifEmpty { if (several && growing == null) wholes else blocks } }.orEmpty()
    /** Where the clips end, and the next one begins. */
    private val clipsEnd get() = if (blocks.isEmpty()) 0L else studio!!.length
    val length get() = if (blocks.isEmpty() && growing == null) whole else clipsEnd + (growing ?: 0L)
    private val music get() = studio?.music

    private val d = resources.displayMetrics.density
    /** One block of 40 dp, picture over sound, and the room around it. */
    val rowHeight = (44 * d).toInt()
    private val blockHeight = 40 * d
    private val rowsTop get() = if (layers) (4 * d).toInt() else (3 * d).toInt()
    /** The eye and speaker column. */
    val gutter get() = if (layers) (84 * d).toInt() else 0

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), rowsHeight + laneHeight)

    /** The clips' part, and under it the song's: a row when unfolded, a thin line when folded, nothing without a song. */
    private val rowsHeight get() = ((if (layers) 142 else 46) * d).toInt()
    private val laneHeight get() = ((if (layers) 46 else if (music != null) 14 else 0) * d).toInt()
    /** Where the song is drawn, top and bottom. */
    internal fun laneOnScreen() = rowsHeight.toFloat().let { it to it + if (layers) blockHeight else 10 * d }

    /** The result was changed elsewhere: draw it, and make or give up the song's room. */
    fun sync() { if (height != rowsHeight + laneHeight) requestLayout(); invalidate() }

    private fun maxRowScroll() = if (layers) (rowsTop + blocks.size * rowHeight - rowsHeight).coerceAtLeast(0) else 0
    /** The row at screen [y], or the nearest one. */
    private fun rowAt(y: Float) = if (layers) ((y - rowsTop + rowScroll) / rowHeight).toInt().coerceIn(0, maxOf(0, blocks.lastIndex)) else 0
    /** Where row [i]'s block is on screen, top and bottom. */
    internal fun rowOnScreen(i: Int) = (rowsTop + if (layers) i * rowHeight - rowScroll else 0).toFloat().let { it to it + blockHeight }

    fun show(us: Long) {
        val t = us.coerceIn(0, length)
        if (t != position) { position = t; invalidate(); if (drag != Drag.MOVE) followClip() }
    }

    private var shown = -1
    private var follow: android.animation.ValueAnimator? = null

    /** When the picture moves on to another clip whose row is off screen, glide to that row. */
    private fun followClip() {
        val s = studio ?: return
        if (!layers) return
        val id = s.runs().getOrNull(s.runIndexAt(position))?.block?.id ?: return
        if (id == shown) return
        shown = id
        val top = (blocks.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return) * rowHeight
        val space = rowsHeight - rowsTop
        follow?.cancel() // towards a clip already passed
        if (space <= 0) return
        val to = when { top < rowScroll -> top; top + rowHeight > rowScroll + space -> top + rowHeight - space; else -> return }
        follow = android.animation.ValueAnimator.ofInt(rowScroll, to).setDuration(180).apply { addUpdateListener { scrollRows(it.animatedValue as Int) }; start() }
    }

    // ---- touch --------------------------------------------------------------------------------------

    private enum class Drag { NONE, SCRUB, ROWS, MOVE, SONG, GRIP, LEVEL }
    private var drag = Drag.NONE
    private val fling = OverScroller(context)
    private var flingX = 0
    /** Exact time while a finger scrubs, so slow drags at wide zooms don't lose fractions of a pixel. */
    private var exact = 0.0
    private var exactRow = 0f

    private fun scrubTo(us: Double) {
        exact = us.coerceIn(0.0, length.toDouble())
        val t = exact.toLong()
        if (t == position) return
        show(t); onScrub(t)
    }

    private fun scrollRows(to: Int) {
        val y = to.coerceIn(0, maxRowScroll())
        if (y != rowScroll) { rowScroll = y; invalidate() }
    }

    private fun endDrag() {
        val was = drag
        drag = Drag.NONE
        if (was == Drag.SCRUB) onScrubEnd()
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (layers && music == null && e.y >= rowsHeight) { if (adding == null && (length > 0)) { haptics.play(Feel.DETENT); onAddSong() } }
            else if (!toggled(e)) onPick(rowAt(e.x, e.y)?.takeIf { it != picked })
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (drag == Drag.MOVE) return true
            removeCallbacks(pickUp); removeCallbacks(unfold)
            if (drag == Drag.NONE) { // the first movement decides; the drag then keeps to it
                drag = if (maxRowScroll() == 0 || abs(dx) >= abs(dy)) Drag.SCRUB else Drag.ROWS
                if (drag == Drag.SCRUB) { exact = position.toDouble(); onScrubStart() } else exactRow = rowScroll.toFloat()
            }
            if (drag == Drag.SCRUB) scrubTo(exact + dx / scale) else { exactRow = (exactRow + dy).coerceIn(0f, maxRowScroll().toFloat()); scrollRows(exactRow.roundToInt()) }
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (drag == Drag.SCRUB) {
                // px from where the finger left, so long timelines at single-frame zoom stay within Int.
                flingX = 0
                fling.fling(0, 0, -vx.toInt(), 0, -FLING_PX, FLING_PX, 0, 0)
            } else if (drag == Drag.ROWS) fling.fling(0, rowScroll, 0, -vy.toInt(), 0, 0, 0, maxRowScroll())
            postOnAnimation(glide)
            return true
        }
    }).apply {
        setIsLongpressEnabled(false) // a clip is picked up sooner than that: [pickUp]
        setOnDoubleTapListener(null) // two quick taps are two taps
    }

    // ---- editing --------------------------------------------------------------------------------------

    internal val haptics = Haptics(this)
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val reach = 14 * d
    private fun timeAt(x: Float) = position + ((x - width / 2f) / scale).toLong()
    /** How close edges catch: the same distance on screen at every zoom. */
    private val catchUs get() = (9 * d / scale).toLong()

    /** The clip under a finger, a little around it included. */
    private fun blockAt(x: Float, y: Float): Studio.Block? {
        val s = studio ?: return null
        if (x < gutter) return null
        if (y >= rowsHeight) return null
        fun Studio.Block.near() = x >= xOf(s.start(this)) - reach && x <= xOf(s.end(this)) + reach
        if (layers) { val i = rowAt(y); return blocks.getOrNull(i)?.takeIf { y in rowOnScreen(i).first..rowOnScreen(i).second && it.near() } }
        return blocks.firstOrNull { x >= xOf(s.start(it)) && x < xOf(s.end(it)) } ?: blocks.firstOrNull { it.near() }
    }

    /** What a finger can pick or take hold of there: a clip's number, or the song's. */
    private fun rowAt(x: Float, y: Float): Int? = blockAt(x, y)?.id ?: music?.takeIf { m ->
        layers && x >= gutter && y in laneOnScreen().first..laneOnScreen().second && x >= xOf(m.offset + m.from) - reach && x <= xOf(m.offset + m.to) + reach
    }?.id

    /** The row whose eye and speaker are at height [y]: a clip's, the whole video's or the song's. */
    private fun soundRow(y: Float): Int? {
        if (!layers) return null
        if (y >= rowsHeight) return music?.id.takeIf { y in laneOnScreen().first..laneOnScreen().second }
        if (y !in rowOnScreen(rowAt(y)).run { first..second }) return null
        return if (blocks.isEmpty()) studio?.base?.id.takeIf { growing == null && whole > 0 } else blocks.getOrNull(rowAt(y))?.id
    }
    private fun isClip(id: Int) = id > Studio.WHOLE && id != music?.id
    private fun call(id: Int) = if (id == music?.id) "song" else studio!!.block(id).let { if (id > Studio.WHOLE) studio!!.label(it) else if (studio!!.several) "${Tints.letter(it.file)} whole" else "whole video" }

    /** The speaker at [x], [y]: its row. Only a clip has an eye beside it. */
    private fun speakerAt(x: Float, y: Float) = if (x >= gutter) null else soundRow(y)?.takeIf { x >= gutter / 2 || !isClip(it) }

    /** A tap on a row's eye or speaker. */
    private fun toggled(e: MotionEvent): Boolean {
        val s = studio ?: return false
        val id = if (e.x < gutter) soundRow(e.y) ?: return false else return false
        val eye = speakerAt(e.x, e.y) == null
        if (eye) s.toggleVideo(id) else s.toggleAudio(id)
        haptics.play(Feel.DETENT)
        invalidate()
        onEdited("${call(id)} " + if (eye) (if (s.block(id).seen) "picture shown" else "picture hidden") else if (s.sound(id).first) "sound on" else "sound muted")
        return true
    }

    // How loud a row is: hold its speaker and slide, or let go and slide or tap on what unfolded. It folds with that one slide, or with a touch anywhere else.
    private var levelFrom = 0; private var levelX = 0f; private var levelMoved = false; private var levelStays = false
    /** The unfolded level on screen, from its left end to its right, which is [Studio.LOUDEST]; clear of the layers button. */
    internal val levelBar get() = gutter + 4 * d to width - 56 * d
    private fun levelAt(x: Float) = levelBar.let { (l, r) -> ((x - l) / (r - l) * Studio.LOUDEST).roundToInt() }

    private val unfold = Runnable {
        level = speakerAt(downX, downY) ?: return@Runnable
        haptics.play(Feel.GRAB)
        takeLevel(downX, stays = false)
    }

    private fun takeLevel(x: Float, stays: Boolean) {
        drag = Drag.LEVEL; levelX = x; levelMoved = false; levelStays = stays
        levelFrom = studio!!.sound(level!!).second
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun slideLevel(x: Float) {
        val s = studio ?: return; val id = level ?: return
        if (!levelMoved) {
            if (abs(x - levelX) < slop) return
            levelMoved = true; levelX = x; s.remember()
        }
        // The speaker is near the side of the screen: from there, the short way left is all the way down.
        val room = levelX - 8 * d
        setLevel(id, if (!levelStays && x < levelX && room > 0) (levelFrom * (1 - (levelX - x) / room)).roundToInt()
            else levelFrom + ((x - levelX) / (levelBar.second - levelBar.first) * Studio.LOUDEST).roundToInt())
    }

    /** As recorded is easy to find again: it catches. */
    private fun setLevel(id: Int, percent: Int) {
        val s = studio ?: return; val was = s.sound(id).second
        s.setVolume(id, if (abs(percent - Studio.FULL) <= 4) Studio.FULL else percent)
        val now = s.sound(id).second
        if (now == was) return
        if (now == Studio.FULL) haptics.play(Feel.DETENT) else if (now == 0 || now == Studio.LOUDEST) haptics.play(Feel.STOP) else if (now / 10 != was / 10) haptics.play(Feel.RIDGE)
        invalidate()
    }

    private fun letLevelGo(x: Float, cancelled: Boolean) {
        val s = studio ?: return; val id = level ?: return
        drag = Drag.NONE
        if (!levelMoved && levelStays && !cancelled) { s.remember(); setLevel(id, levelAt(x)); levelMoved = true }
        if (!levelMoved) return // held and let go: it stays open
        s.forget()
        if (!levelStays) level = null
        if (s.sound(id) != levelWas) onEdited("${call(id)} at ${s.sound(id).second}%")
        invalidate()
    }
    private var levelWas = true to 0

    /** Fold the level away. False if none was open. */
    fun fold(): Boolean { if (level == null) return false; level = null; return true }

    // The song: held it moves along, freely past the start; picked, its grips are on itself, for the strip holds only what was filmed.
    private var songWas: Studio.Music? = null
    private var songAt = 0L                   // where the finger would have it: [Studio.placeMusic] may catch or stop it elsewhere
    private var gripLeft = false

    private fun gripAt(x: Float, y: Float): Boolean? {
        val s = studio ?: return null; val m = music ?: return null
        if (!layers || picked != m.id || y !in laneOnScreen().first..laneOnScreen().second || x < gutter) return null
        val l = abs(x - xOf(s.songFrom(m))); val r = abs(x - xOf(s.songTo(m)))
        return if (minOf(l, r) > 22 * d) null else l < r
    }

    private fun takeSong(what: Drag) {
        songWas = music; drag = what; moved = false; caught = null; walled = true; fingerX = downX; fingerY = downY; songAt = music!!.offset
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun dragSong(x: Float) {
        val s = studio ?: return; val m = music ?: return
        if (!moved) {
            if (abs(x - downX) < if (drag == Drag.GRIP) 4 * d else slop.toFloat()) return
            moved = true; walled = false
            if (drag == Drag.GRIP) { haptics.play(Feel.GRAB); s.remember(); songAt = if (gripLeft) s.songFrom(m) else s.songTo(m) }
        }
        songAt += ((x - fingerX) / scale).toLong(); fingerX = x
        bringSong()
        if (drag == Drag.SONG && !scrolling && push(x, 0f)[0] != 0f) { scrolling = true; scrolledAt = SystemClock.uptimeMillis(); postOnAnimation(edgeScroll) }
    }

    private fun bringSong() {
        val s = studio ?: return
        val now = if (drag == Drag.SONG) s.placeMusic(songAt, position, catchUs) else s.trimMusic(gripLeft, songAt, position, catchUs)
        if (now != null && now != caught) haptics.play(Feel.DETENT)
        val wall = drag == Drag.SONG && now == null && abs(music!!.offset - songAt) > 1
        if (wall && !walled) haptics.play(Feel.STOP)
        if (wall) songAt = music!!.offset // no way back to make first
        caught = now; walled = wall
        invalidate()
    }

    private fun letSongGo() {
        val s = studio ?: return; val was = songWas; val m = music
        val grip = drag == Drag.GRIP
        drag = Drag.NONE; removeCallbacks(edgeScroll); scrolling = false
        if (m == null || (grip && !moved)) return
        if (m == was) s.forget() else onEdited("song ${if (grip) (if (gripLeft) "start trimmed" else "end trimmed") else "moved"}: ${s.songFrom(m) / 1000}..${s.songTo(m) / 1000} ms from its ${(s.songFrom(m) - m.offset) / 1000} ms")
        invalidate()
    }

    // One drag of a clip. It follows the finger's time, so it keeps up while the result scrolls under it.
    private var held = 0                       // clip id
    private var grab = 0L                      // finger time minus the clip's start
    private var downX = 0f; private var downY = 0f; private var fingerX = 0f; private var fingerY = 0f
    private var moved = false
    private var caught: Long? = null
    private var walled = false
    private var startedAs = ""
    /** In one row the others make room and the held clip is drawn at the finger, from this time on. */
    private var floating: Long? = null

    private fun describe(b: Studio.Block) = studio!!.run { "row ${blocks.indexOf(b) + 1}, ${start(b) / 1000}..${end(b) / 1000} ms (f${b.video.first}..f${b.video.last})" }

    private val pickUp = Runnable {
        val s = studio ?: return@Runnable
        val b = blockAt(downX, downY)
        if (b == null) {
            val song = rowAt(downX, downY) ?: return@Runnable
            s.remember(); takeSong(Drag.SONG); haptics.play(Feel.GRAB); onPickUp(song); invalidate()
            return@Runnable
        }
        if (b.id <= Studio.WHOLE) return@Runnable // a whole video has its place
        s.remember()
        drag = Drag.MOVE; held = b.id; fingerX = downX; fingerY = downY; moved = false; caught = null; walled = true; exactRow = rowScroll.toFloat(); startedAs = describe(b)
        grab = timeAt(downX) - s.start(b)
        haptics.play(Feel.GRAB)
        parent?.requestDisallowInterceptTouchEvent(true)
        onPickUp(b.id)
        invalidate()
    }

    /** The finger is at [x], [y]: bring the clip there. */
    private fun follow(x: Float, y: Float) {
        fingerX = x; fingerY = y
        if (!moved) {
            if (abs(x - downX) < slop && abs(y - downY) < slop) return
            moved = true; walled = false
        }
        bringHere(x, y)
        if (!scrolling && push(x, y).any { it != 0f }) { scrolling = true; scrolledAt = SystemClock.uptimeMillis(); postOnAnimation(edgeScroll) }
    }

    private fun bringHere(x: Float, y: Float) {
        val s = studio ?: return
        val b = s.block(held); val to = timeAt(x) - grab
        if (!layers && !s.edited) { // among the others: past the middle of one is past it
            val middle = to + (s.end(b) - s.start(b)) / 2
            val place = s.blocks.count { it.id != held && (s.start(it) + s.end(it)) / 2 < middle }
            if (place != s.blocks.indexOf(b)) { s.reorder(held, place); haptics.play(Feel.DETENT) }
            floating = to
            invalidate()
            return
        }
        val now = s.place(held, to + b.offset - s.start(b), position, catchUs)
        val wall = s.start(s.block(held)) == 0L
        val row = rowAt(y)
        if (layers && row != s.blocks.indexOfFirst { it.id == held }) { s.toRow(held, row); haptics.play(Feel.DETENT) }
        if (wall && !walled) haptics.play(Feel.STOP) else if (now != null && now != caught) haptics.play(Feel.DETENT)
        caught = now; walled = wall
        invalidate()
    }

    /** Holding a clip near the side scrolls the result, near the top or bottom the rows; faster further out. */
    private var scrolledAt = 0L
    private var scrolling = false
    /** How hard a finger at [x], [y] pushes sideways and up or down: 0 away from the edges, 1 right at them. */
    private fun push(x: Float, y: Float): FloatArray {
        val zone = 44 * d
        fun at(v: Float, from: Float, to: Float) = when { v < from + zone -> maxOf(-1f, (v - from - zone) / zone); v > to - zone -> minOf(1f, (v - to + zone) / zone); else -> 0f }
        return floatArrayOf(at(x, gutter.toFloat(), width.toFloat()), if (maxRowScroll() > 0) at(y, 0f, rowsHeight.toFloat()) else 0f)
    }
    private val edgeScroll = object : Runnable {
        override fun run() { // runs only while there is something to scroll
            scrolling = false
            if (drag != Drag.MOVE && drag != Drag.SONG) return
            val t = SystemClock.uptimeMillis(); val dt = (t - scrolledAt).coerceAtMost(50); scrolledAt = t
            val (sideways, down) = push(fingerX, fingerY)
            if (drag == Drag.SONG) { // at the side the song itself goes on: a long intro is out in one touch
                if (sideways == 0f || (walled && dt > 0)) return
                songAt += (sideways * 900 * d * dt / 1000 / scale).toLong(); bringSong()
                scrolling = true; postOnAnimation(this)
                return
            }
            val at = position; val row = exactRow
            show(position + (sideways * 900 * d * dt / 1000 / scale).toLong())
            if (down != 0f) { exactRow = (exactRow + down * 400 * d * dt / 1000).coerceIn(0f, maxRowScroll().toFloat()); scrollRows(exactRow.roundToInt()) }
            if (dt > 0 && position == at && exactRow == row) return
            bringHere(fingerX, fingerY)
            scrolling = true; postOnAnimation(this)
        }
    }

    private fun letGo() {
        val s = studio ?: return
        drag = Drag.NONE; floating = null
        removeCallbacks(edgeScroll); scrolling = false
        val now = describe(s.block(held))
        if (now != startedAs) onEdited("${call(held)} moved from $startedAs to $now") else s.forget()
        rowScroll = rowScroll.coerceIn(0, maxRowScroll())
        invalidate()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(s: ScaleGestureDetector): Boolean { onPinch(s.scaleFactor); return true }
    }).apply { isQuickScaleEnabled = false }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // taps go through GestureDetector
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                follow?.cancel()
                if (!fling.isFinished) { fling.forceFinished(true); endDrag() }
                downX = e.x; downY = e.y
                level?.let { open ->
                    levelWas = studio!!.sound(open)
                    if (soundRow(e.y) == open && e.x >= gutter && e.x <= levelBar.second + 8 * d) { takeLevel(e.x, stays = true); return true }
                    level = null
                    if (speakerAt(e.x, e.y) == open) return false // it closes what it opened, and is no tap to mute
                }
                gripAt(e.x, e.y)?.let { gripLeft = it; takeSong(Drag.GRIP); return true }
                speakerAt(e.x, e.y)?.let { levelWas = studio!!.sound(it); postDelayed(unfold, HOLD_MS) }
                if (rowAt(e.x, e.y) != null) postDelayed(pickUp, HOLD_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { removeCallbacks(pickUp); removeCallbacks(unfold) }
        }
        when (drag) {
            Drag.LEVEL -> { when (e.actionMasked) { MotionEvent.ACTION_MOVE -> slideLevel(e.x); MotionEvent.ACTION_UP -> letLevelGo(e.x, false); MotionEvent.ACTION_CANCEL -> letLevelGo(e.x, true) }; return true }
            Drag.SONG, Drag.GRIP -> { when (e.actionMasked) { MotionEvent.ACTION_MOVE -> dragSong(e.x); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> letSongGo() }; return true }
            else -> {}
        }
        if (drag == Drag.MOVE) {
            when (e.actionMasked) { MotionEvent.ACTION_MOVE -> follow(e.x, e.y); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> letGo() }
            return true
        }
        pinch.onTouchEvent(e)
        if (!pinch.isInProgress) gestures.onTouchEvent(e)
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && fling.isFinished) endDrag()
        return true
    }

    /** After a fling, once per frame until it has run out. Not in computeScroll, which only runs when something is drawn. */
    private val glide = object : Runnable {
        override fun run() {
            if ((drag != Drag.SCRUB && drag != Drag.ROWS) || !fling.computeScrollOffset()) return
            if (drag == Drag.SCRUB) {
                scrubTo(exact + (fling.currX - flingX) / scale); flingX = fling.currX
                if (exact <= 0.0 || exact >= length) fling.forceFinished(true)
            } else scrollRows(fling.currY)
            if (fling.isFinished) endDrag() else postOnAnimation(this)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { rowScroll = rowScroll.coerceIn(0, maxRowScroll()) }

    // ---- drawing ------------------------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val band = Paint().apply { color = 0xFF1A1A1A.toInt() }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d; strokeJoin = Paint.Join.ROUND }
    private val curve = Path(); private val area = Path()
    private val playhead = Paint().apply { color = Color.WHITE }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * resources.displayMetrics.scaledDensity; typeface = Typeface.create(resources.getFont(R.font.geist), 600, false) }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Color.WHITE }
    private val eye = icon(R.drawable.ic_eye); private val eyeOff = icon(R.drawable.ic_eye_off)
    private val sound = icon(R.drawable.ic_sound); private val soundOff = icon(R.drawable.ic_sound_off)
    private val note = icon(R.drawable.ic_note)
    private val says = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * resources.displayMetrics.scaledDensity; typeface = Typeface.create(resources.getFont(R.font.geist), 500, false); color = 0xFFEDEDED.toInt() }
    private val dashes = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = 0xFF454545.toInt(); pathEffect = android.graphics.DashPathEffect(floatArrayOf(4 * d, 3 * d), 0f) }
    private val veil = Paint().apply { color = 0xAD000000.toInt() }
    private fun icon(id: Int) = context.getDrawable(id)!!.mutate()
    /** Clip ids drawn last time, for tests: only what is on screen. */
    internal val drawn = ArrayList<Int>()

    /** Screen x of the result's time [us]. */
    fun xOf(us: Long) = (width / 2f + (us - position) * scale).toFloat()

    override fun onDraw(c: Canvas) {
        drawn.clear()
        val s = studio ?: return
        val w = width.toFloat(); val h = rowsHeight.toFloat()
        c.save(); c.clipRect(0f, 0f, w, h) // a row half scrolled away doesn't reach into the song's
        if (blocks.isEmpty() && growing == null && whole > 0) {
            val top = rowOnScreen(0).first
            half(c, xOf(0), xOf(whole), top, 0, 0xFF333333.toInt()); half(c, xOf(0), xOf(whole), top, 1, 0xFF1F1F1F.toInt())
            if (layers) s.base?.let { b -> // its sound can be turned down here, so show it
                if (b.heard) loudness[b.file]?.let { curve(c, it, heights(it), xOf(b.offset), xOf(0), xOf(whole), top + blockHeight / 2, top + blockHeight, 0xFF8F8F8F.toInt(), b.volume) }
                drawGutter(c, b.id, 0xFF5C5C5C.toInt(), null, b.heard, top)
            }
            label(c, context.getString(R.string.whole_video), xOf(0), xOf(whole), top, 0xFFEDEDED.toInt())
        }
        // In one row the top clip is drawn last, over what it covers; the held one over all of them.
        val all = blocks
        val order = if (layers) all.indices.filter { rowOnScreen(it).run { second > 0 && first < h } } else all.indices.reversed().sortedBy { floating != null && all[it].id == held }
        for (i in order) {
            val b = all[i]; val top = rowOnScreen(i).first
            val dx = if (b.id == held) floating?.let { ((it - s.start(b)) * scale).toFloat() } ?: 0f else 0f
            c.save(); c.translate(dx, 0f)
            drawBlock(c, s, b, top)
            c.restore()
            if (layers) drawGutter(c, b.id, s.colour(b), b.seen.takeIf { b.id > Studio.WHOLE }, b.heard, top)
        }
        growing?.let { if (!layers || s.blocks.isEmpty()) {
            fill.color = s.colour(s.nextId, growingOf); fill.alpha = 178
            c.drawRoundRect(maxOf(xOf(clipsEnd), -8 * d), rowOnScreen(0).first, maxOf(xOf(clipsEnd + it), xOf(clipsEnd) + 2 * d), rowOnScreen(0).second, 6 * d, 6 * d, fill)
        } }
        c.restore()
        val m = music
        if (m != null) drawSong(c, s, m)
        c.drawRect(w / 2 - 1.5f * d, 0f, w / 2 + 1.5f * d, if (m != null) height.toFloat() else h, playhead)
        if (m == null && layers) drawAdd(c)
        level?.let { drawLevel(c, s, it) }
    }

    /** The empty row: the button that adds a song, or what it is doing about it. */
    private fun drawAdd(c: Canvas) {
        val (top, bottom) = laneOnScreen(); val l = gutter + 8 * d; val r = width - 8 * d
        c.drawRoundRect(l, top + d / 2, r, bottom - d / 2, 6 * d, 6 * d, dashes)
        val text = adding ?: context.getString(R.string.add_sound); val size = (18 * d).toInt()
        val x = (l + r - says.measureText(text) - size - 8 * d) / 2; val y = (top + bottom - size) / 2
        says.alpha = if (adding == null) 255 else 140; note.alpha = says.alpha
        note.setBounds(x.toInt(), y.toInt(), x.toInt() + size, y.toInt() + size); note.draw(c)
        c.drawText(text, x + size + 8 * d, (top + bottom) / 2 + says.textSize * 0.36f, says)
    }

    /** The song: a row with its curve over the full height, or folded a thin line of it. What lies outside the result isn't heard, and is dimmed. */
    private fun drawSong(c: Canvas, s: Studio, m: Studio.Music) {
        val (top, bottom) = laneOnScreen(); val color = Studio.color(m.id); val round = if (layers) 6 * d else 2 * d
        val l0 = xOf(m.offset + m.from); val r0 = xOf(m.offset + m.to)
        val l = maxOf(l0, -8 * d); val r = minOf(maxOf(r0 - d, l0 + 2 * d), width + 8 * d)
        if (r > l) {
            fill.color = darker(color); fill.alpha = if (m.heard) 255 else 90
            c.drawRoundRect(l, top, r, bottom, round, round, fill)
            if (m.heard) song?.let { curve(c, it, it.song, xOf(m.offset), l0, r0, top, bottom, color, m.volume) }
            if (l < xOf(0)) c.drawRect(l, top, xOf(0), bottom, veil)
            if (r > xOf(length)) c.drawRect(maxOf(l, xOf(length)), top, r, bottom, veil)
        }
        if (!layers) return
        val from = xOf(s.songFrom(m)); val to = xOf(s.songTo(m)); val held = picked == m.id
        if (to > from) {
            c.save(); c.clipRect(maxOf(from, gutter.toFloat()), top, to, bottom)
            name.color = Color.WHITE; name.setShadowLayer(3f, 0f, 0f, Color.BLACK)
            c.drawText(m.name, maxOf(from, gutter.toFloat()) + (if (held) 14 else 7) * d, top + blockHeight / 4 + name.textSize * 0.36f, name)
            name.clearShadowLayer(); c.restore()
            if (held) {
                c.drawRoundRect(maxOf(from, -8 * d) + d, top + d, minOf(to, width + 8 * d) - d, bottom - d, 5 * d, 5 * d, outline)
                for (x in floatArrayOf(from, to)) {
                    fill.color = Color.WHITE; c.drawRoundRect(x - 5 * d, top + 5 * d, x + 5 * d, bottom - 5 * d, 5 * d, 5 * d, fill)
                    fill.color = 0xFF0A0A0A.toInt(); c.drawRect(x - 0.75f * d, top + 13 * d, x + 0.75f * d, bottom - 13 * d, fill)
                }
            }
        }
        drawGutter(c, m.id, color, null, m.heard, top)
    }

    /** How loud row [id] is, unfolded over it: filled up to its level, with a notch where it is as recorded. */
    private fun drawLevel(c: Canvas, s: Studio, id: Int) {
        val top = when { id == music?.id -> laneOnScreen().first; blocks.isEmpty() -> rowOnScreen(0).first; else -> rowOnScreen(blocks.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return).first }
        val (l, r) = levelBar; val (heard, volume) = s.sound(id); val color = if (id == music?.id) Studio.color(id) else if (blocks.isEmpty()) 0xFF8F8F8F.toInt() else s.colour(s.block(id))
        val bottom = top + blockHeight; val at = l + (r - l) * volume / Studio.LOUDEST
        c.save(); c.clipRect(0f, 0f, width.toFloat(), if (id == music?.id) height.toFloat() else rowsHeight.toFloat())
        fill.color = 0xFF262626.toInt(); c.drawRoundRect(l, top, r, bottom, 6 * d, 6 * d, fill)
        c.save(); c.clipRect(l, top, at, bottom)
        fill.color = color; fill.alpha = if (heard) 255 else 90; c.drawRoundRect(l, top, r, bottom, 6 * d, 6 * d, fill)
        c.restore()
        fill.color = 0x99FFFFFF.toInt(); ((l + r) / 2).let { c.drawRect(it - d / 2, bottom - 9 * d, it + d / 2, bottom, fill) }
        fill.color = Color.WHITE; c.drawRoundRect(at - 1.5f * d, top, at + 1.5f * d, bottom, 1.5f * d, 1.5f * d, fill)
        says.alpha = 255; says.setShadowLayer(3f, 0f, 0f, Color.BLACK)
        c.drawText("$volume%", r - 10 * d - says.measureText("$volume%"), (top + bottom) / 2 + says.textSize * 0.36f, says)
        says.clearShadowLayer(); c.restore()
    }

    /** A row's speaker, and a clip's eye ([seen]) before it, dimmed when off, with the row's colour down the side. */
    private fun drawGutter(c: Canvas, id: Int, color: Int, seen: Boolean?, heard: Boolean, top: Float) {
        c.drawRect(0f, top, gutter.toFloat(), top + blockHeight, band)
        fill.color = color; c.drawRect(0f, top, 3 * d, top + blockHeight, fill)
        val size = (20 * d).toInt(); val y = (top + (blockHeight - size) / 2).toInt()
        for ((k, on) in arrayOf(seen, heard).withIndex()) {
            if (on == null) continue
            val i = if (k == 0) (if (on) eye else eyeOff) else if (on) sound else soundOff
            val x = (gutter * (1 + 2 * k) / 4f + d - size / 2).toInt()
            i.alpha = if (on) 255 else 90
            i.setBounds(x, y, x + size, y + size); i.draw(c)
        }
    }

    /** The upper (0) or lower (1) half of a block from screen x [l0] to [r0], kept near the screen: Canvas loses precision with bars millions of px wide. */
    private fun half(c: Canvas, l0: Float, r0: Float, top: Float, which: Int, color: Int, alpha: Int = 255): Boolean {
        val l = maxOf(l0, -8 * d); val r = minOf(maxOf(r0 - d, l0 + 2 * d), width + 8 * d)
        if (r <= l) return false
        val y = top + which * blockHeight / 2
        fill.color = color; fill.alpha = alpha
        c.save(); c.clipRect(l, y, r, y + blockHeight / 2)
        c.drawRoundRect(l, top, r, top + blockHeight, 6 * d, 6 * d, fill)
        c.restore()
        return true
    }

    private fun label(c: Canvas, text: String, l0: Float, r: Float, top: Float, color: Int) {
        val l = maxOf(l0, gutter.toFloat()) + 7 * d
        name.color = color
        if (r - l > name.measureText(text) + 4 * d) c.drawText(text, l, top + blockHeight / 4 + name.textSize * 0.36f, name)
    }

    private fun drawBlock(c: Canvas, s: Studio, b: Studio.Block, top: Float) {
        val color = s.colour(b)
        val picture = half(c, xOf(s.videoFrom(b)), xOf(s.videoTo(b)), top, 0, color, if (b.seen) 255 else 64)
        val below = half(c, xOf(s.audioFrom(b)), xOf(s.audioTo(b)), top, 1, darker(color), if (b.heard) 255 else 90)
        if (!picture && !below) return
        drawn += b.id
        if (b.heard) loudness[b.file]?.let { curve(c, it, heights(it), xOf(b.offset), xOf(s.audioFrom(b)), xOf(s.audioTo(b)), top + blockHeight / 2, top + blockHeight, color, b.volume) }
        label(c, if (b.id > Studio.WHOLE) s.label(b) else context.getString(R.string.whole_of, Tints.letter(b.file)), xOf(s.videoFrom(b)), xOf(s.videoTo(b)), top, 0xFF000000.toInt())
        if (picked == b.id) c.drawRoundRect(maxOf(xOf(s.start(b)), -8 * d) + d, top + d, minOf(xOf(s.end(b)), width + 8 * d) - 2 * d, top + blockHeight - d, 5 * d, 5 * d, outline)
    }

    /** What the filmed sound draws per point; null: plain loudness, reckoned as it is drawn. */
    private fun heights(l: Loudness) = if (plainLoudness) null else l.events

    /**
     * The meter's points (every 100 ms of the source, whose time 0 is at [x0]) as a filled curve standing on the bar's floor, from [l0] to
     * [r0]. Points are pinned to the source, so the curve slides with the clip without changing shape, and trimming only uncovers more
     * of it. Turned down to [volume] percent it is that much lower.
     */
    private fun curve(c: Canvas, l: Loudness, heights: FloatArray?, x0: Float, l0: Float, r0: Float, top: Float, bottom: Float, color: Int, volume: Int) {
        if (l.ms.isEmpty()) return
        val left = maxOf(l0, gutter.toFloat()); val right = minOf(r0, width.toFloat())
        if (right <= left) return
        fun height(i: Int) = ((heights?.get(i) ?: ((l.lufs[i] - Loudness.FLOOR) / (l.loudest - Loudness.FLOOR)).coerceIn(0f, 1f)) * volume / Studio.FULL).coerceAtMost(1f)
        val perMs = 1000 * scale
        var i = l.ms.binarySearch((left - x0) / perMs).let { if (it >= 0) it else -it - 1 }.minus(1).coerceIn(0, l.ms.lastIndex)
        val floor = bottom - 1.5f * d; val room = floor - top - 2 * d
        curve.rewind()
        val first = (x0 + l.ms[i] * perMs).toFloat()
        var x = first; var tallest = height(i)
        curve.moveTo(x, floor - tallest * room)
        while (x < right && ++i < l.ms.size) { // up to the first point past the bar; when zoomed out, the tallest of each pixel
            tallest = maxOf(tallest, height(i))
            val at = (x0 + l.ms[i] * perMs).toFloat()
            if (at - x < d && i < l.ms.lastIndex) continue
            x = at; curve.lineTo(x, floor - tallest * room); tallest = 0f
        }
        area.rewind(); area.addPath(curve); area.lineTo(x, floor); area.lineTo(first, floor); area.close()
        ink.color = color; ink.style = Paint.Style.FILL; ink.alpha = 153
        c.save(); c.clipRect(left, top, right, bottom)
        c.drawPath(area, ink)
        ink.style = Paint.Style.STROKE; ink.alpha = 255
        c.drawPath(curve, ink)
        c.restore()
    }

    private fun darker(c: Int) = Color.rgb(Color.red(c) * 2 / 5, Color.green(c) * 2 / 5, Color.blue(c) * 2 / 5)

    private companion object { const val FLING_PX = 1_000_000; const val HOLD_MS = 260L }
}
