package dev.crops

import android.content.Context
import android.text.format.Formatter
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible

/**
 * What is being made, a row for each file: Next, 40%, Saved with its size, or Failed. Export and compress are two acts, so when the
 * second fails the first still says Saved. It goes by itself once all went well; a tap puts it away earlier.
 */
class JobCard(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {
    var onRetry: (Work.State) -> Unit = {}
    var onShare: (SavedSession.Stage) -> Unit = {}

    private class Row(val v: View) {
        val name: TextView = v.findViewById(R.id.stage_name); val state: TextView = v.findViewById(R.id.stage_state); val bar: View = v.findViewById(R.id.stage_bar)
    }
    private val rows: List<Row>
    private val why by lazy { findViewById<TextView>(R.id.job_why) }
    private val retry by lazy { findViewById<View>(R.id.job_retry) }
    private val share by lazy { findViewById<View>(R.id.job_share) }
    private val buttons by lazy { findViewById<View>(R.id.job_buttons) }
    private val gone = Runnable { isVisible = false }
    /** The stage of the job that was put away while it ran: the next one shows again. */
    private var away: Pair<String, String>? = null

    init {
        orientation = VERTICAL
        rows = List(2) { Row(LayoutInflater.from(context).inflate(R.layout.job_stage, this, false)).also { addView(it.v) } }
        LayoutInflater.from(context).inflate(R.layout.job_end, this, true)
        setOnClickListener { putAway() }
        findViewById<View>(R.id.job_close).setOnClickListener { putAway() }
    }

    private fun putAway() { shown?.takeIf { it.running }?.let { away = it.job.id to it.stage.what }; removeCallbacks(gone); isVisible = false }
    private var shown: Work.State? = null

    fun show(s: Work.State) {
        shown = s
        removeCallbacks(gone)
        val stages = s.job.stages
        if (stages.any { it.state == SavedSession.State.CANCELLED }) { isVisible = false; return }
        rows.forEachIndexed { i, r ->
            val g = stages.getOrNull(i)
            r.v.isVisible = g != null
            if (g == null) return@forEachIndexed
            val name = if (g.what == SavedSession.EXPORT) context.getString(R.string.export) else Compress.preset(s.job.preset!!).name
            val running = s.running && g.what == s.stage.what
            val failed = g.state == SavedSession.State.FAILED
            r.name.text = if (stages.size > 1) "${i + 1}  $name" else name
            r.state.text = when {
                running -> "${s.percent}%"
                failed -> context.getString(R.string.job_failed)
                g.state == SavedSession.State.SAVED -> context.getString(R.string.stage_saved, Formatter.formatShortFileSize(context, g.bytes ?: 0))
                else -> context.getString(R.string.stage_next)
            }
            val colour = context.getColor(if (failed) R.color.wrong else if (running || g.state == SavedSession.State.SAVED) R.color.ink else R.color.ink_muted)
            r.name.setTextColor(colour); r.state.setTextColor(colour); r.bar.setBackgroundColor(colour)
            r.bar.pivotX = 0f; r.bar.scaleX = if (running) s.percent / 100f else if (failed || g.state == SavedSession.State.SAVED) 1f else 0f
        }
        val failed = stages.firstOrNull { it.state == SavedSession.State.FAILED }
        why.isVisible = failed != null
        if (failed != null) why.setText(when { failed.what == SavedSession.EXPORT -> R.string.export_failed; stages.size > 1 -> R.string.compress_failed_export_saved; else -> R.string.compress_failed })
        buttons.isVisible = !s.running
        val last = stages.lastOrNull { it.state == SavedSession.State.SAVED }
        retry.isVisible = failed != null; retry.setOnClickListener { isVisible = false; onRetry(s) }
        share.isVisible = failed == null && last != null; share.setOnClickListener { isVisible = false; onShare(last!!) }
        isVisible = !s.running || away != s.job.id to s.stage.what
        if (!s.running && failed == null) postDelayed(gone, GONE_MS)
    }

    companion object { const val GONE_MS = 6000L }
}
