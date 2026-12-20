package dev.crops

import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors

/**
 * Zoom as a focus ring: a horizontal ruler turned with the thumb, one detent per zoom level. Built from
 * RecyclerView (scrolling, fling), LinearSnapHelper (settles on a detent), the system haptic tick (felt
 * per detent) and the view's fading edges (reads as a ring). Tapping a label turns to it.
 */
class ZoomWheel(private val rv: RecyclerView, private val labels: List<String>, private val onLevel: (Int) -> Unit) {
    private val lm = LinearLayoutManager(rv.context, LinearLayoutManager.HORIZONTAL, false)
    private val snap = LinearSnapHelper()
    private val itemWidth = rv.resources.getDimensionPixelSize(R.dimen.wheel_step)
    var level = -1
        private set

    init {
        rv.layoutManager = lm
        rv.adapter = Labels()
        rv.itemAnimator = null
        snap.attachToRecyclerView(rv)
        rv.addItemDecoration(Ticks())
        // Side padding lets the first and last detent reach the centre mark.
        rv.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val pad = (r - l - itemWidth) / 2
            if (v.paddingLeft != pad) { v.setPadding(pad, 0, pad, 0); show(level) }
        }
        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                if (dx == 0) return
                val pos = snap.findSnapView(lm)?.let(rv::getChildAdapterPosition)?.takeIf { it >= 0 } ?: return
                if (pos == level) return
                level = pos
                rv.performHapticFeedback(if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK)
                highlight()
                onLevel(pos)
            }
        })
    }

    /** Turn to [level] without reporting it back (pinch zoom, first layout). */
    fun show(level: Int) {
        if (level < 0) return
        this.level = level
        lm.scrollToPositionWithOffset(level, 0)
        rv.post(::highlight)
    }

    private fun highlight() {
        for (i in 0 until rv.childCount) (rv.getChildAt(i) as TextView).let {
            it.isSelected = rv.getChildAdapterPosition(it) == level
            it.typeface = if (it.isSelected) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
        }
    }

    private inner class Labels : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = labels.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            object : RecyclerView.ViewHolder(LayoutInflater.from(parent.context).inflate(R.layout.wheel_step, parent, false)) {}
        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            (h.itemView as TextView).text = labels[position]
            h.itemView.contentDescription = rv.context.getString(R.string.zoom_level, labels[position])
            h.itemView.isSelected = position == level
            (h.itemView as TextView).typeface = if (position == level) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            h.itemView.setOnClickListener { rv.smoothScrollBy((it.left + it.width / 2) - rv.width / 2, 0) }
        }
    }

    /** Fine ticks between the labels, like the grip of a lens ring. */
    private inner class Ticks : RecyclerView.ItemDecoration() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = MaterialColors.getColor(rv, com.google.android.material.R.attr.colorOutline)
            strokeWidth = rv.resources.displayMetrics.density
        }
        override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val h = parent.height.toFloat(); val tick = h * 0.18f
            for (i in 0 until parent.childCount) {
                val v: View = parent.getChildAt(i)
                for (k in listOf(0, 1, 3)) { val x = v.left + v.width * k / 4f; c.drawLine(x, 0f, x, tick, paint) }
            }
        }
    }
}
