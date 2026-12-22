package dev.crops

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Process
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.text.format.Formatter
import android.util.Log
import coil3.SingletonImageLoader
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * What Crops keeps where, measured with Android's own APIs: StorageStatsManager (the same numbers as
 * Settings > Apps > Crops > Storage), the app's private folders on disk, its files in Download/crops
 * (MediaStore), and its in-memory caches.
 */
object Storage {
    /** One line of the breakdown; [files] is null where a file count doesn't apply. */
    data class Item(val title: String, val bytes: Long, val files: Int? = null, val note: String? = null) {
        override fun toString() = "$title: $bytes bytes" + (files?.let { ", $it files" } ?: "") + (note?.let { " ($it)" } ?: "")
    }
    data class Report(val phone: List<Item>, val app: List<Item>, val folders: List<Item>, val downloads: List<Item>, val memory: List<Item>)

    private val notes = mapOf(
        "cache" to "Android may clear it any time",
        "cache/export" to "Export scratch, emptied after every export",
        "cache/compress" to "Compress scratch, emptied after every compression",
        "cache/image_cache" to "Coil keyframe previews",
        "code_cache" to "Android runtime",
        "files/music" to "Songs added to projects",
        "Download/crops" to "Exports",
        "Download/crops/logs" to "Saved logs",
        "Download/crops/compressed" to "Compressed videos",
    )

    fun measure(context: Context): Report = timed("storage: measure") {
        Report(phone(context), app(context), folders(context), downloads(context), memory(context))
            .also { r -> (r.phone + r.app + r.folders + r.downloads + r.memory).forEach { Log.i(TAG, "storage: $it") } }
    }

    private fun phone(context: Context): List<Item> {
        val stats = context.getSystemService(StorageStatsManager::class.java)
        return runCatching {
            val total = Formatter.formatShortFileSize(context, stats.getTotalBytes(StorageManager.UUID_DEFAULT))
            listOf(Item("Free space", stats.getFreeBytes(StorageManager.UUID_DEFAULT), note = "of $total"))
        }.getOrDefault(emptyList())
    }

    /** Exactly what Android's app info page shows: app size, user data, cache. */
    private fun app(context: Context): List<Item> = runCatching {
        val s = context.getSystemService(StorageStatsManager::class.java)
            .queryStatsForPackage(StorageManager.UUID_DEFAULT, context.packageName, Process.myUserHandle())
        listOf(Item("App size", s.appBytes, note = "APK with FFmpeg, compiled code"), Item("User data", s.dataBytes - s.cacheBytes),
            Item("Cache", s.cacheBytes), Item("Total", s.appBytes + s.dataBytes))
    }.onFailure { Log.w(TAG, "storage: app stats unavailable: $it") }.getOrDefault(emptyList())

    /** Each folder in the app's private storage, and each folder inside its cache. */
    private fun folders(context: Context): List<Item> {
        val root = context.dataDir
        fun dirs(d: File) = d.listFiles().orEmpty().filter { Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) }.sortedBy { it.name }
        return dirs(root).flatMap { d -> listOf(d) + if (d.name == "cache") dirs(d) else if (d.name == "files") dirs(d).filter { it.name == "music" } else emptyList() }.map { d ->
            val name = d.relativeTo(root).path
            val sizes = Files.walk(d.toPath()).use { s -> s.filter { Files.isRegularFile(it, NOFOLLOW_LINKS) }.mapToLong { Files.size(it) }.toArray() }
            Item(name, sizes.sum(), sizes.size, notes[name])
        }
    }

    /** Crops' own files in shared storage, per folder (Android lists only files this install saved). */
    private fun downloads(context: Context): List<Item> {
        val byFolder = sortedMapOf<String, MutableList<Long>>()
        runCatching {
            context.contentResolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("Download/crops/%"), null)?.use { c ->
                while (c.moveToNext()) byFolder.getOrPut(c.getString(0).trimEnd('/')) { mutableListOf() } +=
                    Library.sizeOf(context, android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(2)), c.getLong(1))
            }
        }.onFailure { Log.w(TAG, "storage: downloads unavailable: $it") }
        if ("Download/crops" !in byFolder) byFolder["Download/crops"] = mutableListOf()
        return byFolder.map { (folder, sizes) -> Item(folder, sizes.sum(), sizes.size, notes[folder]) }
    }

    private fun memory(context: Context): List<Item> {
        val thumbs = Thumbs.open?.get()?.let { Item("Thumbnails", it.memoryBytes(), note = "${it.frames()} frames, up to 64 MB") }
            ?: Item("Thumbnails", 0, note = "no video open")
        val coil = SingletonImageLoader.get(context).memoryCache
        return listOfNotNull(thumbs, coil?.let { Item("Keyframe previews", it.size, note = "Coil, up to ${it.maxSize / (1 shl 20)} MB") })
    }
}
