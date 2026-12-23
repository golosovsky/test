package dev.crops

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import coil3.load
import coil3.video.videoFramePercent

/**
 * The project's videos in a row above the strip, each in its colour. The filled one is the one on the strip; it follows the result over
 * its cuts. A tap goes to another, a tap on the filled one tells about it; the plus at the end adds more. Not there with one video.
 */
class FileTabs(context: Context, attrs: AttributeSet?) : HorizontalScrollView(context, attrs) {
    class Tab(val id: Int, val uri: Uri, val name: String)

    var onTab: (Int) -> Unit = {}
    var onAdd: () -> Unit = {}

    private val d = resources.displayMetrics.density
    private val row = LinearLayout(context).apply { setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt()) }
    private val plus = ImageButton(context).apply {
        setImageResource(R.drawable.ic_plus); background = box(context.getColor(R.color.raised), null); contentDescription = context.getString(R.string.add_videos)
        stateListAnimator = android.animation.AnimatorInflater.loadStateListAnimator(context, R.animator.press)
        setOnClickListener { onAdd() }
    }
    init { addView(row, LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT); clipToPadding = false }

    internal var tabs: List<Tab> = emptyList()
        private set
    internal var current = -1
        private set

    /** Show [all], of which [now] is on the strip. Costs nothing when neither changed, and little when only [now] did. */
    fun show(all: List<Tab>, now: Int) {
        if (all.map { it.id } != tabs.map { it.id } || all.map { it.name } != tabs.map { it.name }) {
            tabs = all; row.removeAllViews()
            for (t in all) row.addView(LayoutInflater.from(context).inflate(R.layout.file_tab, row, false).apply {
                findViewById<TextView>(R.id.letter).text = Tints.letter(t.id)
                findViewById<TextView>(R.id.title).text = short(t.name)
                findViewById<ImageView>(R.id.thumb).load(t.uri) { videoFramePercent(0.5) }
                contentDescription = context.getString(R.string.video_of, Tints.letter(t.id), t.name)
                setOnClickListener { onTab(t.id) }
                dress(this, t.id, t.id == now)
            })
            row.addView(plus, LinearLayout.LayoutParams((44 * d).toInt(), (44 * d).toInt()))
        } else if (now != current) for (id in listOf(current, now)) tab(id)?.let { dress(it, id, id == now) } else return
        current = now
        post { tab(now)?.let { v -> if (v.left < scrollX || v.right > scrollX + width) smoothScrollTo(v.left - (width - v.width) / 2, 0) } }
    }

    internal fun tab(id: Int): View? = tabs.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let(row::getChildAt)
    internal val add: View get() = plus

    private fun dress(v: View, id: Int, on: Boolean) {
        val colour = Tints.base(id)
        v.background = box(if (on) colour else context.getColor(R.color.raised), colour)
        v.isSelected = on
        v.findViewById<View>(R.id.more).isVisible = on
        for (t in intArrayOf(R.id.letter, R.id.title)) v.findViewById<TextView>(t).setTextColor(context.getColor(if (on) R.color.on_ink else R.color.ink))
    }

    /** Rounded, filled with [fill], and standing on a line in [line]. */
    private fun box(fill: Int, line: Int?): android.graphics.drawable.Drawable {
        fun round(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = 12 * d }
        return if (line == null) round(fill) else LayerDrawable(arrayOf(round(line), round(fill))).apply { setLayerInsetBottom(1, (3 * d).toInt()) }
    }

    companion object {
        /** What tells videos of one camera apart: of "20261220_210543" the time. */
        fun short(name: String) = Regex("\\d{8}[_-](\\d{6}.*)").matchEntire(name)?.groupValues?.get(1) ?: name
    }
}
