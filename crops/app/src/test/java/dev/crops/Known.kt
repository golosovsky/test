package dev.crops

import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * What desktop FFmpeg said or made before, by everything it depends on: the program itself, the command, and the content of
 * every file in it. The same command on the same bytes gives the same bytes, so tests check a result again without waiting for
 * it to be made again; change anything (a flag, a filter, the clip, FFmpeg) and it runs. FFmpeg was two thirds of the suite's work.
 * Runs in several test JVMs at once: the second to ask for a thing waits for the first. In app/build/known; CROPS_FRESH=1 runs everything.
 *
 * Never known, always run: what the app itself saves (its progress and cancelling are what is tested), a list of files to join
 * (its content says nothing about theirs), and a command that writes more than one file.
 */
object Known {
    private val dir = File("build/known").apply { mkdirs() }
    private val fresh = System.getenv("CROPS_FRESH") == "1"
    private const val MAX = 48L shl 20
    val hits = AtomicInteger(); val runs = AtomicInteger()

    init {
        val old = System.currentTimeMillis() - 2 * 86_400_000L
        dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
        Runtime.getRuntime().addShutdownHook(Thread { File(dir, "log.txt").appendText("${hits.get()} known, ${runs.get()} run\n" + slow.joinToString("") { "$it\n" }) })
    }

    private val sums = ConcurrentHashMap<List<Any>, String>()
    private fun sha() = MessageDigest.getInstance("SHA-256")
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun sum(f: File) = sums.getOrPut(listOf(f.path, f.length(), Files.getLastModifiedTime(f.toPath()))) {
        val d = sha(); f.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }; hex(d.digest())
    }

    private fun program(ffDir: String, tool: String) = programs.getOrPut("$ffDir/$tool") {
        val libs = File(ffDir).resolveSibling("lib").listFiles { f -> Regex("lib(av|sw|x26).*").matches(f.name) }.orEmpty().sorted()
        "$tool ${sum(File("$ffDir/$tool"))} ${libs.joinToString { "${it.name} ${it.length()}" }}"
    }
    private val programs = ConcurrentHashMap<String, String>()

    /** The key of a command and the file it makes, if any; null when it can't be known. */
    private fun key(ffDir: String, tool: String, args: List<String>): Pair<String, File?>? {
        if (fresh || "concat" in args) return null
        val makes = args.last().takeIf { tool == "ffmpeg" && (it.startsWith("/") || it.startsWith("build/")) }?.let(::File)
        val said = StringBuilder(program(ffDir, tool))
        for ((i, a) in args.withIndex()) {
            if (i == args.lastIndex && makes != null) { said.append("\u0000to ").append(makes.extension); continue }
            val f = File(a)
            if (i > 0 && args[i - 1].startsWith("-metadata")) said.append('\u0000').append(a) // text, whatever it says
            else if (f.isFile) said.append("\u0000file ").append(sum(f))
            else if (Regex("(?<![\\w.:])/(?:tmp|root|home)/").containsMatchIn(a)) return null // a path inside a filter or an option
            else said.append('\u0000').append(a)
        }
        return hex(sha().digest(said.toString().toByteArray())) to makes
    }

    /** The output of [tool] with [args], from [run] if it isn't known; what the command makes as a file is then there too. Null: it failed. */
    fun output(ffDir: String, tool: String, args: List<String>, run: () -> ByteArray?): ByteArray? {
        val (key, makes) = key(ffDir, tool, args) ?: return really(tool, args, run)
        val said = File(dir, key); val made = File(dir, "$key.made")
        return alone(key) {
            if (said.isFile && (makes == null || made.isFile)) {
                hits.incrementAndGet(); said.setLastModified(System.currentTimeMillis()); made.setLastModified(System.currentTimeMillis())
                if (makes != null) made.copyTo(makes, overwrite = true)
                return@alone said.readBytes()
            }
            val out = really(tool, args, run) ?: return@alone null
            if (out.size <= MAX && (makes == null || makes.isFile && makes.length() <= MAX)) {
                if (makes != null) keep(made) { makes.copyTo(it, overwrite = true) }
                keep(said) { it.writeBytes(out) } // last: it says that all is there
            }
            out
        }
    }

    private val slow = java.util.concurrent.ConcurrentLinkedQueue<String>()
    /** Run it, and note what takes long: build/known/log.txt says where the suite's time still goes. */
    fun <T> really(tool: String, args: List<String>, run: () -> T): T {
        runs.incrementAndGet(); val from = System.nanoTime()
        try { return run() } finally { ((System.nanoTime() - from) / 1e9).let { if (it > 1.5) slow += "%6.1f s  $tool ${args.joinToString(" ").replace('\n', ' ').take(900)}".format(it) } }
    }

    private fun keep(to: File, write: (File) -> Unit) {
        val part = File(dir, "${to.name}.${ProcessHandle.current().pid()}"); write(part)
        Files.move(part.toPath(), to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    private val monitors = ConcurrentHashMap<String, Any>()
    /** One at a time for [key]: threads of this JVM by a monitor, other JVMs by a file lock. */
    private fun <T> alone(key: String, what: () -> T): T = synchronized(monitors.getOrPut(key) { Any() }) {
        FileChannel.open(File(dir, "$key.lock").toPath(), CREATE, WRITE).use { c -> c.lock().use { what() } }
    }
}
