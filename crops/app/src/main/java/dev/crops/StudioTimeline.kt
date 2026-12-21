package dev.crops

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Studio timeline: a time ruler, one row per block (video bar over audio bar with its sound curve, in the clip's
 * colour), and the white line in the centre through all of it. Each row starts with an eye and a speaker: tap to hide its
 * picture or mute its sound. Dragging sideways scrubs, up and down scrolls the rows; a tap selects a pair; a long press
 * picks it up to move along the timeline or to another row; a double tap opens it for trimming, with a handle on each end
 * of its picture and its sound. Taps, drags, flings and pinches are recognised by Android (GestureDetector, OverScroller,
 * ScaleGestureDetector); only what is on screen is drawn, so 20 rows cost what the visible ones do.
 */
class StudioTimeline(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** Dragging sideways: start, each new time (µs), end. */
    var onScrubStart: () -> Unit = {}
    var onScrub: (Long) -> Unit = {}
    var onScrubEnd: () -> Unit = {}
    /** A pinch zooms by this factor. */
    var onPinch: (Float) -> Unit = {}

    /** The timeline changed: a line for the log saying how. */
    var onEdited: (String) -> Unit = {}
    /** While a handle is dragged: the source time (µs) at it, then null when the finger lifts. */
    var onHandle: (Long?) -> Unit = {}
    /** A pair was picked up. */
    var onPickUp: () -> Unit = {}
    /** Trimming began or ended. */
    var onTrimming: (Boolean) -> Unit = {}

    var studio: Studio? = null
        set(v) { field = v; follow?.cancel(); rowScroll = 0; shown = -1; selected = null; if (trimming != null) { trimming = null; onTrimming(false) }; invalidate() }
    /** The selected pair, and the one open for trimming. */
    var selected: Int? = null
        private set
    var trimming: Int? = null
        private set
    /** What the sound bars draw, the same as the strip's audio lane: where something happens, or (Settings) plain [loudness]. */
    var loudness: Loudness? = null
        set(v) { field = v; invalidate() }
    var plainLoudness = false
        set(v) { if (field != v) { field = v; invalidate() } }
    /** Timeline time under the white line. */
    var position = 0L
        private set
    /** Screen px per µs of video. */
    var scale = 147 / 1e6
        set(v) { field = v; invalidate() }
    var rowScroll = 0
        private set

    private val d = resources.displayMetrics.density
    val rulerHeight = (18 * d).toInt()
    /** One block: 18 dp of video and 20 dp of audio, tall enough together for a finger. */
    val rowHeight = (44 * d).toInt()
    private val barGap = 1 * d
    /** How much taller the row being trimmed is. */
    val trimExtra = (44 * d).toInt()
    /** The eye and speaker column. */
    val gutter = (72 * d).toInt()

    private fun trimRow() = trimming?.let { id -> studio?.blocks?.indexOfFirst { it.id == id } } ?: -1
    /** A row's top within the rows, before scrolling. */
    private fun rowTop(i: Int) = i * rowHeight + if (trimRow() in 0 until i) trimExtra else 0
    private fun rowHeight(i: Int) = rowHeight + if (i == trimRow()) trimExtra else 0
    private fun maxRowScroll() = (rowTop(studio?.blocks?.size ?: 0) + rulerHeight - height).coerceAtLeast(0)
    /** The row at screen [y], or the nearest one. */
    private fun rowAt(y: Float): Int {
        val inRows = y - rulerHeight + rowScroll; val n = studio?.blocks?.size ?: 0
        return (0 until n).lastOrNull { rowTop(it) <= inRows } ?: 0
    }
    /** Where a row is on screen, top and bottom. */
    internal fun rowOnScreen(i: Int) = (rulerHeight + rowTop(i) - rowScroll).toFloat().let { it to it + rowHeight(i) }
    /** Where picture turns into sound within a row. */
    private fun split(i: Int) = d + (rowHeight(i) - 4 * d) * 0.46f

    fun show(us: Long) {
        val t = us.coerceIn(0, studio?.length ?: 0)
        if (t != position) { position = t; invalidate(); if (drag != Drag.MOVE && drag != Drag.TRIM) followClip() }
    }

    private var shown = -1
    private var follow: android.animation.ValueAnimator? = null

    /** When the picture moves on to another clip whose row is off screen, glide to that row. */
    private fun followClip() {
        val s = studio ?: return
        val id = s.runs()[s.runIndexAt(position)].block?.id ?: return
        if (id == shown) return
        shown = id
        val row = s.blocks.indexOfFirst { it.id == id }
        val top = rowTop(row); val rowHeight = rowHeight(row)
        val space = height - rulerHeight
        if (space <= 0) return
        val to = when { top < rowScroll -> top; top + rowHeight > rowScroll + space -> top + rowHeight - space; else -> return }
        follow?.cancel()
        follow = android.animation.ValueAnimator.ofInt(rowScroll, to).setDuration(180).apply { addUpdateListener { scrollRows(it.animatedValue as Int) }; start() }
    }

    // ---- touch --------------------------------------------------------------------------------------

    private enum class Drag { NONE, SCRUB, ROWS, MOVE, TRIM }
    private var drag = Drag.NONE
    private val fling = OverScroller(context)
    private var flingX = 0
    /** Exact time while a finger scrubs, so slow drags at wide zooms don't lose fractions of a pixel. */
    private var exact = 0.0
    private var exactRow = 0f

    private fun scrubTo(us: Double) {
        exact = us.coerceIn(0.0, (studio?.length ?: 0).toDouble())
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
            if (toggled(e)) return true
            val b = blockAt(e.x, e.y)
            if (b?.id != selected) { selected = b?.id; if (b != null) haptics.play(Feel.RIDGE); invalidate(); Log.i(TAG, "studio select ${b?.let { "#${it.id}" } ?: "nothing"}") }
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (toggled(e)) return true
            blockAt(e.x, e.y)?.let { startTrim(it.id) }
            return true
        }
        override fun onLongPress(e: MotionEvent) { blockAt(e.x, e.y)?.let { pickUp(it, e) } }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (drag == Drag.MOVE) return true
            if (drag == Drag.NONE) { // the first movement decides; the drag then keeps to it
                drag = if (abs(dx) >= abs(dy)) Drag.SCRUB else Drag.ROWS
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
            postInvalidateOnAnimation()
            return true
        }
    })

    // ---- editing --------------------------------------------------------------------------------------

    internal val haptics = Haptics(this)
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val reach = 14 * d
    private fun timeAt(x: Float) = position + ((x - width / 2f) / scale).toLong()
    /** How close edges catch: the same distance on screen at every zoom. */
    private val catchUs get() = (9 * d / scale).toLong()

    /** The pair under a finger, a little around it included. */
    private fun blockAt(x: Float, y: Float): Studio.Block? {
        val s = studio ?: return null
        if (x < gutter || y < rulerHeight || s.blocks.isEmpty()) return null
        val i = rowAt(y); val b = s.blocks[i]
        return b.takeIf { y < rowOnScreen(i).second && x >= xOf(s.start(b)) - reach && x <= xOf(s.end(b)) + reach }
    }

    /** A tap on a row's eye or speaker. */
    private fun toggled(e: MotionEvent): Boolean {
        val s = studio ?: return false
        if (e.x >= gutter || e.y < rulerHeight || s.blocks.isEmpty()) return false
        val i = rowAt(e.y); val b = s.blocks[i]
        if (e.y >= rowOnScreen(i).second) return false
        val eye = e.x < gutter / 2
        if (eye) s.toggleVideo(b.id) else s.toggleAudio(b.id)
        haptics.play(Feel.DETENT)
        invalidate()
        val now = s.block(b.id)
        onEdited("#${b.id} " + if (eye) (if (now.seen) "picture shown" else "picture hidden") else if (now.heard) "sound on" else "sound muted")
        return true
    }

    // One drag of a pair or a handle. Both follow the finger's time, so they keep up while the timeline scrolls under it.
    private var held = 0                       // clip id
    private var grip: Studio.Edge? = null      // the handle, when trimming
    private var grab = 0L                      // finger time minus the thing's time
    private var downX = 0f; private var downY = 0f; private var fingerX = 0f; private var fingerY = 0f
    private var moved = false
    private var caught: Long? = null
    private var walled = false
    private var startedAs = ""

    private fun describe(b: Studio.Block) = studio!!.run { "row ${blocks.indexOf(b) + 1}, picture ${videoFrom(b) / 1000}..${videoTo(b) / 1000} ms (f${b.video.first}..f${b.video.last}), sound ${audioFrom(b) / 1000}..${audioTo(b) / 1000} ms" }

    private fun pickUp(b: Studio.Block, e: MotionEvent) {
        selected = b.id
        hold(Drag.MOVE, b, e.x, e.y)
        grab = timeAt(e.x) - b.offset
        haptics.play(Feel.GRAB)
        onPickUp()
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidate()
    }

    private fun hold(what: Drag, b: Studio.Block, x: Float, y: Float) {
        drag = what; held = b.id; downX = x; downY = y; fingerX = x; fingerY = y; moved = false; caught = null; walled = true; exactRow = rowScroll.toFloat(); startedAs = describe(b)
    }

    /** The finger is at [x], [y]: bring the pair or the handle there. */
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
        val was = s.block(held)
        val now: Long?; val wall: Boolean
        if (drag == Drag.MOVE) {
            now = s.place(held, timeAt(x) - grab, position, catchUs)
            wall = s.start(s.block(held)) == 0L
            val row = rowAt(y)
            if (row != s.blocks.indexOfFirst { it.id == held }) { s.toRow(held, row); haptics.play(Feel.DETENT) }
        } else {
            val g = grip!!
            now = s.trim(held, g, timeAt(x) - grab, position, catchUs)
            val b = s.block(held)
            wall = s.atWall(b, g)
            if (b.video != was.video && now == null) tick()
            onHandle(when (g) { Studio.Edge.VIDEO_IN -> s.pts[b.video.first]; Studio.Edge.VIDEO_OUT -> s.pts[b.video.last]; Studio.Edge.AUDIO_IN -> b.audioFrom; Studio.Edge.AUDIO_OUT -> b.audioTo })
        }
        if (wall && !walled) haptics.play(Feel.STOP) else if (now != null && now != caught) haptics.play(Feel.DETENT)
        caught = now; walled = wall
        invalidate()
    }

    private var tickedAt = 0L
    private fun tick() { val t = SystemClock.uptimeMillis(); if (t - tickedAt >= 12) { tickedAt = t; haptics.play(Feel.RIDGE) } }

    /** Holding a pair or a handle near the side scrolls the timeline, near the top or bottom the rows; faster further out. */
    private var scrolledAt = 0L
    private var scrolling = false
    /** How hard a finger at [x], [y] pushes sideways and up or down: 0 away from the edges, 1 right at them. */
    private fun push(x: Float, y: Float): FloatArray {
        val zone = 44 * d
        fun at(v: Float, from: Float, to: Float) = when { v < from + zone -> maxOf(-1f, (v - from - zone) / zone); v > to - zone -> minOf(1f, (v - to + zone) / zone); else -> 0f }
        return floatArrayOf(at(x, gutter.toFloat(), width.toFloat()), if (drag == Drag.MOVE && maxRowScroll() > 0) at(y, rulerHeight.toFloat(), height.toFloat()) else 0f)
    }
    private val edgeScroll = object : Runnable {
        override fun run() { // runs only while there is something to scroll
            scrolling = false
            if (drag != Drag.MOVE && drag != Drag.TRIM) return
            val t = SystemClock.uptimeMillis(); val dt = (t - scrolledAt).coerceAtMost(50); scrolledAt = t
            val (sideways, down) = push(fingerX, fingerY)
            val at = position; val row = exactRow
            show(position + (sideways * 900 * d * dt / 1000 / scale).toLong())
            if (down != 0f) { exactRow = (exactRow + down * 400 * d * dt / 1000).coerceIn(0f, maxRowScroll().toFloat()); scrollRows(exactRow.roundToInt()) }
            if (dt > 0 && position == at && exactRow == row) return
            bringHere(fingerX, fingerY)
            scrolling = true; postOnAnimation(this)
        }
    }

    private fun letGo() {
        val was = drag; val s = studio ?: return
        drag = Drag.NONE; grip = null
        removeCallbacks(edgeScroll); scrolling = false
        if (moved) { // everything shifts right if a trim reached before 0; the picture under the white line stays put
            val shift = s.settle()
            position = (position + shift).coerceIn(0, s.length)
            onEdited("#$held ${if (was == Drag.MOVE) "moved" else "trimmed"} from $startedAs to ${describe(s.block(held))}" + if (shift > 0) ", all ${shift / 1000} ms later" else "")
        }
        if (was == Drag.TRIM) onHandle(null)
        rowScroll = rowScroll.coerceIn(0, maxRowScroll())
        invalidate()
    }

    private var before = emptyList<Studio.Block>()
    private var beforeAt = 0L

    private fun startTrim(id: Int) {
        if (trimming == id) return
        if (trimming != null) endTrim(true)
        val s = studio ?: return
        before = s.blocks; beforeAt = position
        selected = id; trimming = id
        haptics.play(Feel.GRAB)
        val i = trimRow(); val space = height - rulerHeight // the taller row stays in sight
        scrollRows(rowScroll.coerceIn(minOf(rowTop(i) + rowHeight(i) - space, rowTop(i)), rowTop(i)))
        Log.i(TAG, "studio trim #$id: ${describe(s.block(id))}")
        onTrimming(true)
        invalidate()
    }

    /** Leave trimming, keeping what was done ([apply]) or going back to how it was. */
    fun endTrim(apply: Boolean) {
        val id = trimming ?: return; val s = studio ?: return
        trimming = null
        val changed = s.blocks != before
        if (!apply && changed) { s.restore(before); position = beforeAt.coerceIn(0, s.length) }
        rowScroll = rowScroll.coerceIn(0, maxRowScroll())
        haptics.play(Feel.DETENT)
        onTrimming(false)
        invalidate()
        Log.i(TAG, "studio trim #$id ${if (apply) "applied" else "discarded"}${if (changed) "" else ", nothing changed"}")
        if (!apply && changed) onEdited("#$id trim undone")
    }

    /** The handle a finger at [x], [y] takes: the nearest end of the bar it is on. */
    private fun gripAt(x: Float, y: Float): Studio.Edge? {
        val s = studio ?: return null
        val i = trimRow()
        if (i < 0 || x < gutter) return null
        val (top, bottom) = rowOnScreen(i)
        if (y < maxOf(top, rulerHeight.toFloat()) || y >= bottom) return null
        val b = s.blocks[i]; val video = y < top + split(i)
        val (l, r) = if (video) Studio.Edge.VIDEO_IN to Studio.Edge.VIDEO_OUT else Studio.Edge.AUDIO_IN to Studio.Edge.AUDIO_OUT
        val xl = xOf(s.edge(b, l)); val xr = xOf(s.edge(b, r))
        val e = if (x < (xl + xr) / 2) l else r
        return e.takeIf { abs(x - if (e == l) xl else xr) <= 28 * d }
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(s: ScaleGestureDetector): Boolean { onPinch(s.scaleFactor); return true }
    }).apply { isQuickScaleEnabled = false } // double-tap is for trimming

    @android.annotation.SuppressLint("ClickableViewAccessibility") // taps go through GestureDetector
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            follow?.cancel()
            if (!fling.isFinished) { fling.forceFinished(true); endDrag() }
            grip = gripAt(e.x, e.y)
            // Only pairs can be picked up: elsewhere, resting before a drag still scrubs.
            gestures.setIsLongpressEnabled(trimming == null && blockAt(e.x, e.y) != null)
        }
        if (drag == Drag.MOVE || drag == Drag.TRIM) {
            when (e.actionMasked) { MotionEvent.ACTION_MOVE -> follow(e.x, e.y); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> letGo() }
            return true
        }
        val g = grip
        if (g != null && e.pointerCount == 1) { // a handle: no other gesture starts on it
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
                MotionEvent.ACTION_MOVE -> if (abs(e.x - downX) >= slop) studio!!.let { s ->
                    val b = s.block(trimming!!)
                    grab = timeAt(downX) - s.edge(b, g)
                    hold(Drag.TRIM, b, downX, downY)
                    haptics.play(Feel.GRAB)
                    follow(e.x, e.y)
                }
                else -> grip = null
            }
            if (e.actionMasked != MotionEvent.ACTION_DOWN) return true
        }
        pinch.onTouchEvent(e)
        if (g == null && !pinch.isInProgress) gestures.onTouchEvent(e)
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && fling.isFinished) endDrag()
        return true
    }

    override fun computeScroll() {
        if (drag == Drag.NONE || !fling.computeScrollOffset()) return
        if (drag == Drag.SCRUB) {
            scrubTo(exact + (fling.currX - flingX) / scale); flingX = fling.currX
            if (exact <= 0.0 || exact >= (studio?.length ?: 0)) fling.forceFinished(true)
        } else scrollRows(fling.currY)
        if (fling.isFinished) endDrag() else postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { rowScroll = rowScroll.coerceIn(0, maxRowScroll()) }

    // ---- drawing ------------------------------------------------------------------------------------------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lane = Paint().apply { color = MaterialColors.getColor(this@StudioTimeline, com.google.android.material.R.attr.colorSurfaceContainerLow) }
    private val band = Paint().apply { color = MaterialColors.getColor(this@StudioTimeline, com.google.android.material.R.attr.colorSurfaceContainerHigh) }
    private val line = Paint().apply { color = 0xA6FFFFFF.toInt(); strokeWidth = d }
    private var lines = FloatArray(512)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d; strokeJoin = Paint.Join.ROUND }
    private val curve = Path(); private val area = Path()
    private val playhead = Paint().apply { color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 9.5f * resources.displayMetrics.scaledDensity; fontFeatureSettings = "tnum" }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6000000.toInt(); textSize = 11 * resources.displayMetrics.scaledDensity; isFakeBoldText = true; strokeWidth = 1.5f * d }
    /** Clip ids drawn last time, for tests: only the rows on screen. */
    internal val drawn = ArrayList<Int>()

    /** Screen x of timeline time [us]. */
    fun xOf(us: Long) = (width / 2f + (us - position) * scale).toFloat()

    override fun onDraw(c: Canvas) {
        drawn.clear()
        val s = studio ?: return
        val w = width.toFloat(); val h = height.toFloat()
        c.save(); c.clipRect(0f, rulerHeight.toFloat(), w, h)
        for (i in rowAt(rulerHeight.toFloat())..s.blocks.lastIndex) {
            val (top, bottom) = rowOnScreen(i)
            if (top >= h) break
            c.drawRect(0f, top, w, bottom - 2 * d, lane)
            drawBlock(c, s, s.blocks[i], top + d, top + split(i), bottom - 3 * d)
            drawGutter(c, s.blocks[i], top, bottom - 2 * d)
            drawn += s.blocks[i].id
        }
        c.restore()
        drawRuler(c, s, w)
        c.drawRect(w / 2 - 1.5f * d, 0f, w / 2 + 1.5f * d, h, playhead)
    }

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Color.WHITE }
    private val eye = icon(R.drawable.ic_eye); private val eyeOff = icon(R.drawable.ic_eye_off)
    private val sound = icon(R.drawable.ic_sound); private val soundOff = icon(R.drawable.ic_sound_off)
    private fun icon(id: Int) = context.getDrawable(id)!!.mutate()

    /** A row's eye and speaker, dimmed when off, with the clip's colour down the side. */
    private fun drawGutter(c: Canvas, b: Studio.Block, top: Float, bottom: Float) {
        c.drawRect(0f, top, gutter.toFloat(), bottom, band)
        fill.color = Studio.color(b.id); c.drawRect(0f, top, 3 * d, bottom, fill)
        val size = (22 * d).toInt(); val y = ((top + bottom) / 2 - size / 2).toInt()
        for ((k, on) in arrayOf(b.seen, b.heard).withIndex()) {
            val i = if (k == 0) (if (on) eye else eyeOff) else if (on) sound else soundOff
            val x = (gutter * (1 + 2 * k) / 4f + d - size / 2).toInt()
            i.alpha = if (on) 255 else 110
            i.setBounds(x, y, x + size, y + size); i.draw(c)
        }
    }

    private fun drawBlock(c: Canvas, s: Studio, b: Studio.Block, top: Float, mid: Float, bottom: Float) {
        val color = Studio.color(b.id)
        val dim = if (trimming != null && trimming != b.id) 0.35f else 1f
        fun bar(from: Long, to: Long, y0: Float, y1: Float, color: Int, on: Boolean): Boolean {
            // Kept near the screen: Canvas loses precision with bars millions of px wide.
            val l = maxOf(xOf(from), -8 * d); val r = minOf(maxOf(xOf(to), xOf(from) + 2 * d), width + 8 * d)
            if (r <= l) return false
            fill.color = color; fill.alpha = (255 * dim * if (on) 1f else 0.25f).toInt()
            c.drawRoundRect(l, y0, r, y1, 4 * d, 4 * d, fill)
            if (selected == b.id) { val e = outline.strokeWidth / 2; c.drawRoundRect(l + e, y0 + e, maxOf(r - e, l + e), y1 - e, 3 * d, 3 * d, outline) }
            if (trimming == b.id) for (x in floatArrayOf(xOf(from), xOf(to))) { // the handles
                val h = (y1 - y0) * 0.14f
                c.drawRoundRect(x - 5 * d, y0 + h, x + 5 * d, y1 - h, 5 * d, 5 * d, playhead)
                c.drawLine(x, y0 + 2.4f * h, x, y1 - 2.4f * h, name)
            }
            return true
        }
        if (bar(s.videoFrom(b), s.videoTo(b), top, mid, color, b.seen)) {
            val l = maxOf(xOf(s.videoFrom(b)), gutter.toFloat()) + if (trimming == b.id) 6 * d else 0f
            val r = xOf(s.videoTo(b)); val label = "#${b.id}"
            if (r - l > name.measureText(label) + 8 * d) c.drawText(label, l + 5 * d, (top + mid) / 2 + name.textSize * 0.36f, name)
        }
        if (bar(s.audioFrom(b), s.audioTo(b), mid + barGap, bottom, darker(color), b.heard) && b.heard) drawSound(c, s, b, mid + barGap, bottom, color)
    }

    /**
     * The meter's points (every 100 ms of the source) as a filled curve standing on the bar's floor. Points are pinned to
     * the source, so the curve slides with the clip without changing shape, and trimming only uncovers more of it.
     */
    private fun drawSound(c: Canvas, s: Studio, b: Studio.Block, top: Float, bottom: Float, color: Int) {
        val l = loudness ?: return
        if (l.ms.isEmpty()) return
        val left = maxOf(xOf(s.audioFrom(b)), gutter.toFloat()); val right = minOf(xOf(s.audioTo(b)), width.toFloat())
        if (right <= left) return
        fun height(i: Int) = if (plainLoudness) ((l.lufs[i] - Loudness.FLOOR) / (l.loudest - Loudness.FLOOR)).coerceIn(0f, 1f) else l.events[i]
        val x0 = xOf(b.offset); val perMs = 1000 * scale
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
        val alpha = if (trimming != null && trimming != b.id) 90 else 255
        ink.color = color; ink.style = Paint.Style.FILL; ink.alpha = alpha * 6 / 10
        c.save(); c.clipRect(left, top, right, bottom)
        c.drawPath(area, ink)
        ink.style = Paint.Style.STROKE; ink.alpha = alpha
        c.drawPath(curve, ink)
        c.restore()
    }

    private fun darker(c: Int) = Color.rgb(Color.red(c) * 2 / 5, Color.green(c) * 2 / 5, Color.blue(c) * 2 / 5)

    private fun drawRuler(c: Canvas, s: Studio, w: Float) {
        c.drawRect(0f, 0f, w, rulerHeight.toFloat(), band)
        val major = Ruler.majorMs(1 / scale / 1000, 64 * d); val minor = Ruler.minorMs(major); val decimals = Ruler.decimals(major)
        val end = minOf(s.length, position + (w / 2 / scale).toLong()) / 1000
        var t = maxOf(0L, position - (w / 2 / scale).toLong()) / 1000 / major * major // from a label left of the screen, so it slides out whole
        var n = 0
        while (t <= end) {
            val x = xOf(t * 1000); val isMajor = t % major == 0L
            if (n + 4 > lines.size) lines = lines.copyOf(lines.size * 2)
            lines[n++] = x; lines[n++] = if (isMajor) 0f else rulerHeight - 5 * d; lines[n++] = x; lines[n++] = rulerHeight.toFloat()
            if (isMajor) c.drawText(Ruler.label(t, decimals), x + 3 * d, rulerHeight - 5 * d, text)
            t += minor
        }
        c.drawLines(lines, 0, n, line)
    }

    private companion object { const val FLING_PX = 1_000_000 }
}
