package dev.crops

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.video.videoFramePercent

/**
 * The Viewing room and Logs lists: Crops' own files in Download/crops, read from MediaStore, shown as
 * plain list rows (RecyclerView). No storage permission: Android lists only files this install saved.
 */
object Library {
    data class Item(val uri: Uri, val name: String, val size: Long, val addedMs: Long, val durationMs: Long)

    /** One row: [video] rows show a frame of it; [onClick] null = informational (empty state). */
    data class Row(val title: String, val details: String, val video: Uri? = null, val key: Uri? = null, val onClick: (() -> Unit)? = null)

    /** Files in Download/[folder] (not its subfolders), newest first. */
    fun files(context: Context, folder: String): List<Item> {
        val path = "Download/$folder"
        val out = mutableListOf<Item>()
        context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.RELATIVE_PATH,
        ), "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$path/%"), null)?.use { c ->
            while (c.moveToNext()) if (c.getString(5).trimEnd('/') == path) out += Item(
                ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)),
                c.getString(1), c.getLong(2), c.getLong(3) * 1000, c.getLong(4))
        }
        return out.sortedWith(compareByDescending<Item> { it.addedMs }.thenByDescending { ContentUris.parseId(it.uri) })
    }

    /** "0:04 · 1.6 MB · Dec 20, 21:40": locale-aware, as Android's own apps show it. */
    fun details(context: Context, f: Item) = listOfNotNull(
        f.durationMs.takeIf { it > 0 }?.let { DateUtils.formatElapsedTime(it / 1000) },
        Formatter.formatShortFileSize(context, f.size),
        DateUtils.formatDateTime(context, f.addedMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH),
    ).joinToString(" · ")

    /** Android's clipboard travels over Binder (~1 MB); keep the newest part of a longer log. */
    const val CLIP_MAX = 400_000

    /** Copy [text] to the clipboard; returns how many characters were cut from the start. */
    fun copy(context: Context, label: String, text: String): Int {
        val cut = (text.length - CLIP_MAX).coerceAtLeast(0)
        val clip = if (cut == 0) text else "[… first $cut characters cut; the full log is in the saved file]\n" + text.takeLast(CLIP_MAX)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, clip))
        return cut
    }

    class Adapter : RecyclerView.Adapter<Adapter.Holder>() {
        var rows: List<Row> = emptyList()
            set(value) { field = value; notifyDataSetChanged() }
        /** The row whose video is playing stays highlighted. */
        var active: Uri? = null
            set(value) { field = value; notifyDataSetChanged() }

        class Holder(v: View) : RecyclerView.ViewHolder(v) {
            val thumb: ImageView = v.findViewById(R.id.thumb)
            val title: TextView = v.findViewById(R.id.title)
            val details: TextView = v.findViewById(R.id.details)
        }

        override fun getItemCount() = rows.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.library_item, parent, false))

        override fun onBindViewHolder(h: Holder, position: Int) {
            val row = rows[position]
            h.title.text = row.title
            h.details.text = row.details
            h.thumb.visibility = if (row.video != null) View.VISIBLE else View.GONE
            row.video?.let { h.thumb.load(it) { videoFramePercent(0.5) } }
            h.itemView.isActivated = row.key != null && row.key == active
            h.itemView.isClickable = row.onClick != null
            h.itemView.setOnClickListener(row.onClick?.let { f -> View.OnClickListener { f() } })
        }
    }
}
