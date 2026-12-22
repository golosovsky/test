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
import androidx.core.content.contentValuesOf
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import coil3.video.videoFramePercent

/**
 * The Viewing room and Logs lists: Crops' own files in Download/crops, read from MediaStore, shown as
 * plain list rows (RecyclerView). No storage permission: Android lists only files this install saved.
 */
object Library {
    data class Item(val uri: Uri, val name: String, val size: Long, val addedMs: Long, val durationMs: Long)

    /** One row: [video] rows show a frame of it; [onClick] null = informational (empty state); [onHold] = long press; [header] = a section title. */
    data class Row(val title: String, val details: String, val video: Uri? = null, val key: Uri? = null,
                   val header: Boolean = false, val image: Uri? = null, val onHold: (() -> Unit)? = null, val onClick: (() -> Unit)? = null)

    /** Files in Download/[folder] (not its subfolders), newest first. */
    fun files(context: Context, folder: String): List<Item> {
        val path = "Download/$folder"
        val out = mutableListOf<Item>()
        context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.RELATIVE_PATH,
        ), "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$path/%"), null)?.use { c ->
            while (c.moveToNext()) if (c.getString(5).trimEnd('/') == path) {
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0))
                out += Item(uri, c.getString(1), sizeOf(context, uri, c.getLong(2)), c.getLong(3) * 1000, c.getLong(4))
            }
        }
        return out.sortedWith(compareByDescending<Item> { it.addedMs }.thenByDescending { ContentUris.parseId(it.uri) })
    }

    fun name(context: Context, item: Uri) =
        context.contentResolver.query(item, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }

    /**
     * Save a NEW file in Download/[folder] through MediaStore, which picks "name (1).mp4" if [name] is taken. It is pending until
     * it is whole: no other app sees half a file, and Android deletes one that is never finished. Crops holds no storage
     * permission, so it can't change or delete anything it did not make.
     */
    fun save(context: Context, folder: String, name: String, mime: String, takenUs: Long? = null, write: (java.io.OutputStream) -> Unit): Uri {
        val store = context.contentResolver
        val item = store.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValuesOf(
            MediaStore.MediaColumns.RELATIVE_PATH to "${android.os.Environment.DIRECTORY_DOWNLOADS}/$folder",
            MediaStore.MediaColumns.DISPLAY_NAME to name,
            MediaStore.MediaColumns.MIME_TYPE to mime,
            MediaStore.MediaColumns.IS_PENDING to 1,
        ).apply { takenUs?.let { put(MediaStore.MediaColumns.DATE_TAKEN, Math.floorDiv(it, 1000L)) } }) // Gallery's "date taken"
            ?: error("MediaStore refused $name")
        try {
            store.openOutputStream(item)!!.use(write)
            store.update(item, contentValuesOf(MediaStore.MediaColumns.IS_PENDING to 0), null, null)
        } catch (e: Exception) { store.delete(item, null, null); throw e } // half of this very file
        return item
    }

    /**
     * MediaStore fills SIZE in only when its scanner gets to a file, some time after we wrote it: until then it
     * reads 0 (a just-saved log showed "0 B"). Then ask the file itself: one fstat, only for those rows.
     */
    fun sizeOf(context: Context, uri: Uri, mediaStoreSize: Long): Long = mediaStoreSize.takeIf { it > 0 }
        ?: runCatching { context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize.coerceAtLeast(0) } }.getOrNull() ?: 0

    /** "0:04 · 1.6 MB · Dec 20, 21:40": locale-aware, as Android's own apps show it. */
    fun details(context: Context, f: Item) = listOfNotNull(
        f.durationMs.takeIf { it > 0 }?.let { DateUtils.formatElapsedTime(it / 1000) },
        Formatter.formatShortFileSize(context, f.size),
        DateUtils.formatDateTime(context, f.addedMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH),
    ).joinToString(" · ")

    /** This run's log (Logcat lets an app read its own lines). Tests swap in Robolectric's log. */
    var liveLog: () -> String = { Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime")).inputStream.bufferedReader().readText() }

    /** Android's clipboard travels over Binder (~1 MB); keep the newest part of a longer log. */
    const val CLIP_MAX = 400_000

    /** Lines worth keeping when a log is too long: the app's, both players', FFmpeg's, and any error. */
    private val OURS = Regex("""^\S+ \S+ +\d+ +\d+ (?:[EF] .*|[VDIW] (?:crops|EventLogger|StudioEvents|ffmpeg-kit|AndroidRuntime) *:.*)$""")

    /**
     * Copy [text] to the clipboard; returns how many characters were left out. A log that doesn't fit loses Android's
     * own chatter first (one play writes a megabyte of codec lines), and only then its oldest lines.
     */
    fun copy(context: Context, label: String, text: String): Int {
        val kept = if (text.length <= CLIP_MAX) text else text.lineSequence().filter { OURS.matches(it) }.joinToString("\n").ifEmpty { text }
        val cut = text.length - minOf(kept.length, CLIP_MAX)
        val clip = if (cut == 0) text else "[… $cut characters left out, mostly Android's own lines; the full log is in the saved file]\n" + kept.takeLast(CLIP_MAX)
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
        override fun getItemViewType(position: Int) = if (rows[position].image != null) 1 else 0
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(if (viewType == 1) R.layout.snapshot_item else R.layout.library_item, parent, false))

        override fun onBindViewHolder(h: Holder, position: Int) {
            val row = rows[position]
            if (row.image != null) { // a snapshot: a big thumbnail, its name under it
                h.title.text = row.title
                h.details.text = row.details
                h.thumb.load(row.image)
                h.itemView.isActivated = false
                return
            }
            h.title.text = row.title
            h.details.text = row.details
            // A section title: smaller, muted, no details line; rows are recycled, so set both ways.
            h.title.textSize = if (row.header) 12f else 15f
            h.title.setTextColor(h.title.context.getColor(if (row.header) R.color.ink_muted else R.color.ink))
            h.details.visibility = if (row.header || row.details.isEmpty()) View.GONE else View.VISIBLE
            h.itemView.minimumHeight = if (row.header) (40 * h.itemView.resources.displayMetrics.density).toInt() else (64 * h.itemView.resources.displayMetrics.density).toInt()
            h.thumb.visibility = if (row.video != null) View.VISIBLE else View.GONE
            row.video?.let { h.thumb.load(it) { videoFramePercent(0.5) } }
            h.itemView.isActivated = row.key != null && row.key == active
            h.itemView.isClickable = row.onClick != null
            h.itemView.setOnClickListener(row.onClick?.let { f -> View.OnClickListener { f() } })
            h.itemView.setOnLongClickListener(row.onHold?.let { f -> View.OnLongClickListener { f(); true } })
            h.itemView.isLongClickable = row.onHold != null
        }
    }
}
