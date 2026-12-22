package dev.crops

import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.video.videoFramePercent

/** What the two sheets list: projects in rows, what was made in tiles. */
abstract class Rows<T>(private val layout: Int) : RecyclerView.Adapter<Rows.Holder>() {
    var rows: List<T> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    class Holder(v: View) : RecyclerView.ViewHolder(v) { val thumb: ImageView = v.findViewById(R.id.thumb) }

    override fun getItemCount() = rows.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LayoutInflater.from(parent.context).inflate(layout, parent, false))
}

/** A project: its video, how it stands, and Try Again if its last work didn't end well. A tap goes on with it, holding removes it. */
class ProjectRow(val title: String, val details: String, val video: Uri? = null, val open: Boolean = false, val retry: (() -> Unit)? = null, val onHold: () -> Unit, val onClick: (() -> Unit)? = null)

class ProjectRows : Rows<ProjectRow>(R.layout.project_row) {
    override fun onBindViewHolder(h: Holder, position: Int) {
        val row = rows[position]
        h.itemView.findViewById<TextView>(R.id.title).text = row.title
        h.itemView.findViewById<TextView>(R.id.details).text = row.details
        h.itemView.findViewById<View>(R.id.retry).run { isVisible = row.retry != null; setOnClickListener { row.retry?.invoke() } }
        if (row.video != null) h.thumb.load(row.video) { videoFramePercent(0.5) } else h.thumb.setImageDrawable(null)
        h.itemView.setOnClickListener { row.onClick?.invoke() }
        h.itemView.setOnLongClickListener { row.onHold(); true }
    }
}

/** A file Crops made: [tag] is how long it is and its preset, or that it is a photo. */
class Made(val file: Library.Item, val tag: String, val photo: Boolean)

/** A tap picks a tile, another one lets it go. */
class MadeTiles(private val onPick: (Made?) -> Unit) : Rows<Made>(R.layout.made_tile) {
    var picked: Uri? = null
        private set

    fun pick(uri: Uri?) {
        val was = picked; picked = uri
        for (u in setOf(was, uri)) rows.indexOfFirst { it.file.uri == u }.let { if (it >= 0) notifyItemChanged(it, Unit) } // the same view, no flash
        onPick(rows.firstOrNull { it.file.uri == uri })
    }

    override fun onBindViewHolder(h: Holder, position: Int, changes: List<Any>) {
        h.itemView.isActivated = rows[position].file.uri == picked
        if (changes.isEmpty()) onBindViewHolder(h, position)
    }

    override fun onBindViewHolder(h: Holder, position: Int) {
        val m = rows[position]
        h.itemView.findViewById<TextView>(R.id.tag).text = m.tag
        h.itemView.contentDescription = m.file.name
        if (m.photo) h.thumb.load(m.file.uri) else h.thumb.load(m.file.uri) { videoFramePercent(0.5) }
        h.itemView.setOnClickListener { pick(m.file.uri.takeIf { it != picked }) }
    }
}
