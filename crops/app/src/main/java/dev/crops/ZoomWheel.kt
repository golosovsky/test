package dev.crops

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EdgeEffect
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Zoom as a knurled ring seen from the side, like a lens's focus ring or a watch crown. No numbers: the ruler on the
 * strip shows the scale. The zoom follows the ring continuously, frame by frame. Everything that moves is Android's:
 * RecyclerView scrolls and flings, the system's stretch overscroll is the rubber band at either end, and its
 * EdgeEffect reports the pull there. Drawn here: the ridges, projected onto a cylinder (they crowd and darken towards
 * the sides) and rolling with the scroll.
 *
 * Feel ([Haptics]): a crisp tick per ridge crossing the centre, a full click per detent (one per zoom level), a thud
 * at either end. Finger right to left = finer (more detail).
 */
class ZoomWheel(private val rv: RecyclerView, private val count: Int, private val onZoom: (Float) -> Unit) {
    private val lm = LinearLayoutManager(rv.context, LinearLayoutManager.HORIZONTAL, false)
    private val detentPx = rv.resources.getDimensionPixelSize(R.dimen.wheel_step)
    private val d = rv.resources.displayMetrics.density
    /** Where the ring stands, in detents: any value, not just whole ones. */
    var zoom = -1f
        private set
    val level get() = zoom.roundToInt()

