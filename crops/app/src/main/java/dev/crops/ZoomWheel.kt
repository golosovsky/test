package dev.crops

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.EdgeEffect
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Zoom as a knurled ring seen from the side, like a lens's focus ring or a watch crown. No numbers: the ruler on the
 * strip shows the scale. Everything that moves is Android's: RecyclerView scrolls and flings, LinearSnapHelper lands
 * on a detent (one per zoom level), the system's stretch overscroll is the rubber band at either end, and its
 * EdgeEffect reports the pull there. Drawn here: the ridges, projected onto a cylinder (they crowd and darken towards
 * the sides) and rolling with the scroll.
 *
 * Feel: a faint tick per ridge crossing the centre, a firm click per detent, a soft thud at either end. Vibrator
 * composition primitives where the phone has them (Galaxy phones do), else the system haptic constants; both follow
 * the phone's touch-feedback setting. Finger right to left = finer (more detail).
 */
class ZoomWheel(private val rv: RecyclerView, private val count: Int, private val onLevel: (Int) -> Unit) {
    private val lm = LinearLayoutManager(rv.context, LinearLayoutManager.HORIZONTAL, false)
    private val snap = LinearSnapHelper()
    private val detentPx = rv.resources.getDimensionPixelSize(R.dimen.wheel_step)
    private val d = rv.resources.displayMetrics.density
    var level = -1
        private set

    init {
        rv.layoutManager = lm
        rv.adapter = Detents()
        rv.itemAnimator = null
        snap.attachToRecyclerView(rv)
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
            if (v.paddingLeft != pad) { v.setPadding(pad, 0, pad, 0); show(level) }
        }
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dx == 0) return
                ridgeTick()
                val pos = snap.findSnapView(lm)?.let(rv::getChildAdapterPosition)?.takeIf { it >= 0 } ?: return
                if (pos == level) return
                level = pos
                feel(Feel.DETENT)
                onLevel(pos)
            }
        })
    }

    /** Turn to [level] without reporting it back (pinch zoom, first layout). */
    fun show(level: Int) {
        if (level < 0) return
        this.level = level
        lm.scrollToPositionWithOffset(level, 0)
        lastRidge = Int.MIN_VALUE
    }

    /** How far the ring has rolled, in px (level × detent when settled). */
    private fun rolled(): Int {
        val first = lm.findFirstVisibleItemPosition().takeIf { it >= 0 } ?: return level * detentPx
        val v = lm.findViewByPosition(first) ?: return level * detentPx
        return first * detentPx + (rv.paddingLeft - v.left)
    }

    // ---- haptics -----------------------------------------------------------------------------------

    private enum class Feel { RIDGE, DETENT, STOP }
    private val ridgePx get() = detentPx / RIDGES
    private var lastRidge = Int.MIN_VALUE
    private var lastRidgeAt = 0L

    /** A faint tick per ridge crossing the centre, at most one per 12 ms (a fast spin purrs instead of buzzing). */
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

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= 31) rv.context.getSystemService(VibratorManager::class.java)?.defaultVibrator else null
    }
    /** Built once, so turning allocates nothing; null where the phone lacks these primitives. */
    private val effects: Map<Feel, VibrationEffect>? by lazy {
        val v = vibrator
        if (Build.VERSION.SDK_INT < 33 || v == null || !v.hasVibrator() || !v.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.Composition.PRIMITIVE_THUD)) null
        else mapOf(
            Feel.RIDGE to VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.45f).compose(),
            Feel.DETENT to VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f).compose(),
            Feel.STOP to VibrationEffect.startComposition().addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.7f).compose(),
        )
    }
    private val touch by lazy { if (Build.VERSION.SDK_INT >= 33) VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH) else null }

    /** The last haptic and how many of each, for tests (Robolectric has no motor). */
    internal var lastFeel: String? = null
        private set
    internal val felt = HashMap<String, Int>()

    private fun feel(f: Feel) {
        lastFeel = f.name; felt[f.name] = (felt[f.name] ?: 0) + 1
        val e = effects?.get(f)
        if (e != null && Build.VERSION.SDK_INT >= 33) { vibrator!!.vibrate(e, touch!!); return }
        rv.performHapticFeedback(when (f) {
            Feel.RIDGE -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.TEXT_HANDLE_MOVE
            Feel.DETENT -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
            Feel.STOP -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE else HapticFeedbackConstants.LONG_PRESS
        })
    }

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

    private companion object { const val RIDGES = 6 }
}
