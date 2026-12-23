package dev.crops

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.PathInterpolator
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The frame over the preview that picks what is kept ([Crop]), with its thirds. Folded away, the preview shows just that part. The player's
 * view ([picture]) is only moved, scaled and clipped by Android, so a crop costs playback nothing, and without one nothing is touched.
 */
class CropView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    lateinit var picture: View
    /** A drag begins; the crop is now this (null: all of it), and whether it has just taken a shape; the drag is over. */
    var onBegin: () -> Unit = {}
    var onChange: (Crop?, Boolean) -> Unit = { _, _ -> }
    var onEnd: () -> Unit = {}

    var open = false
        private set
    var crop: Crop? = null
        private set
    /** The upright picture in pixels; 0 while there is none. */
    private var wide = 0; private var high = 0
    /** One more shape the frame catches on: the result's, where this isn't the video that gives it. */
    var also: Double? = null
    /** Kept free above and below the open frame: the name's and the time's pills. */
    var above = 0; var below = 0

    private val d = resources.displayMetrics.density
    /** Pixels per pixel of the video, where its top left corner is, and the part of it in sight. */
    private class Place(val scale: Float, val x: Float, val y: Float, val seen: Crop)
    private var place: Place? = null
    private var goal: Place? = null
    private var shade = 0f
    private var run: ValueAnimator? = null

    /** Show [crop] of a [width] x [height] picture, with the frame or folded away. */
    fun show(width: Int, height: Int, crop: Crop?, open: Boolean = this.open, animate: Boolean = true) {
        if (width == wide && height == high && crop == this.crop && open == this.open && place != null) return
        val same = width == wide && height == high && place != null
        wide = width; high = height; this.crop = crop; this.open = open
        settle(animate && same)
    }

    private fun fit(open: Boolean): Place? {
        if (wide == 0 || high == 0 || width == 0 || height == 0) return null
        val seen = if (open) Crop.ALL else crop ?: Crop.ALL
        val side = if (open) SIDE_DP * d else 0f; val top = if (open) above + GAP_DP * d else 0f; val bottom = if (open) below + GAP_DP * d else 0f
        val w = (seen.w * wide).toFloat(); val h = (seen.h * high).toFloat(); val room = maxOf(1f, height - top - bottom)
        val s = minOf((width - 2 * side) / w, room / h)
        return Place(s, (width - w * s) / 2 - (seen.x * wide).toFloat() * s, top + (room - h * s) / 2 - (seen.y * high).toFloat() * s, seen)
    }

    private fun settle(animate: Boolean) {
        run?.cancel(); run = null
        val from = place; val to = fit(open); val shadeFrom = shade; val shadeTo = if (open) 1f else 0f
        goal = to
        isVisible(true)
        if (!animate || from == null || to == null) { place(to); shade = shadeTo; done(); return }
        run = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = MS; interpolator = EASE
            addUpdateListener {
                val k = it.animatedValue as Float; val a = from.seen; val b = to.seen
                fun mix(p: Float, q: Float) = p + (q - p) * k
                fun mix(p: Double, q: Double) = p + (q - p) * k
                shade = mix(shadeFrom, shadeTo)
                place(if (k == 1f) to else Place(mix(from.scale, to.scale), mix(from.x, to.x), mix(from.y, to.y), Crop(mix(a.x, b.x), mix(a.y, b.y), mix(a.w, b.w), mix(a.h, b.h))))
                if (k == 1f) done()
            }
            start()
        }
    }

    private fun done() { isVisible(open); edges(); invalidate() }
    private fun isVisible(on: Boolean) { visibility = if (on) VISIBLE else INVISIBLE }

    /** Put the player's view where [p] says. By itself it shows the whole picture as large as fits: that is its scale 1. */
    private fun place(p: Place?) {
        place = p
        val still = if (wide == 0 || high == 0) 0f else minOf(width / wide.toFloat(), height / high.toFloat())
        if (p == null || still == 0f || (!open && crop == null && p === goal)) {
            picture.scaleX = 1f; picture.scaleY = 1f; picture.translationX = 0f; picture.translationY = 0f; picture.clipBounds = null
        } else {
            val k = p.scale / still; val x0 = (width - wide * still) / 2; val y0 = (height - high * still) / 2
            picture.pivotX = 0f; picture.pivotY = 0f; picture.scaleX = k; picture.scaleY = k
            picture.translationX = p.x - x0 * k; picture.translationY = p.y - y0 * k
            picture.clipBounds = if (p.seen == Crop.ALL) null else Rect((x0 + p.seen.x * wide * still).roundToInt(), (y0 + p.seen.y * high * still).roundToInt(),
                (x0 + (p.seen.x + p.seen.w) * wide * still).roundToInt(), (y0 + (p.seen.y + p.seen.h) * high * still).roundToInt())
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); settle(false) }

    /** The frame on screen: left, top, right, bottom. */
    internal fun frame(): FloatArray? = place?.let { p ->
        val c = crop ?: Crop.ALL
        floatArrayOf(p.x + (c.x * wide).toFloat() * p.scale, p.y + (c.y * high).toFloat() * p.scale, p.x + ((c.x + c.w) * wide).toFloat() * p.scale, p.y + ((c.y + c.h) * high).toFloat() * p.scale)
    }

    // ---- the finger ------------------------------------------------------------------------------------

    private class Drag(val x: Float, val y: Float, val from: Crop, val left: Boolean, val right: Boolean, val top: Boolean, val bottom: Boolean) { var moved = false; var outside = false; var shape: String? = null }
    private var drag: Drag? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!open) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val (l, t, r, b) = frame() ?: return false
                val reach = REACH_DP * d; val nearX = minOf(reach, (r - l) / 3); val nearY = minOf(reach, (b - t) / 3)
                drag = Drag(e.x, e.y, crop ?: Crop.ALL, e.x < l + nearX, e.x > r - nearX, e.y < t + nearY, e.y > b - nearY).also {
                    it.outside = e.x < l - reach || e.x > r + reach || e.y < t - reach || e.y > b + reach
                    it.shape = shape(crop)
                }
            }
            MotionEvent.ACTION_MOVE -> drag?.let { g ->
                val p = place ?: return true
                if (g.outside || (!g.moved && hypot(e.x - g.x, e.y - g.y) < slop)) return true
                if (!g.moved) { g.moved = true; run?.end(); onBegin() }
                val new = Crop.dragged(g.from, g.left, g.right, g.top, g.bottom, ((e.x - g.x) / p.scale / wide).toDouble(), ((e.y - g.y) / p.scale / high).toDouble(), wide, high, also)
                if (new == crop) return true
                crop = new
                val now = shape(new); val caught = now != null && now != g.shape; g.shape = now
                invalidate(); onChange(new, caught)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val g = drag; drag = null
                if (g?.moved == true) { edges(); onEnd() } else if (g != null && e.actionMasked == MotionEvent.ACTION_UP) performClick()
            }
        }
        return true
    }

    /** The kept part in pixels, and the name of its shape. */
    fun size() = (crop ?: Crop.ALL).pixels(wide, high).let { it[2] to it[3] }
    private fun shape(c: Crop?) = (c ?: Crop.ALL).pixels(wide, high).let { Crop.shape(it[2], it[3]) }

    /** Near the screen's sides a drag would be Android's Back: not on the frame's corners and sides (Android gives an app 200 dp for that). */
    private fun edges() {
        val f = if (open) frame() else null
        systemGestureExclusionRects = if (f == null) emptyList() else {
            val (l, t, r, b) = f; val half = 32 * d
            listOf(l, r).flatMap { x -> listOf(t, (t + b) / 2, b).map { y -> Rect((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt()) } }
        }
    }

    // ---- drawing ---------------------------------------------------------------------------------------

    private val dark = Paint().apply { color = 0xFF000000.toInt() }
    private val thin = Paint().apply { color = 0xFFFFFFFF.toInt(); strokeWidth = d }
    private val bold = Paint().apply { color = 0xFFFFFFFF.toInt() }

    override fun onDraw(c: Canvas) {
        if (shade == 0f) return
        val (l, t, r, b) = frame() ?: return
        dark.alpha = (170 * shade).toInt()
        c.drawRect(0f, 0f, width.toFloat(), t, dark); c.drawRect(0f, b, width.toFloat(), height.toFloat(), dark)
        c.drawRect(0f, t, l, b, dark); c.drawRect(r, t, width.toFloat(), b, dark)
        thin.alpha = (128 * shade).toInt()
        for (k in 1..2) { val x = l + (r - l) * k / 3; val y = t + (b - t) * k / 3; c.drawLine(x, t, x, b, thin); c.drawLine(l, y, r, y, thin) }
        thin.alpha = (255 * shade).toInt(); bold.alpha = thin.alpha
        c.drawLine(l, t, r, t, thin); c.drawLine(l, b, r, b, thin); c.drawLine(l, t, l, b, thin); c.drawLine(r, t, r, b, thin)
        val long = 22 * d; val thick = 3.5f * d
        for (left in BOTH) for (top in BOTH) {
            val x = if (left) l - thick else r + thick; val y = if (top) t - thick else b + thick
            val sx = if (left) 1 else -1; val sy = if (top) 1 else -1
            c.drawRect(minOf(x, x + sx * long), minOf(y, y + sy * thick), maxOf(x, x + sx * long), maxOf(y, y + sy * thick), bold)
            c.drawRect(minOf(x, x + sx * thick), minOf(y, y + sy * long), maxOf(x, x + sx * thick), maxOf(y, y + sy * long), bold)
        }
    }

    companion object {
        const val MS = 280L
        private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
        private const val SIDE_DP = 26
        private const val GAP_DP = 14
        private const val REACH_DP = 30
        private val BOTH = booleanArrayOf(true, false)
    }
}
