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
        private val ids = AtomicLong()
    }

    override fun onCreate() = true

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val dir = File(root, values!!.getAsString(MediaStore.MediaColumns.RELATIVE_PATH)).apply { mkdirs() }
        val name = values.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)
        var f = File(dir, name); var n = 0
        while (!f.createNewFile()) f = File(dir, "${name.substringBeforeLast('.')} (${++n}).${name.substringAfterLast('.')}")
        return ContentUris.withAppendedId(uri, ids.incrementAndGet()).also { files[it] = f }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(files.getValue(uri), ParcelFileDescriptor.parseMode(mode))

    /** One file: its name. The collection: every file's folder and size (the app filters to Download/crops). */
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?) =
        files[uri]?.let { MatrixCursor(arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)).apply { addRow(arrayOf(it.name)) } }
            ?: MatrixCursor(arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE)).apply {
                files.values.forEach { addRow(arrayOf<Any>(it.parentFile!!.relativeTo(root).path + "/", it.length())) }
            }

    override fun getType(uri: Uri): String? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int = error("app tried to modify $uri")
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = error("app tried to delete $uri")
}
