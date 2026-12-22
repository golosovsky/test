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
 * result and to another row. With nothing cut, the result is the whole video. Taps, drags, flings and pinches are recognised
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

    var studio: Studio? = null
        set(v) { field = v; follow?.cancel(); rowScroll = 0; shown = -1; invalidate() }
    /** The length of the whole video (µs): the result while nothing is cut. */
    var whole = 0L
        set(v) { field = v; invalidate() }
    /** The length of a clip being made: it grows at the end, in the colour it will get. */
    var growing: Long? = null
        set(v) { if (field != v) { field = v; if (v != null) position = length; invalidate() } }
    var picked: Int? = null
        set(v) { field = v; invalidate() }
    /** One row per clip. */
    var layers = false
        set(v) { if (field != v) { field = v; rowScroll = 0; shown = -1; requestLayout(); invalidate() } }
    /** What the sound halves draw, the same as the strip's audio lane: where something happens, or (Settings) plain [loudness]. */
    var loudness: Loudness? = null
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

    private val blocks get() = studio?.blocks.orEmpty()
    val length get() = (if (blocks.isEmpty() && growing == null) whole else studio?.length ?: 0L) + (growing ?: 0L)

    private val d = resources.displayMetrics.density
    /** One block of 40 dp, picture over sound, and the room around it. */
    val rowHeight = (44 * d).toInt()
    private val blockHeight = 40 * d
    private val rowsTop get() = if (layers) (4 * d).toInt() else (3 * d).toInt()
    /** The eye and speaker column. */
    val gutter get() = if (layers) (84 * d).toInt() else 0

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ((if (layers) 142 else 46) * d).toInt())

    private fun maxRowScroll() = if (layers) (rowsTop + blocks.size * rowHeight - height).coerceAtLeast(0) else 0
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
        val top = s.blocks.indexOfFirst { it.id == id } * rowHeight
        val space = height - rowsTop
        follow?.cancel() // towards a clip already passed
        if (space <= 0) return
        val to = when { top < rowScroll -> top; top + rowHeight > rowScroll + space -> top + rowHeight - space; else -> return }
        follow = android.animation.ValueAnimator.ofInt(rowScroll, to).setDuration(180).apply { addUpdateListener { scrollRows(it.animatedValue as Int) }; start() }
    }

    // ---- touch --------------------------------------------------------------------------------------

    private enum class Drag { NONE, SCRUB, ROWS, MOVE }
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
            if (!toggled(e)) onPick(blockAt(e.x, e.y)?.id?.takeIf { it != picked })
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (drag == Drag.MOVE) return true
            removeCallbacks(pickUp)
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
        fun Studio.Block.near() = x >= xOf(s.start(this)) - reach && x <= xOf(s.end(this)) + reach
        if (layers) { val i = rowAt(y); return s.blocks.getOrNull(i)?.takeIf { y in rowOnScreen(i).first..rowOnScreen(i).second && it.near() } }
        return s.blocks.firstOrNull { x >= xOf(s.start(it)) && x < xOf(s.end(it)) } ?: s.blocks.firstOrNull { it.near() }
    }

    /** A tap on a row's eye or speaker. */
    private fun toggled(e: MotionEvent): Boolean {
        val s = studio ?: return false
        val b = s.blocks.getOrNull(rowAt(e.y))
        if (e.x >= gutter || b == null || e.y !in rowOnScreen(rowAt(e.y)).run { first..second }) return false
        val eye = e.x < gutter / 2
        if (eye) s.toggleVideo(b.id) else s.toggleAudio(b.id)
        haptics.play(Feel.DETENT)
        invalidate()
        val now = s.block(b.id)
        onEdited("#${b.id} " + if (eye) (if (now.seen) "picture shown" else "picture hidden") else if (now.heard) "sound on" else "sound muted")
        return true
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
        val b = blockAt(downX, downY) ?: return@Runnable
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
        return floatArrayOf(at(x, gutter.toFloat(), width.toFloat()), if (maxRowScroll() > 0) at(y, 0f, height.toFloat()) else 0f)
    }
    private val edgeScroll = object : Runnable {
        override fun run() { // runs only while there is something to scroll
            scrolling = false
            if (drag != Drag.MOVE) return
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
        val s = studio ?: return
        drag = Drag.NONE; floating = null
        removeCallbacks(edgeScroll); scrolling = false
        val now = describe(s.block(held))
        if (now != startedAs) onEdited("#$held moved from $startedAs to $now") else s.forget()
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
                if (blockAt(e.x, e.y) != null) postDelayed(pickUp, HOLD_MS)
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(pickUp)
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
    private fun icon(id: Int) = context.getDrawable(id)!!.mutate()
    /** Clip ids drawn last time, for tests: only what is on screen. */
    internal val drawn = ArrayList<Int>()

    /** Screen x of the result's time [us]. */
    fun xOf(us: Long) = (width / 2f + (us - position) * scale).toFloat()

    override fun onDraw(c: Canvas) {
        drawn.clear()
        val s = studio ?: return
        val w = width.toFloat(); val h = height.toFloat()
        if (s.blocks.isEmpty() && growing == null && whole > 0) {
            val top = rowOnScreen(0).first
            half(c, xOf(0), xOf(whole), top, 0, 0xFF333333.toInt()); half(c, xOf(0), xOf(whole), top, 1, 0xFF1F1F1F.toInt())
            label(c, context.getString(R.string.whole_video), xOf(0), xOf(whole), top, 0xFFEDEDED.toInt())
        }
        // In one row the top clip is drawn last, over what it covers; the held one over all of them.
        val order = if (layers) s.blocks.indices.filter { rowOnScreen(it).run { second > 0 && first < h } } else s.blocks.indices.reversed().sortedBy { floating != null && s.blocks[it].id == held }
        for (i in order) {
            val b = s.blocks[i]; val top = rowOnScreen(i).first
            val dx = if (b.id == held) floating?.let { ((it - s.start(b)) * scale).toFloat() } ?: 0f else 0f
            c.save(); c.translate(dx, 0f)
            drawBlock(c, s, b, top)
            c.restore()
            if (layers) drawGutter(c, b, top)
        }
        growing?.let { if (!layers || s.blocks.isEmpty()) {
            fill.color = Studio.color(s.nextId); fill.alpha = 178
            c.drawRoundRect(maxOf(xOf(s.length), -8 * d), rowOnScreen(0).first, maxOf(xOf(s.length + it), xOf(s.length) + 2 * d), rowOnScreen(0).second, 6 * d, 6 * d, fill)
        } }
        c.drawRect(w / 2 - 1.5f * d, 0f, w / 2 + 1.5f * d, h, playhead)
    }

    /** A row's eye and speaker, dimmed when off, with the clip's colour down the side. */
    private fun drawGutter(c: Canvas, b: Studio.Block, top: Float) {
        c.drawRect(0f, top, gutter.toFloat(), top + blockHeight, band)
        fill.color = Studio.color(b.id); c.drawRect(0f, top, 3 * d, top + blockHeight, fill)
        val size = (20 * d).toInt(); val y = (top + (blockHeight - size) / 2).toInt()
        for ((k, on) in arrayOf(b.seen, b.heard).withIndex()) {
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
        val color = Studio.color(b.id)
        val picture = half(c, xOf(s.videoFrom(b)), xOf(s.videoTo(b)), top, 0, color, if (b.seen) 255 else 64)
        val below = half(c, xOf(s.audioFrom(b)), xOf(s.audioTo(b)), top, 1, darker(color), if (b.heard) 255 else 90)
        if (!picture && !below) return
        drawn += b.id
        if (b.heard) drawSound(c, s, b, top + blockHeight / 2, top + blockHeight, color)
        label(c, "#${b.id}", xOf(s.videoFrom(b)), xOf(s.videoTo(b)), top, 0xFF000000.toInt())
        if (picked == b.id) c.drawRoundRect(maxOf(xOf(s.start(b)), -8 * d) + d, top + d, minOf(xOf(s.end(b)), width + 8 * d) - 2 * d, top + blockHeight - d, 5 * d, 5 * d, outline)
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
