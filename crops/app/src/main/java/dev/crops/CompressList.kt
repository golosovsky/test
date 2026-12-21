package dev.crops

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton

/**
 * The Compress tab: one card per preset ([Compress.PRESETS], most useful first), then the compressed videos
 * as plain [Library] rows. The running preset's card shows FFmpeg's own statistics line.
 */
class CompressList(private val onCompress: (Compress.Preset) -> Unit, private val onCancel: () -> Unit) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
    /** The open video (presets that can't take it say why), or null: no video, buttons off. */
    var probe: Export.Probe? = null
        set(value) { field = value; notifyDataSetChanged() }
    /** The preset running now, and FFmpeg's latest statistics line for it. */
    var running: Compress.Preset? = null
        set(value) { field = value; live = null; notifyDataSetChanged() }
    var live: String? = null
        set(value) { field = value; running?.let { notifyItemChanged(Compress.PRESETS.indexOf(it), LIVE) } }
    /** Header + compressed videos, below the presets. */
    var rows: List<Library.Row> = emptyList()
        set(value) { field = value; library.rows = value; notifyDataSetChanged() }
    var active: android.net.Uri? = null
        set(value) { field = value; library.active = value; notifyDataSetChanged() }

    private val library = Library.Adapter()
    /** Cards opened to show their pros, cons and FFmpeg flags (tap a card to open or close it). */
    private val expanded = mutableSetOf<String>()

    class Card(v: View) : RecyclerView.ViewHolder(v) {
        val name: TextView = v.findViewById(R.id.name)
        val measured: TextView = v.findViewById(R.id.measured)
        val summary: TextView = v.findViewById(R.id.summary)
        val live: TextView = v.findViewById(R.id.live)
        val prosCons: TextView = v.findViewById(R.id.pros_cons)
        val flags: TextView = v.findViewById(R.id.flags)
        val more: TextView = v.findViewById(R.id.more)
        val go: MaterialButton = v.findViewById(R.id.go)
    }

    override fun getItemCount() = Compress.PRESETS.size + rows.size
    override fun getItemViewType(position: Int) = if (position < Compress.PRESETS.size) CARD else ROW

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType == CARD) Card(LayoutInflater.from(parent.context).inflate(R.layout.preset_item, parent, false))
        else library.onCreateViewHolder(parent, viewType)

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (h is Card && payloads.contains(LIVE)) bindLive(h, Compress.PRESETS[position]) else onBindViewHolder(h, position)
    }

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        if (h !is Card) {
            library.onBindViewHolder(h as Library.Adapter.Holder, position - Compress.PRESETS.size)
            return
        }
        val p = Compress.PRESETS[position]
        val c = h.itemView.context
        h.name.text = if (position == 0) "${p.name} · ${c.getString(R.string.recommended)}" else p.name
        h.measured.text = p.measured
        h.summary.text = p.summary
        h.prosCons.text = (p.pros.map { "✓ $it" } + p.cons.map { "✗ $it" }).joinToString("\n")
        h.flags.text = Compress.flags(p, probe)
        val open = p.id in expanded
        h.prosCons.visibility = if (open) View.VISIBLE else View.GONE
        h.flags.visibility = h.prosCons.visibility
        h.more.text = c.getString(if (open) R.string.less else R.string.more, p.pros.size, p.cons.size)
        h.itemView.setOnClickListener { if (!expanded.remove(p.id)) expanded += p.id; notifyItemChanged(h.bindingAdapterPosition) }
        bindLive(h, p)
    }

    private fun bindLive(h: Card, p: Compress.Preset) {
        val c = h.itemView.context
        val why = probe?.let(p.unavailable)
        val mine = running == p
        h.live.text = if (mine) live ?: "…" else why
        h.live.visibility = if (mine || why != null) View.VISIBLE else View.GONE
        h.go.text = c.getString(if (mine) R.string.cancel else R.string.compress)
        h.go.isEnabled = mine || (probe != null && why == null && running == null)
        h.go.setOnClickListener { if (mine) onCancel() else onCompress(p) }
    }

    companion object {
        private const val CARD = 1
        private const val ROW = 2
        private const val LIVE = "live"
    }
}
