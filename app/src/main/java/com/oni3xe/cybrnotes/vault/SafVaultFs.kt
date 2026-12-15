package com.oni3xe.cybrnotes.vault

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * [VaultFs] on a tree the user picked with ACTION_OPEN_DOCUMENT_TREE, through DocumentsContract
 * directly (no androidx.documentfile wrapper, no per-file findFile loops): [scan] is one child query per directory,
 * and path -> document id lookups come from a cache filled by those queries (a stale id is dropped
 * and looked up again once). Files are created as application/octet-stream so the provider keeps
 * the exact name (`.md`, `.canvas`) instead of adding an extension.
 */
class SafVaultFs(private val resolver: ContentResolver, private val tree: Uri, override val label: String) : VaultFs {
    private val rootId = DocumentsContract.getTreeDocumentId(tree)
    private val ids = ConcurrentHashMap<String, String>()

    override val readThreads: Int get() = READ_THREADS

    private class Child(val id: String, val name: String, val dir: Boolean, val modified: Long, val size: Long)

    private fun docUri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun children(dirId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId)
        val out = ArrayList<Child>()
        resolver.query(uri, COLUMNS, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += Child(
                    id = c.getString(0),
                    name = c.getString(1) ?: continue,
                    dir = c.getString(2) == Document.MIME_TYPE_DIR,
                    modified = if (c.isNull(3)) 0L else c.getLong(3),
                    size = if (c.isNull(4)) 0L else c.getLong(4),
                )
            }
        } ?: throw IOException("query")
        return out
    }

    private fun queryOne(id: String): Child? = try {
        resolver.query(docUri(id), COLUMNS, null, null, null)?.use { c ->
            if (!c.moveToFirst()) null else Child(
                c.getString(0), c.getString(1) ?: "", c.getString(2) == Document.MIME_TYPE_DIR,
                if (c.isNull(3)) 0L else c.getLong(3), if (c.isNull(4)) 0L else c.getLong(4),
            )
        }
    } catch (_: Exception) {
        null
    }

    /** Document id for [path] from the cache, else from one child listing of its parent. */
    private fun idOf(path: String, fresh: Boolean = false): String? {
        if (path.isEmpty()) return rootId
        if (!fresh) ids[path]?.let { return it }
        val parentId = idOf(VaultPath.parent(path)) ?: return null
        val parent = VaultPath.parent(path)
        val kids = try { children(parentId) } catch (_: Exception) { return null }
        ids.keys.removeAll { VaultPath.parent(it) == parent }
        for (k in kids) ids[VaultPath.join(parent, k.name)] = k.id
        return ids[path]
    }

    /** Looks [path] up, re-listing the parent once when the cached id went stale (external rename/delete). */
    private fun <T> withDoc(path: String, block: (String) -> T?): T? {
        val id = idOf(path) ?: return null
        val first = try { block(id) } catch (_: FileNotFoundException) { null } catch (_: IllegalArgumentException) { null }
        if (first != null) return first
        forget(path)
        val again = idOf(path, fresh = true) ?: return null
        return try { block(again) } catch (_: FileNotFoundException) { null }
    }

    private fun forget(path: String) {
        ids.keys.removeAll { VaultPath.isUnder(it, path) }
    }

    override fun scan(): List<VaultEntry> {
        val out = ArrayList<VaultEntry>()
        ids.clear()
        // One level of the tree at a time: its folders are listed side by side (each listing is an IPC
        // round trip), then handled in order, so the result order is the same as a plain walk.
        var level: List<Pair<String, String>> = listOf("" to rootId)
        val now = System.currentTimeMillis()
        while (level.isNotEmpty()) {
            val listings = Parallel.map(level, READ_THREADS) { (_, id) -> children(id) }
            val next = ArrayList<Pair<String, String>>()
            for ((i, entry) in level.withIndex()) {
                val (dir, id) = entry
                val leftovers = ArrayList<String>()
                for (k in listings[i].sortedBy { it.name }) {
                    val p = VaultPath.join(dir, k.name)
                    ids[p] = k.id
                    if (!k.dir && SafeWrite.targetOf(k.name) != null && now - k.modified > STALE_MS) leftovers += k.name
                    if (VaultPath.hidden(k.name)) continue
                    out += VaultEntry(p, k.dir, k.modified, k.size)
                    if (k.dir) next += p to k.id
                }
                // An interrupted save: finish it from its verified copy, drop unverified temps.
                if (leftovers.isNotEmpty() && SafeWrite.recover(raw, dir, leftovers) > 0) {
                    val fresh = children(id).associateBy { it.name }
                    for (j in out.indices) {
                        val e = out[j]
                        if (e.parent == dir) fresh[e.name]?.let { c -> out[j] = VaultEntry(e.path, c.dir, c.modified, c.size) }
                    }
                }
            }
            level = next
        }
        return out
    }

    /** The SAF primitives [SafeWrite] builds crash-safe writes and renames from. */
    private val raw = object : RawFiles {
        override fun exists(path: String) = stat(path) != null

        override fun create(path: String) {
            val parent = VaultPath.parent(path)
            val parentId = idOf(parent) ?: throw IOException("parent")
            val uri = DocumentsContract.createDocument(resolver, docUri(parentId), OCTET, VaultPath.name(path))
                ?: throw IOException("create")
            val id = DocumentsContract.getDocumentId(uri)
            val name = queryOne(id)?.name ?: VaultPath.name(path)
            if (name != VaultPath.name(path)) {
                DocumentsContract.deleteDocument(resolver, uri)
                throw IOException("name taken")
            }
            ids[path] = id
        }

        override fun overwrite(path: String, bytes: ByteArray) {
            val id = (if (stat(path) != null) ids[path] else null) ?: throw IOException("missing")
            resolver.openOutputStream(docUri(id), "wt")?.use { it.write(bytes) } ?: throw IOException("open")
        }

        override fun read(path: String): ByteArray? = this@SafVaultFs.read(path)

        override fun rename(path: String, newName: String): String {
            val id = (if (stat(path) != null) ids[path] else null) ?: throw IOException("missing")
            val renamed = DocumentsContract.renameDocument(resolver, docUri(id), newName) ?: throw IOException("rename")
            forget(path)
            val newId = DocumentsContract.getDocumentId(renamed)
            val name = queryOne(newId)?.name ?: newName
            ids[VaultPath.join(VaultPath.parent(path), name)] = newId
            return name
        }

        override fun delete(path: String) = this@SafVaultFs.delete(path)
    }

    override fun list(dir: String): List<VaultEntry> {
        val id = idOf(dir) ?: return emptyList()
        return children(id).map { k ->
            val p = VaultPath.join(dir, k.name)
            ids[p] = k.id
            VaultEntry(p, k.dir, k.modified, k.size)
        }
    }

    override fun stat(path: String): VaultEntry? {
        if (path.isEmpty()) return VaultEntry("", true, 0L, 0L)
        val c = withDoc(path) { id -> queryOne(id)?.takeIf { it.name == VaultPath.name(path) } } ?: return null
        return VaultEntry(path, c.dir, c.modified, c.size)
    }

    override fun read(path: String): ByteArray? = withDoc(path) { id ->
        resolver.openInputStream(docUri(id))?.use { it.readBytes() }
    }

    override fun write(path: String, bytes: ByteArray): VaultEntry {
        mkdirs(VaultPath.parent(path))
        SafeWrite.write(raw, path, bytes)
        return stat(path) ?: throw IOException("stat")
    }

    override fun mkdirs(path: String) {
        if (path.isEmpty()) return
        val have = stat(path)
        if (have != null) {
            if (!have.dir) throw IOException("not a directory")
            return
        }
        val parent = VaultPath.parent(path)
        mkdirs(parent)
        val parentId = idOf(parent) ?: throw IOException("parent")
        val uri = DocumentsContract.createDocument(resolver, docUri(parentId), Document.MIME_TYPE_DIR, VaultPath.name(path))
            ?: throw IOException("mkdir")
        ids[path] = DocumentsContract.getDocumentId(uri)
    }

    override fun move(from: String, to: String): String {
        val src = stat(from) ?: throw IOException("missing")
        if (!from.equals(to, ignoreCase = true) && stat(to) != null) throw IOException("exists")
        val srcId = ids[from] ?: throw IOException("missing")
        val fromParent = VaultPath.parent(from)
        val toParent = VaultPath.parent(to)
        var uri = docUri(srcId)
        if (fromParent != toParent) {
            mkdirs(toParent)
            val moved = try {
                DocumentsContract.moveDocument(resolver, uri, docUri(idOf(fromParent)!!), docUri(idOf(toParent)!!))
            } catch (_: Exception) {
                null
            }
            if (moved == null) {
                // Provider without move: copy then delete the source.
                copyTree(from, VaultPath.join(toParent, VaultPath.name(from)), src.dir)
                delete(from)
                forget(from)
                idOf(VaultPath.join(toParent, VaultPath.name(from)), fresh = true)
                return finishRename(VaultPath.join(toParent, VaultPath.name(from)), to)
            }
            uri = moved
            forget(from)
            ids[VaultPath.join(toParent, VaultPath.name(from))] = DocumentsContract.getDocumentId(uri)
        } else {
            forget(from)
            ids[from] = srcId
        }
        return finishRename(VaultPath.join(toParent, VaultPath.name(from)), to)
    }

    private fun finishRename(at: String, to: String): String {
        if (at == to) return to
        if (ids[at] == null) idOf(at, fresh = true) ?: throw IOException("missing")
        return VaultPath.join(VaultPath.parent(to), SafeWrite.rename(raw, at, VaultPath.name(to)))
    }

    private fun copyTree(from: String, to: String, dir: Boolean) {
        if (!dir) {
            write(to, read(from) ?: throw IOException("read"))
            return
        }
        mkdirs(to)
        for (k in list(from)) copyTree(k.path, VaultPath.join(to, k.name), k.dir)
    }

    override fun delete(path: String) {
        if (path.isEmpty()) throw IOException("root")
        val id = (if (stat(path) == null) null else ids[path]) ?: return
        if (!DocumentsContract.deleteDocument(resolver, docUri(id))) throw IOException("delete")
        forget(path)
    }

    companion object {
        private const val OCTET = "application/octet-stream"

        /** Parallel binder calls for listing and reading; the provider has its own pool, 6 keeps it busy without flooding it. */
        private const val READ_THREADS = 6
        /** Leftover temps younger than this may belong to a save still running; they are left alone. */
        const val STALE_MS = 2 * 60 * 1000L
        private val COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_SIZE,
        )
    }
}
