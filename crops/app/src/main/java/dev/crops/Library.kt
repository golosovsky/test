package dev.crops

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.core.content.contentValuesOf

/**
 * Crops' own files in Download/crops, through MediaStore; and the log. No storage permission: Android lists only files
 * this install saved.
 */
object Library {
    data class Item(val uri: Uri, val name: String, val size: Long, val addedMs: Long, val durationMs: Long)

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

    /** "1.6 MB · Dec 20, 21:40": locale-aware, as Android's own apps show it. */
    fun details(context: Context, f: Item) = listOfNotNull(
        Formatter.formatShortFileSize(context, f.size),
        DateUtils.formatDateTime(context, f.addedMs, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH),
    ).joinToString(" · ")

    /** This run's log (Logcat lets an app read its own lines). Tests swap in Robolectric's log. */
    var liveLog: () -> String = { Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "threadtime")).inputStream.bufferedReader().readText() }

    /** Android's clipboard travels over Binder (~1 MB). Of a longer log keep the beginning, which says what the phone is, and the newest part. */
    const val CLIP_MAX = 400_000
    private const val CLIP_HEAD = 20_000

    /** Lines worth keeping when a log is too long: the app's, both players', FFmpeg's, and any error. */
    private val OURS = Regex("""^\S+ \S+ +\d+ +\d+ (?:[EF] .*|[VDIW] (?:crops|EventLogger|StudioEvents|ffmpeg|ffmpeg-kit|AndroidRuntime) *:.*)$""")

    /**
     * Copy [text] to the clipboard; returns how many characters were left out. A log that doesn't fit loses Android's
     * own chatter first (one play writes a megabyte of codec lines), and only then lines from its middle.
     */
    fun copy(context: Context, label: String, text: String): Int {
        val kept = if (text.length <= CLIP_MAX) text else text.lineSequence().filter { OURS.matches(it) }.joinToString("\n").ifEmpty { text }
        val cut = text.length - minOf(kept.length, CLIP_MAX)
        val body = if (kept.length <= CLIP_MAX) kept else kept.take(CLIP_HEAD).substringBeforeLast('\n') + "\n[…]\n" + kept.takeLast(CLIP_MAX - CLIP_HEAD).substringAfter('\n')
        val clip = if (cut == 0) text else "[… $cut characters left out, mostly Android's own lines; the full log is in the saved file]\n$body"
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, clip))
        return cut
    }
}
