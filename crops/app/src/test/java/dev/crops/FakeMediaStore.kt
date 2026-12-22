package dev.crops

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Stands in for Android's MediaProvider on Robolectric: insert() creates a new file under [root], and a
 * taken name becomes "name (1).ext" like the real one. update() and delete() fail the test: the app
 * must never change or remove a file in shared storage.
 */
class FakeMediaStore : ContentProvider() {
    companion object {
        val root = File(ExportTest.work, "storage")
        val files = ConcurrentHashMap<Uri, File>()
        /** Gallery's "date taken" (ms) the app gave each file on insert. */
        val taken = ConcurrentHashMap<File, Long>()
        private val ids = AtomicLong()
        /** Files being written: no other app sees them. */
        val pending: MutableSet<Uri> = ConcurrentHashMap.newKeySet()
    }

    /** A new phone for each test: nothing made yet. */
    override fun onCreate() = true.also { files.clear(); taken.clear(); pending.clear() }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val dir = File(root, values!!.getAsString(MediaStore.MediaColumns.RELATIVE_PATH)).apply { mkdirs() }
        val name = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
        var f = File(dir, name); var n = 0
        while (!f.createNewFile()) f = File(dir, "${name.substringBeforeLast('.')} (${++n}).${name.substringAfterLast('.')}")
        values.getAsLong(MediaStore.MediaColumns.DATE_TAKEN)?.let { taken[f] = it }
        return ContentUris.withAppendedId(uri, ids.incrementAndGet()).also { files[it] = f; if (values.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 1) pending += it }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(files.getValue(uri), ParcelFileDescriptor.parseMode(mode))

    /** One file: its name. The collection: every file, with the columns asked for (the app filters by folder). */
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) =
        files[uri]?.let { f -> (projection ?: arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)).let { cols -> MatrixCursor(cols).apply { addRow(cols.map { column(it, uri, f) }.toTypedArray()) } } }
            ?: MatrixCursor(projection!!).apply {
                files.forEach { (u, f) -> addRow(projection.map { col -> column(col, u, f) }.toTypedArray()) }
            }

    private fun column(name: String, u: Uri, f: File): Any = when (name) {
        MediaStore.MediaColumns._ID -> ContentUris.parseId(u)
        MediaStore.MediaColumns.DISPLAY_NAME -> f.name
        MediaStore.MediaColumns.SIZE -> 0L // like the phone before its media scanner reaches a new file (the app must cope)
        MediaStore.MediaColumns.DATE_ADDED -> f.lastModified() / 1000
        MediaStore.MediaColumns.DURATION -> 0L
        MediaStore.MediaColumns.RELATIVE_PATH -> f.parentFile!!.relativeTo(root).path + "/"
        MediaStore.MediaColumns.DATA -> f.path
        android.provider.OpenableColumns.SIZE -> f.length()
        else -> error("column $name")
    }

    override fun getType(uri: Uri): String? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int {
        check(pending.remove(uri) && values!!.keySet() == setOf(MediaStore.MediaColumns.IS_PENDING) && values.getAsInteger(MediaStore.MediaColumns.IS_PENDING) == 0) { "app tried to modify $uri" }
        return 1
    }
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int {
        check(pending.remove(uri)) { "app tried to delete $uri" } // only a file of its own that it couldn't finish
        files.remove(uri)!!.delete(); return 1
    }
}
