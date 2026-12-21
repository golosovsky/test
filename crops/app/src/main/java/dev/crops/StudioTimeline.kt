package dev.crops

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.OverScroller
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Studio timeline: a time ruler, one row per block (video bar over audio bar with its waveform, in the clip's
 * colour), and the white line in the centre through all of it. Dragging sideways scrubs, up and down scrolls the rows.
 * Gestures, flings and pinches are Android's (GestureDetector, OverScroller, ScaleGestureDetector); only what is on
 * screen is drawn, so 20 rows cost what the visible ones do.
 */
class StudioTimeline(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    /** Dragging sideways: start, each new time (µs), end. */
    var onScrubStart: () -> Unit = {}
    var onScrub: (Long) -> Unit = {}
    var onScrubEnd: () -> Unit = {}
    /** A pinch asks for one zoom step. */
    var onPinch: (Int) -> Unit = {}

    var studio: Studio? = null
        set(v) { field = v; follow?.cancel(); rowScroll = 0; shown = -1; invalidate() }
    var wave: Wave? = null
        set(v) { field = v; invalidate() }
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
    private val videoHeight = 18 * d

    private fun maxRowScroll() = ((studio?.blocks?.size ?: 0) * rowHeight + rulerHeight - height).coerceAtLeast(0)

    fun show(us: Long) {
        val t = us.coerceIn(0, studio?.length ?: 0)
        if (t != position) { position = t; invalidate(); followClip() }
    }

    private var shown = -1
    private var follow: android.animation.ValueAnimator? = null

    /** When the picture moves on to another clip whose row is off screen, glide to that row. */
    private fun followClip() {
        val s = studio ?: return
        val id = s.runs()[s.runIndexAt(position)].block?.id ?: return
        if (id == shown) return
        shown = id
        val top = s.blocks.indexOfFirst { it.id == id } * rowHeight
        val space = height - rulerHeight
        if (space <= 0) return
        val to = when { top < rowScroll -> top; top + rowHeight > rowScroll + space -> top + rowHeight - space; else -> return }
        follow?.cancel()
        follow = android.animation.ValueAnimator.ofInt(rowScroll, to).setDuration(180).apply { addUpdateListener { scrollRows(it.animatedValue as Int) }; start() }
    }

    // ---- touch --------------------------------------------------------------------------------------

    private enum class Drag { NONE, SCRUB, ROWS }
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
        override fun onDown(e: MotionEvent): Boolean {
            follow?.cancel()
            if (!fling.isFinished) { fling.forceFinished(true); endDrag() }
            return true
        }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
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
    }).apply { setIsLongpressEnabled(false) }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var acc = 1f
        override fun onScaleBegin(s: ScaleGestureDetector): Boolean { acc = 1f; return true }
        override fun onScale(s: ScaleGestureDetector): Boolean { // the same steps as on the Crops strip
            acc *= s.scaleFactor
            if (acc > 1.35f) { onPinch(+1); acc = 1f } else if (acc < 0.74f) { onPinch(-1); acc = 1f }
            return true
        }
    })

    @android.annotation.SuppressLint("ClickableViewAccessibility") // nothing to click yet
    override fun onTouchEvent(e: MotionEvent): Boolean {
        pinch.onTouchEvent(e)
        if (!pinch.isInProgress) gestures.onTouchEvent(e)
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
    private val waveform = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d }
    private val playhead = Paint().apply { color = Color.WHITE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 9.5f * resources.displayMetrics.scaledDensity; fontFeatureSettings = "tnum" }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE6000000.toInt(); textSize = 11 * resources.displayMetrics.scaledDensity; isFakeBoldText = true }
    private var lines = FloatArray(512)
    /** Clip ids drawn last time, for tests: only the rows on screen. */
    internal val drawn = ArrayList<Int>()

    /** Screen x of timeline time [us]. */
    fun xOf(us: Long) = (width / 2f + (us - position) * scale).toFloat()

    override fun onDraw(c: Canvas) {
        drawn.clear()
        val s = studio ?: return
        val w = width.toFloat(); val h = height.toFloat()
        c.save(); c.clipRect(0f, rulerHeight.toFloat(), w, h)
        val first = rowScroll / rowHeight
        for (i in first..minOf(s.blocks.lastIndex, (rowScroll + height - rulerHeight) / rowHeight)) {
            val top = (rulerHeight + i * rowHeight - rowScroll).toFloat()
            c.drawRect(0f, top, w, top + rowHeight - 2 * d, lane)
            drawBlock(c, s, s.blocks[i], top + d)
            drawn += s.blocks[i].id
        }
        c.restore()
        drawRuler(c, s, w)
        c.drawRect(w / 2 - 1.5f * d, 0f, w / 2 + 1.5f * d, h, playhead)
    }

    private fun drawBlock(c: Canvas, s: Studio, b: Studio.Block, top: Float) {
        val color = Studio.color(b.id)
        val mid = top + videoHeight; val bottom = top + rowHeight - 4 * d
        fun bar(from: Long, to: Long, y0: Float, y1: Float, color: Int): Boolean {
            // Kept near the screen: Canvas loses precision with bars millions of px wide.
            val l = maxOf(xOf(from), -8 * d); val r = minOf(maxOf(xOf(to), xOf(from) + 2 * d), width + 8 * d)
            if (r <= l) return false
            fill.color = color
            c.drawRoundRect(l, y0, r, y1, 4 * d, 4 * d, fill)
            return true
        }
        if (bar(s.videoFrom(b), s.videoTo(b), top, mid, color)) {
            val l = maxOf(xOf(s.videoFrom(b)), 0f); val r = xOf(s.videoTo(b)); val label = "#${b.id}"
            if (r - l > name.measureText(label) + 8 * d) c.drawText(label, l + 5 * d, mid - 5 * d, name)
        }
        if (bar(s.audioFrom(b), s.audioTo(b), mid + barGap, bottom, darker(color))) drawWave(c, s, b, mid + barGap, bottom, color)
    }

    /** The source's peaks, on a time grid fixed to the source so bars slide with the clip and never shimmer. */
    private fun drawWave(c: Canvas, s: Studio, b: Studio.Block, top: Float, bottom: Float, color: Int) {
        val wave = wave ?: return
        val step = maxOf(1.0, 3 * d / scale / 1000) // ms per bar
        val from = maxOf(s.audioFrom(b), position - (width / 2 / scale).toLong()) - b.offset
        val to = minOf(s.audioTo(b), position + (width / 2 / scale).toLong()) - b.offset
        val i0 = Math.ceil(from / 1000.0 / step).toLong(); val i1 = Math.floor(to / 1000.0 / step).toLong() - 1
        val mid = (top + bottom) / 2; val half = (bottom - top) / 2 - d
        var n = 0
        for (i in i0..i1) {
            val ms = i * step
            if (ms >= wave.lengthMs) break
            val v = maxOf(0.5f, wave.peak(ms, ms + step).toFloat() / wave.loudest * half)
            val x = xOf(b.offset + ((ms + step / 2) * 1000).toLong())
            if (n + 4 > lines.size) lines = lines.copyOf(lines.size * 2)
            lines[n++] = x; lines[n++] = mid - v; lines[n++] = x; lines[n++] = mid + v
        }
        waveform.color = color
        c.drawLines(lines, 0, n, waveform)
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
