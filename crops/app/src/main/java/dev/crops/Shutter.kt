package dev.crops

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * The shutter, as on a camera: a tap takes a photo, holding makes a clip for as long as it is held. Sliding the finger up locks
 * it, so the finger can go; it then shows a square, and the next tap ends the clip. A touch Android takes away also locks:
 * a clip is never lost to a notification. What each of these does is up to the listeners.
 */
class Shutter(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    /** A finger went down, before it is known what it wants. */
    var onPress: () -> Unit = {}
    var onPhoto: () -> Unit = {}
    var onBegin: () -> Unit = {}
    var onLock: () -> Unit = {}
    var onEnd: () -> Unit = {}

    enum class State { READY, HELD, LOCKED }
    var state = State.READY
        set(v) { if (field != v) { field = v; morph(); contentDescription = describe() } }
    /** The colour the next clip gets. */
    var colour = 0
        set(v) { if (field != v) { field = v; if (state != State.READY) morph() } }

    private val d = resources.displayMetrics.density
    private var waiting = false
    private var downY = 0f
    private val hold = Runnable { waiting = false; state = State.HELD; onBegin() }

    private fun describe() = context.getString(if (state == State.READY) R.string.shutter else R.string.shutter_end)
    init { contentDescription = describe(); isClickable = true }

    @SuppressLint("ClickableViewAccessibility") // a tap goes through performClick
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) return false
                if (state == State.LOCKED) { onEnd(); return true }
                waiting = true; downY = e.y
                onPress()
                postDelayed(hold, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> if (state == State.HELD && downY - e.y > SLIDE_DP * d) lock()
            MotionEvent.ACTION_UP -> if (waiting) { stopWaiting(); performClick() } else if (state == State.HELD) onEnd()
            MotionEvent.ACTION_CANCEL -> { stopWaiting(); if (state == State.HELD) lock() }
        }
        return true
    }

    private fun stopWaiting() { waiting = false; removeCallbacks(hold) }
    private fun lock() { state = State.LOCKED; onLock() }

    override fun performClick(): Boolean {
        super.performClick()
        if (state == State.READY) onPhoto() else onEnd()
        return true
    }

    override fun onDetachedFromWindow() { stopWaiting(); super.onDetachedFromWindow() }

    // ---- drawing: a ring, and in it a disc that becomes the clip's colour, then a square --------------

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; color = context.getColor(R.color.ink) }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ring.color }
    private var size = 64 * d; private var corner = 32 * d
    private var animator: ValueAnimator? = null

    private fun morph() {
        val (toSize, toCorner, toColour) = when (state) {
            State.READY -> Triple(64 * d, 32 * d, ring.color); State.HELD -> Triple(66 * d, 33 * d, colour); State.LOCKED -> Triple(30 * d, 7 * d, colour)
        }
        val fromSize = size; val fromCorner = corner; val fromColour = disc.color; val mix = ArgbEvaluator()
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).setDuration(140).apply {
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                size = fromSize + (toSize - fromSize) * t; corner = fromCorner + (toCorner - fromCorner) * t
                disc.color = mix.evaluate(t, fromColour, toColour) as Int
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        ring.alpha = if (isEnabled) 255 else 90; if (state == State.READY && !isEnabled) disc.alpha = 90 else disc.alpha = 255
        c.drawCircle(cx, cy, minOf(cx, cy) - 1.5f * d, ring)
        c.drawRoundRect(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2, corner, corner, disc)
    }

    companion object {
        /** A finger that stays this long wants a clip. */
        const val HOLD_MS = 220L
        const val SLIDE_DP = 40
    }
}