    init {
        rv.layoutManager = lm
        rv.adapter = Detents()
        rv.itemAnimator = null
        rv.addItemDecoration(Ring())
        rv.overScrollMode = View.OVER_SCROLL_ALWAYS
        rv.edgeEffectFactory = object : RecyclerView.EdgeEffectFactory() { // the system's stretch, plus a thud when it starts
            override fun createEdgeEffect(view: RecyclerView, direction: Int) = object : EdgeEffect(view.context) {
                private var pulled = 0f // px past the end in this pull
                override fun onPull(deltaDistance: Float, displacement: Float) {
                    super.onPull(deltaDistance, displacement)
                    val before = pulled
                    pulled += abs(deltaDistance) * view.width
                    if (before < 8 * d && pulled >= 8 * d) feel(Feel.STOP) // a deliberate pull, not a finger a few px long
                }
                override fun onRelease() { super.onRelease(); pulled = 0f }
                override fun onAbsorb(velocity: Int) { super.onAbsorb(velocity); feel(Feel.STOP) }
            }
        }
        // Side padding lets the first and last detent reach the centre mark.
        rv.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val pad = (r - l - detentPx) / 2
            if (v.paddingLeft != pad) { v.setPadding(pad, 0, pad, 0); v.post { show(zoom) } } // after this layout pass, which would ignore it
        }
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dx == 0) return
                ridgeTick()
                val at = rolled(); val near = (at.toFloat() / detentPx).roundToInt()
                val z = (if (abs(at - near * detentPx) <= ON) near.toFloat() else at.toFloat() / detentPx).coerceIn(0f, count - 1f)
                if (z == zoom) return
                turned(z)
                onZoom(z)
            }
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) { // a light magnet: stopping right next to a detent lands on it
                val off = level * detentPx - rolled()
                if (state == RecyclerView.SCROLL_STATE_IDLE && abs(off) > ON && abs(off) < detentPx * MAGNET) rv.smoothScrollBy(off, 0)
            }
        })
    }

    /** A click for every detent passed or reached on the way to [z]. */
    private fun turned(z: Float) {
        val passed = if (z > zoom) floor(z) > floor(zoom) else ceil(z) < ceil(zoom)
        zoom = z
        if (passed) feel(Feel.DETENT)
    }

    /** Turn to [z] without reporting it back (first layout, opening a video). */
    fun show(z: Float) {
        if (z < 0) return
        zoom = z
        val whole = floor(z).toInt()
        lm.scrollToPositionWithOffset(whole, -((z - whole) * detentPx).roundToInt())
        lastRidge = Int.MIN_VALUE
    }

    /** A pinch turns the ring along, clicks included. */
    fun follow(z: Float) { turned(z); show(z) }

    /** How far the ring has rolled, in px (level × detent when settled). */
    private fun rolled(): Int {
        val first = lm.findFirstVisibleItemPosition().takeIf { it >= 0 } ?: return (zoom * detentPx).roundToInt()
        val v = lm.findViewByPosition(first) ?: return (zoom * detentPx).roundToInt()
        return first * detentPx + (rv.paddingLeft - v.left)
    }

    // ---- haptics -----------------------------------------------------------------------------------

    private val ridgePx get() = detentPx / RIDGES
    private var lastRidge = Int.MIN_VALUE
    private var lastRidgeAt = 0L

    /** A tick per ridge crossing the centre, at most one per 12 ms (a fast spin purrs instead of buzzing). */
    private fun ridgeTick() {
        val r = Math.floorDiv(rolled(), ridgePx.coerceAtLeast(1))
        if (r == lastRidge) return
        val first = lastRidge == Int.MIN_VALUE
        lastRidge = r
        val now = SystemClock.uptimeMillis()
        if (first || now - lastRidgeAt < 12 || r % RIDGES == 0) return // a detent's own click covers its ridge
        lastRidgeAt = now
        feel(Feel.RIDGE)
    }

    private val haptics = Haptics(rv)
    /** The last haptic and how many of each, for tests (Robolectric has no motor). */
    internal val lastFeel get() = haptics.last
    internal val felt get() = haptics.felt
    private fun feel(f: Feel) = haptics.play(f)

    // ---- the detents: empty, one per zoom level; tapping one turns to it ---------------------------

    private inner class Detents : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = count
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = object : RecyclerView.ViewHolder(View(parent.context).apply {
            layoutParams = RecyclerView.LayoutParams(detentPx, ViewGroup.LayoutParams.MATCH_PARENT)
            isClickable = true
        }) {}
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            h.itemView.contentDescription = rv.context.getString(R.string.zoom_level, Timeline.label(position))
            h.itemView.setOnClickListener { rv.smoothScrollBy((it.left + it.width / 2) - rv.width / 2, 0) }
        }
    }

    // ---- drawing: the ring ---------------------------------------------------------------------------

    private inner class Ring : RecyclerView.ItemDecoration() {
        private val face = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ridge = Paint()
        private val notch = Paint().apply { color = MaterialColors.getColor(rv, androidx.appcompat.R.attr.colorPrimary) }
        private val ridgeColor = MaterialColors.getColor(rv, com.google.android.material.R.attr.colorOnSurface)
        private val detentColor = MaterialColors.getColor(rv, androidx.appcompat.R.attr.colorPrimary)
        private val rect = RectF()
        private var shadedFor = 0

        override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val w = parent.width.toFloat(); val h = parent.height.toFloat()
            if (w <= 0) return
            if (shadedFor != parent.width) { // lit in the middle, falling into shadow at the sides
                shadedFor = parent.width
                val lit = MaterialColors.getColor(rv, com.google.android.material.R.attr.colorSurfaceContainerHighest)
                val dark = MaterialColors.getColor(rv, com.google.android.material.R.attr.colorSurfaceContainerLowest)
                face.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(dark, lit, lit, dark), floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
            }
            rect.set(d, d, w - d, h - d)
            c.drawRoundRect(rect, h / 2.4f, h / 2.4f, face)
            // Arc position s maps to x = cx + R·sin(s/R); a ridge's width and brightness follow cos.
            val roll = rolled().toFloat()
            val cx = w / 2; val arc = 1.35f
            val r = (w / 2 - d) / sin(arc)
            val step = ridgePx.toFloat()
            var k = Math.floorDiv((roll - r * arc).toInt(), ridgePx)
            val last = ((roll + r * arc) / step).toInt() + 1
            val top = h * 0.2f; val bottom = h * 0.8f
            while (k <= last) {
                val a = (k * step - roll) / r
                if (abs(a) < arc) {
                    val depth = cos(a)
                    val detent = k % RIDGES == 0 && k / RIDGES in 0 until count
                    val half = (if (detent) 1.4f else 0.9f) * d * depth
                    val x = cx + r * sin(a)
                    ridge.color = if (detent) detentColor else ridgeColor
                    ridge.alpha = (255 * (0.12f + 0.7f * depth)).toInt()
                    val trim = if (detent) 0f else (bottom - top) * 0.12f
                    c.drawRect(x - half, top + trim, x + half, bottom - trim, ridge)
                }
                k++
            }
        }

        /** The fixed index mark, top centre, like a lens's distance mark. */
        override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val cx = parent.width / 2f
            c.drawRect(cx - 1.5f * d, 0f, cx + 1.5f * d, parent.height * 0.24f, notch)
        }
    }

    private companion object {
        const val RIDGES = 10
        const val MAGNET = 0.15f
        /** This close (px) counts as on the detent: with odd widths the ring's end is a pixel short of the last one. */
        const val ON = 2
    }
}
