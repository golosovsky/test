package dev.crops

import android.net.Uri
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.RecyclerView
import coil3.dispose
import coil3.load
import coil3.video.videoFramePercent

/** What the sheets list: projects and details in rows, what was made in tiles. */
abstract class Rows<T>(private val layout: Int) : RecyclerView.Adapter<Rows.Holder>() {
    var rows: List<T> = emptyList()
        set(value) { field = value; notifyDataSetChanged() }

    class Holder(v: View) : RecyclerView.ViewHolder(v) { val thumb: ImageView by lazy { v.findViewById(R.id.thumb) } }

    override fun getItemCount() = rows.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LayoutInflater.from(parent.context).inflate(layout, parent, false))
}

/**
 * A project: its videos, when it was made and what is in it, and Try Again if its last work didn't end well. A tap goes on with it, holding
 * removes it. The [open] one is unfolded: its name can be changed ([onName]), and a tap on one of its [files] tells about it.
 */
class ProjectRow(val title: String, val details: String, val videos: List<Uri> = emptyList(), val open: Boolean = false, val retry: (() -> Unit)? = null, val files: List<FileRow> = emptyList(),
                 val hint: String = "", val onName: (String) -> Unit = {}, val onHold: () -> Unit, val onClick: (() -> Unit)? = null)
/** One video of the open project, with its [colour] if there are several. */
class FileRow(val title: String, val details: String, val uri: Uri, val colour: Int?, val onClick: () -> Unit)

class ProjectRows : Rows<ProjectRow>(R.layout.project_row) {
    override fun getItemViewType(position: Int) = if (rows[position].open) 1 else 0
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        if (viewType == 0) super.onCreateViewHolder(parent, viewType) else Holder(LayoutInflater.from(parent.context).inflate(R.layout.project_open, parent, false))

    private fun bindOpen(v: View, row: ProjectRow) {
        v.findViewById<EditText>(R.id.title).run {
            (tag as? TextWatcher)?.let(::removeTextChangedListener)
            setText(row.title); hint = row.hint; contentDescription = context.getString(R.string.project_name)
            tag = doAfterTextChanged { row.onName(it.toString()) }
            setOnEditorActionListener { _, _, _ -> clearFocus(); context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); true }
        }
        val files = v.findViewById<LinearLayout>(R.id.files); files.removeAllViews()
        for (f in row.files) files.addView(LayoutInflater.from(v.context).inflate(R.layout.file_row, files, false).apply {
            findViewById<TextView>(R.id.title).text = f.title
            findViewById<TextView>(R.id.details).text = f.details
            findViewById<View>(R.id.edge).run { isVisible = f.colour != null; setBackgroundColor(f.colour ?: 0) }
            findViewById<ImageView>(R.id.thumb).load(f.uri) { videoFramePercent(0.5) }
            setOnClickListener { f.onClick() }; setOnLongClickListener { row.onHold(); true }
        })
    }

    override fun onBindViewHolder(h: Holder, position: Int) {
        val row = rows[position]
        if (row.open) bindOpen(h.itemView, row) else h.itemView.findViewById<TextView>(R.id.title).text = row.title
        h.itemView.findViewById<TextView>(R.id.details).text = row.details
        h.itemView.findViewById<View>(R.id.retry).run { isVisible = row.retry != null; setOnClickListener { row.retry?.invoke() } }
        if (!row.open) for ((i, id) in intArrayOf(R.id.thumb, R.id.thumb2, R.id.thumb3).withIndex()) h.itemView.findViewById<ImageView>(id).run {
            val u = row.videos.getOrNull(i); isVisible = i == 0 || u != null
            if (u != null) load(u) { videoFramePercent(0.5) } else { dispose(); setImageDrawable(null) }
        }
        h.itemView.setOnClickListener { row.onClick?.invoke() }
        h.itemView.setOnLongClickListener { row.onHold(); true }
    }
}

/** What is known about a video: names and values. */
class DetailRows : Rows<Pair<String, String>>(R.layout.detail_row) {
    override fun onBindViewHolder(h: Holder, position: Int) = rows[position].let { (name, value) ->
        h.itemView.findViewById<TextView>(R.id.title).text = name; h.itemView.findViewById<TextView>(R.id.details).text = value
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
