package com.kleanthi.obsidianwidget.vault

import android.content.Context
import android.util.Log
import com.kleanthi.obsidianwidget.core.tasks.TaskLineParser
import com.kleanthi.obsidianwidget.core.tasks.VaultTask
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Every task in the vault, for Tasks query blocks.
 *
 * The widget never scans: it reads [snapshot], which only loads the disk cache.
 * [scan] runs in TaskIndexWorker, re-reads only notes whose mtime changed, and
 * saves progress every couple of seconds, so a scan that is killed part-way
 * resumes where it stopped instead of starting over.
 *
 * The cache keeps content only for notes that contain a task line; the rest are
 * stored as "no tasks" and not re-read until they change.
 */
class VaultTaskIndex(private val context: Context) {

    private class Entry(val mtime: Long, val content: String?)

    /** What the widget can show right now. [read] / [total] describe an unfinished scan. */
    data class Snapshot(val tasks: List<VaultTask>, val complete: Boolean, val read: Int, val total: Int)

    private val cacheFile = File(context.cacheDir, "task_index.bin")
    private val meta = context.getSharedPreferences("task_index", Context.MODE_PRIVATE)

    private val rootKey get() = VaultRepository(context).vaultUri?.toString()

    /** False until a scan of the current vault folder has finished once. */
    val isComplete get() = meta.getBoolean("complete", false) && meta.getString("root", null) == rootKey
    val lastScanAt get() = meta.getLong("scanned_at", 0L)

    fun snapshot(): Snapshot {
        val root = VaultRepository(context).vaultUri?.toString() ?: return Snapshot(emptyList(), true, 0, 0)
        val stamp = cacheFile.lastModified() * 31 + cacheFile.length()
        val tasks = synchronized(MEMO_LOCK) {
            if (memoStamp == stamp && memoRoot == root) memoTasks else {
                val entries = synchronized(LOCK) { load(root) }
                parseAll(entries).also { memoTasks = it; memoStamp = stamp; memoRoot = root }
            }
        }
        return Snapshot(tasks, isComplete, meta.getInt("read", 0), meta.getInt("total", 0))
    }

    /**
     * Brings the cache up to date with the vault. [stop] is polled between
     * batches; [onProgress] runs after each progress save.
     */
    fun scan(stop: () -> Boolean, onProgress: () -> Unit) {
        val repo = VaultRepository(context)
        val root = repo.vaultUri?.toString() ?: return
        val entries = HashMap(synchronized(LOCK) { load(root) })
        val files = repo.scanMarkdown()
        val todo = files.filter { entries[it.path]?.mtime != it.mtime }
        Log.i(TAG, "scan: ${files.size} notes, ${todo.size} to read")
        var done = files.size - todo.size
        setProgress(false, done, files.size)
        onProgress()

        val pool = Executors.newFixedThreadPool(THREADS)
        try {
            var lastSave = System.currentTimeMillis()
            for (batch in todo.chunked(BATCH)) {
                if (stop()) {
                    persist(root, entries, false, done, files.size)
                    return
                }
                val results = pool.invokeAll(batch.map { f ->
                    Callable { f to repo.readDocument(f.docId) }
                })
                for (r in results) {
                    val (f, text) = r.get()
                    // An unreadable file keeps mtime 0 so the next scan tries again.
                    entries[f.path] = Entry(if (text == null) 0L else f.mtime,
                        text?.takeIf { TASK_LINE.containsMatchIn(it) })
                }
                done += batch.size
                if (System.currentTimeMillis() - lastSave > SAVE_EVERY_MS) {
                    persist(root, entries, false, done, files.size)
                    lastSave = System.currentTimeMillis()
                    onProgress()
                }
            }
        } finally {
            pool.shutdownNow()
        }
        val listed = files.mapTo(HashSet()) { it.path }
        entries.keys.retainAll(listed)  // notes deleted or moved since the last scan
        persist(root, entries, true, files.size, files.size)
        meta.edit().putLong("scanned_at", System.currentTimeMillis()).apply()
        onProgress()
    }

    /** The widget changed a note: show the edit at once and re-read it on the next scan. */
    fun noteEdited(path: String, content: String) {
        val root = VaultRepository(context).vaultUri?.toString() ?: return
        synchronized(LOCK) {
            val entries = HashMap(load(root))
            entries[path] = Entry(-1L, content.takeIf { TASK_LINE.containsMatchIn(it) })
            save(root, entries)
        }
    }

    private fun persist(root: String, entries: Map<String, Entry>, complete: Boolean, read: Int, total: Int) {
        synchronized(LOCK) { save(root, entries) }
        setProgress(complete, read, total)
    }

    private fun setProgress(complete: Boolean, read: Int, total: Int) {
        meta.edit().putString("root", rootKey).putBoolean("complete", complete).putInt("read", read).putInt("total", total).apply()
    }

    private fun parseAll(entries: Map<String, Entry>): List<VaultTask> = entries.entries
        .filter { it.value.content != null }
        .sortedBy { it.key }
        .flatMap { (path, e) ->
            try { TaskLineParser.parseFile(path, e.content!!) } catch (t: Throwable) {
                Log.w(TAG, "task parse failed: $path", t); emptyList()
            }
        }

    private fun load(root: String): Map<String, Entry> = try {
        DataInputStream(cacheFile.inputStream().buffered()).use { inp ->
            if (inp.readInt() != VERSION || inp.readUTF() != root) return emptyMap()
            val n = inp.readInt()
            HashMap<String, Entry>(n).apply {
                repeat(n) {
                    val path = inp.readUTF()
                    val mtime = inp.readLong()
                    val content = if (inp.readBoolean()) {
                        ByteArray(inp.readInt()).also { inp.readFully(it) }.toString(Charsets.UTF_8)
                    } else null
                    put(path, Entry(mtime, content))
                }
            }
        }
    } catch (e: Exception) { emptyMap() }

    private fun save(root: String, entries: Map<String, Entry>) {
        try {
            val tmp = File(cacheFile.path + ".tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(VERSION)
                out.writeUTF(root)
                out.writeInt(entries.size)
                for ((path, e) in entries) {
                    out.writeUTF(path)
                    out.writeLong(e.mtime)
                    out.writeBoolean(e.content != null)
                    if (e.content != null) {
                        val bytes = e.content.toByteArray(Charsets.UTF_8)
                        out.writeInt(bytes.size)
                        out.write(bytes)
                    }
                }
            }
            tmp.renameTo(cacheFile)
        } catch (e: Exception) { Log.w(TAG, "task cache write failed", e) }
    }

    companion object {
        private const val TAG = "VaultTaskIndex"
        private const val VERSION = 2
        private const val THREADS = 6
        private const val BATCH = 48
        private const val SAVE_EVERY_MS = 2_000L
        private val LOCK = Any()
        private val MEMO_LOCK = Any()
        private var memoStamp = -1L
        private var memoRoot: String? = null
        private var memoTasks: List<VaultTask> = emptyList()
        private val TASK_LINE = Regex("""(?m)^\s*[-*+]\s+\[.]""")
    }
}
