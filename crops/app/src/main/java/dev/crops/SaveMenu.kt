package dev.crops

import android.annotation.SuppressLint
import android.content.Context
import android.text.format.Formatter
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible

/**
 * What Save offers, over the whole screen, above its button: the choice nearest the thumb is at the bottom. Press the button, slide
 * up and let go on a choice, all in one touch ([hold]); or tap the button and then a choice. A tap beside it closes it.
 */
class SaveMenu(context: Context, attrs: AttributeSet?) : FrameLayout(context, attrs) {
    /** [bytes]: about how big the file will be. [refused]: why it can't be had now. */
    class Way(val name: String, val about: String, val bytes: Long?, val refused: String? = null, val go: () -> Unit)

    private val d = resources.displayMetrics.density
    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.menu)
        val p = (6 * d).toInt(); setPadding(p, p, p, p)
        isClickable = true // a tap between two choices is no tap beside the menu
    }
    internal var ways: List<Way> = emptyList()
        private set
    /** The choice under the sliding finger, -1 for none. */
    internal var hot = -1
        private set
    var haptics: Haptics? = null
    /** It opened or closed. */
    var onChange: () -> Unit = {}

    init {
        setBackgroundColor(0x80000000.toInt())
        isVisible = false
        addView(list, LayoutParams((224 * d).toInt(), LayoutParams.WRAP_CONTENT, android.view.Gravity.BOTTOM or android.view.Gravity.END))
        setOnClickListener { close() }
        contentDescription = context.getString(R.string.close)
    }

    /** Show [ways], the first one lowest, with the menu's end just above [button]. */
    fun open(button: View, ways: List<Way>) {
        this.ways = ways; hot = -1
        list.removeAllViews()
        ways.asReversed().forEach { w ->
            val row = LayoutInflater.from(context).inflate(R.layout.save_way, list, false)
            row.findViewById<TextView>(R.id.way_name).text = w.name
            row.findViewById<TextView>(R.id.way_about).text = w.refused ?: w.about
            row.findViewById<TextView>(R.id.way_size).run { isVisible = w.bytes != null && w.refused == null; w.bytes?.let { text = context.getString(R.string.about_size, Formatter.formatShortFileSize(context, it)) } }
            row.isEnabled = w.refused == null; row.alpha = if (w.refused == null) 1f else 0.45f
            row.setOnClickListener { choose(w) }
            list.addView(row)
        }
        val here = IntArray(2); val there = IntArray(2)
        (parent as View).getLocationInWindow(here); button.getLocationInWindow(there)
        list.layoutParams = (list.layoutParams as LayoutParams).apply {
            bottomMargin = here[1] + (parent as View).height - there[1] + (8 * d).toInt()
            marginEnd = here[0] + (parent as View).width - there[0] - button.width
        }
        isVisible = true
        haptics?.play(Feel.PRESS)
        onChange()
        alpha = 0f; animate().alpha(1f).setDuration(60)
        list.pivotX = 224 * d; list.pivotY = ways.size * 60 * d; list.scaleX = 0.96f; list.scaleY = 0.96f
        list.animate().scaleX(1f).scaleY(1f).setDuration(120)
    }

    fun close() {
        if (!isVisible) return
        isVisible = false
        onChange()
    }

    private fun choose(w: Way) {
        if (w.refused != null) { haptics?.play(Feel.STOP); return }
        haptics?.play(Feel.DETENT)
        close()
        w.go()
    }

    /** The finger that opened the menu has moved [up] px from where it came down. */
    private fun slide(up: Float) {
        // Past the last choice is still the last one, so a quick flick up is the smallest file.
        val now = if (up < START_DP * d) -1 else ((up / d - START_DP) / STEP_DP).toInt().coerceAtMost(ways.lastIndex)
        if (now == hot) return
        hot = now
        haptics?.play(if (now < 0) Feel.RIDGE else Feel.CHOICE)
        for (i in ways.indices) list.getChildAt(ways.lastIndex - i).isActivated = i == now
    }

    /**
     * Make [button] open the menu with what [offer] gives when a finger comes down on it,
     * and choose where that finger lets go. With null it is a button like any other.
     */
    @SuppressLint("ClickableViewAccessibility") // a tap still goes through performClick
    fun hold(button: View, offer: () -> List<Way>?) {
        var downY = 0f; var mine = false
        button.setOnTouchListener { v, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                val all = if (v.isEnabled) offer() else null
                mine = all != null
                if (all != null) { downY = e.rawY; v.isPressed = true; open(v, all) }
            } else if (mine) when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> slide(downY - e.rawY)
                MotionEvent.ACTION_UP -> { v.isPressed = false; ways.getOrNull(hot)?.let(::choose) } // else it stays open, to tap in
                MotionEvent.ACTION_CANCEL -> { v.isPressed = false; close() }
            }
            mine
        }
    }

    companion object {
        /** How far up the first choice begins, and how much further each next one: about as far as they look. */
        const val START_DP = 30f
        const val STEP_DP = 60f
    }
}
