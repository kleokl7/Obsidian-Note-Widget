package com.kleanthi.obsidianwidget.vault

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

class VaultRepository(private val context: Context) {
    private val prefs = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    var vaultUri: Uri?
        get() = prefs.getString("tree_uri", null)?.let(Uri::parse)
        set(value) { prefs.edit().putString("tree_uri", value?.toString()).apply() }

    val vaultName: String?
        get() = root()?.name

    private fun root(): DocumentFile? = vaultUri?.let { DocumentFile.fromTreeUri(context, it) }

    fun isValidVault(): Boolean {
        val r = root() ?: return false
        return r.isDirectory && r.findFile(".obsidian") != null
    }

    data class NoteRef(val relPath: String, val name: String)

    fun listNotes(): List<NoteRef> =
        try { scanMarkdown() } catch (e: Exception) { emptyList() }
            .map { NoteRef(it.path, it.path.substringAfterLast('/').removeSuffix(".md")) }
            .sortedBy { it.relPath.lowercase() }

    /** A markdown file found by [scanMarkdown]: vault-relative path, SAF document id, mtime. */
    data class MdFile(val path: String, val docId: String, val mtime: Long)

    /**
     * Every .md file in the vault, skipping dot-folders (.obsidian, .trash …).
     *
     * One DocumentsContract query per folder returns names, types and mtimes
     * together. DocumentFile.listFiles() + name/isDirectory costs several binder
     * calls per file, which never finished on a 2,000-note vault.
     */
    fun scanMarkdown(): List<MdFile> {
        val root = vaultUri ?: return emptyList()
        val out = mutableListOf<MdFile>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val stack = ArrayDeque<Pair<String, String>>()  // docId, path prefix
        stack.add(DocumentsContract.getTreeDocumentId(root) to "")
        while (stack.isNotEmpty()) {
            val (dirId, prefix) = stack.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(root, dirId)
            context.contentResolver.query(children, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    if (name.startsWith(".")) continue
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        stack.add(id to "$prefix$name/")
                    } else if (name.endsWith(".md", ignoreCase = true)) {
                        out.add(MdFile("$prefix$name", id, if (c.isNull(3)) 0L else c.getLong(3)))
                    }
                }
            }
        }
        return out
    }

    /** Reads a file found by [scanMarkdown], by document id (no path lookup). */
    fun readDocument(docId: String): String? = try {
        val root = vaultUri ?: throw IllegalStateException("no vault")
        val uri = DocumentsContract.buildDocumentUriUsingTree(root, docId)
        context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
    } catch (e: Exception) { null }

    private fun find(relPath: String): DocumentFile? {
        var cur = root() ?: return null
        for (seg in relPath.split('/')) {
            if (seg.isEmpty()) continue
            cur = cur.findFile(seg) ?: return null
        }
        return cur
    }

    fun readNote(relPath: String): String? = try {
        find(relPath)?.let { f ->
            context.contentResolver.openInputStream(f.uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            }
        }
    } catch (e: Exception) { null }

    fun writeNote(relPath: String, content: String): Boolean = try {
        val f = find(relPath)
        if (f == null) false
        else context.contentResolver.openOutputStream(f.uri, "wt")?.use {
            it.write(content.toByteArray(Charsets.UTF_8))
            true
        } ?: false
    } catch (e: Exception) { false }

    fun mtime(relPath: String): Long = find(relPath)?.lastModified() ?: 0L
}
