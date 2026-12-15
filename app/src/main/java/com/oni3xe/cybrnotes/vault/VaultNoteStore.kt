package com.oni3xe.cybrnotes.vault

import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteConflictException
import com.oni3xe.cybrnotes.data.NoteErrors
import com.oni3xe.cybrnotes.data.NoteExport
import com.oni3xe.cybrnotes.data.NoteRepository
import com.oni3xe.cybrnotes.data.NoteStoreException
import com.oni3xe.cybrnotes.data.NotesDocument
import java.util.UUID

/**
 * Notes as `<title>.md` files in the vault, folders as real directories. Every other file in the
 * vault is listed too (title = name without extension, [Note.ext] its extension) and kept as raw
 * text, or as a [Note.binary] entry that is never read into memory or written. The files are the source
 * of truth; this class only keeps what it last read (paths, modified times, parsed files) to diff
 * a save into the few file operations it needs and to skip re-reading unchanged files on rescan.
 *
 * Frontmatter: `id` (stable across renames), `created` (ISO instant), `pinned: true`, and `title`
 * only when the title is not the file name (characters a file name cannot hold, collisions,
 * empty titles). Every other key is kept as written. `modified` is the file's own time.
 *
 * A save never overwrites a file that changed on disk since it was read: the app's version is
 * written next to it as `<title> (conflict).md` and [NoteConflictException] is thrown so the
 * caller rescans. Deleted notes go to the vault's `.trash/` (Obsidian's own trash folder).
 */
class VaultNoteStore(
    val fs: VaultFs,
    private val index: ScanIndex? = null,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : NoteRepository {
    private class Tracked(val note: Note, val path: String, val modified: Long, val front: Frontmatter?)

    /** [src] is the text a markdown [file] was parsed from, kept only to write the scan index. */
    private class Parsed(val modified: Long, val size: Long, val file: MarkdownFile?, val text: String?, val crlf: Boolean, val reason: String? = null, val src: String? = null)

    private var indexed: Map<String, IndexedFile>? = null

    private val tracked = LinkedHashMap<String, Tracked>()
    private val folderPaths = LinkedHashMap<String, String>()
    private val idForPath = HashMap<String, String>()
    private val cache = HashMap<String, Parsed>()
    private var primed: NotesDocument? = null

    /**
     * Ids the caller has seen (the last [load] plus what it saved since). Only these can be deleted
     * by leaving them out of a saved document; a file that appeared in a rescan the caller has not
     * loaded yet is never trashed just because the caller's list is older.
     */
    private var known: Set<String> = emptySet()
    private var knownFolders: Set<String> = emptySet()

    /** Snapshot taken after every scan/save, so the UI thread can read it while a write runs. */
    @Volatile
    private var paths: Map<String, String> = emptyMap()

    /** Vault-relative path of every file the store knows, by note id. Never blocks. */
    fun notePaths(): Map<String, String> = paths

    @Synchronized
    fun folderPath(id: String): String? = folderPaths[id]

    /** Scans now (call off the main thread); the next [load] returns this result without scanning again. */
    @Synchronized
    fun preload() {
        primed = scan()
    }

    @Synchronized
    override fun load(): NotesDocument {
        val doc = primed ?: scan()
        primed = null
        known = doc.notes.map { it.id }.toSet()
        knownFolders = doc.folders.map { it.id }.toSet()
        return doc
    }

    private fun scan(): NotesDocument {
        val entries = try {
            fs.scan()
        } catch (_: Exception) {
            throw NoteStoreException(NoteErrors.READ)
        }
        val dirs = entries.filter { it.dir }
        val oldFolderIds = folderPaths.entries.associate { (id, p) -> p to id }
        folderPaths.clear()
        val folderIdByPath = HashMap<String, String>()
        for (d in dirs) {
            val id = oldFolderIds[d.path] ?: "dir:${d.path}"
            folderPaths[id] = d.path
            folderIdByPath[d.path] = id
        }
        val folders = dirs.map { d ->
            Folder(folderIdByPath.getValue(d.path), d.name, d.modified, d.modified, folderIdByPath[d.parent])
        }
        val oldNoteIds = tracked.values.associate { it.path to it.note.id }
        tracked.clear()
        val files = entries.filter { e -> !e.dir && !VaultPath.hidden(e.name) && (e.parent.isEmpty() || e.parent in folderIdByPath) }
        val fresh = fill(files)
        val seen = HashSet<String>()
        for (e in files) {
            val ext = FileFormat.ext(e.name)
            val parsed = cache[e.path]?.takeIf { it.modified == e.modified && it.size == e.size } ?: continue
            seen += e.path
            val front = parsed.file?.front
            var id = front?.scalar("id")?.takeIf { it.isNotBlank() }
                ?: oldNoteIds[e.path]
                ?: idForPath.getOrPut(e.path) { newId() }
            if (id in tracked) id = idForPath.getOrPut(e.path) { newId() }.let { if (it in tracked) newId().also { n -> idForPath[e.path] = n } else it }
            val stem = FileFormat.stem(e.name)
            val binary = parsed.file == null && parsed.text == null
            val note = Note(
                id = id,
                title = front?.scalar("title") ?: stem,
                body = parsed.file?.body ?: parsed.text ?: "",
                createdAt = Yaml.instant(front?.scalar("created")) ?: e.modified,
                updatedAt = e.modified,
                folderId = folderIdByPath[e.parent],
                pinned = Yaml.bool(front?.scalar("pinned")) == true,
                ext = ext,
                binary = binary,
                crlf = parsed.crlf,
                size = e.size,
                reason = parsed.reason,
            )
            tracked[id] = Tracked(note, e.path, e.modified, front)
        }
        val dropped = cache.keys.retainAll(seen)
        if (fresh > 0 || dropped) index?.save(cache.mapValues { (_, p) -> IndexedFile(p.modified, p.size, p.src ?: p.text, p.crlf, p.reason) })
        paths = tracked.mapValues { it.value.path }
        return NotesDocument(folders, tracked.values.map { it.note })
    }

    /**
     * Makes [cache] hold a current parse of every file in [files]: from memory, else from the scan index
     * of the last run, else by reading the file. Files to read are fetched in batches, several at a time.
     * Returns how many files were read (0 means nothing changed since the index was written).
     */
    private fun fill(files: List<VaultEntry>): Int {
        val saved = indexed ?: (index?.load() ?: emptyMap()).also { indexed = it }
        val need = ArrayList<VaultEntry>()
        for (e in files) {
            if (cache[e.path]?.let { it.modified == e.modified && it.size == e.size } == true) continue
            val ext = FileFormat.ext(e.name)
            val md = ext == "md"
            val skip = if (md) null else FileFormat.skipRead(ext, e.size)
            if (skip != null) {
                cache[e.path] = Parsed(e.modified, e.size, null, null, false, skip.reason)
                continue
            }
            val hit = saved[e.path]?.takeIf { it.modified == e.modified && it.size == e.size }
            val text = hit?.text
            val restored = when {
                hit == null -> null
                hit.reason != null -> Parsed(e.modified, e.size, null, null, false, hit.reason)
                text == null -> null
                md -> Parsed(e.modified, e.size, MarkdownFile.parse(text), null, hit.crlf, src = text)
                else -> Parsed(e.modified, e.size, null, text, hit.crlf)
            }
            if (restored != null) cache[e.path] = restored else need += e
        }
        for (batch in need.chunked(READ_BATCH)) {
            val bytes = fs.readAll(batch.map { it.path })
            for (e in batch) {
                val data = bytes[e.path] ?: continue
                val md = FileFormat.ext(e.name) == "md"
                val preview = FileFormat.detect(data)
                cache[e.path] = if (preview is FilePreview.Text) {
                    val (text, crlf) = FileFormat.splitEol(preview.text)
                    if (md) Parsed(e.modified, e.size, MarkdownFile.parse(text), null, crlf, src = text) else Parsed(e.modified, e.size, null, text, crlf)
                } else {
                    Parsed(e.modified, e.size, null, null, false, (preview as FilePreview.Binary).reason)
                }
            }
        }
        // The index has been merged into the cache; later scans only need the cache.
        if (saved.isNotEmpty()) indexed = emptyMap()
        return need.size
    }

    @Synchronized
    override fun save(document: NotesDocument) {
        primed = null
        validate(document)
        var conflict = false
        try {
            applyFolders(document)
            conflict = applyNotes(document)
            removeFolders(document)
        } catch (e: NoteStoreException) {
            throw e
        } catch (_: Exception) {
            throw NoteStoreException(NoteErrors.SAVE)
        } finally {
            paths = tracked.mapValues { it.value.path }
            known = known + document.notes.map { it.id } - (known - tracked.keys)
            knownFolders = knownFolders + document.folders.map { it.id } - (knownFolders - folderPaths.keys)
        }
        if (conflict) throw NoteConflictException()
    }

    private fun applyFolders(document: NotesDocument) {
        val byId = document.folders.associateBy { it.id }
        val desired = HashMap<String, String>()
        val taken = HashSet<String>()
        // Folders whose name and parent did not change keep their directory; others get a free name.
        fun parentPath(f: Folder): String = f.parentId?.let { pathFor(byId.getValue(it), byId, desired, taken) } ?: ""
        val existing = document.folders.filter { it.id in folderPaths }.sortedBy { folderPaths.getValue(it.id).count { c -> c == '/' } }
        for (f in existing) {
            val cur = folderPaths.getValue(f.id)
            val parent = parentPath(f)
            if (VaultPath.parent(cur) == parent && VaultPath.name(cur) == dirName(f.name) && cur.lowercase() !in taken) {
                desired[f.id] = cur
                taken += cur.lowercase()
            }
        }
        for (f in document.folders) pathFor(f, byId, desired, taken)
        val order = document.folders.sortedBy { desired.getValue(it.id).count { c -> c == '/' } }
        for (f in order) {
            val want = desired.getValue(f.id)
            val cur = folderPaths[f.id]
            if (cur == null) {
                fs.mkdirs(want)
                folderPaths[f.id] = want
            } else if (cur != want) {
                val target = if (fs.stat(want) == null) want else freeName(VaultPath.parent(want), VaultPath.name(want), "")
                val actual = fs.move(cur, target)
                rebase(cur, actual)
            }
        }
    }

    private fun pathFor(f: Folder, byId: Map<String, Folder>, desired: HashMap<String, String>, taken: HashSet<String>): String {
        desired[f.id]?.let { return it }
        val parent = f.parentId?.let { pathFor(byId.getValue(it), byId, desired, taken) } ?: ""
        val stem = dirName(f.name)
        var n = 1
        while (true) {
            val name = if (n == 1) stem else "$stem $n"
            val p = VaultPath.join(parent, name)
            if (p.lowercase() !in taken) {
                taken += p.lowercase()
                desired[f.id] = p
                return p
            }
            n++
        }
    }

    /** Moves every remembered folder and note path under [from] to [to]. */
    private fun rebase(from: String, to: String) {
        for (k in folderPaths.keys.toList()) folderPaths[k] = VaultPath.rebase(folderPaths.getValue(k), from, to)
        for (k in tracked.keys.toList()) {
            val t = tracked.getValue(k)
            val p = VaultPath.rebase(t.path, from, to)
            if (p != t.path) tracked[k] = Tracked(t.note, p, t.modified, t.front)
        }
        for (k in idForPath.keys.toList()) {
            val p = VaultPath.rebase(k, from, to)
            if (p != k) idForPath[p] = idForPath.remove(k)!!
        }
        cache.keys.removeAll { VaultPath.isUnder(it, from) }
    }

    private fun applyNotes(document: NotesDocument): Boolean {
        var conflict = false
        val ids = document.notes.map { it.id }.toSet()
        for (id in tracked.keys.filter { it !in ids && it in known }) {
            val t = tracked.remove(id) ?: continue
            if (fs.stat(t.path) != null) {
                fs.mkdirs(TRASH)
                fs.move(t.path, freeName(TRASH, FileFormat.stem(VaultPath.name(t.path)), dotExt(t.note.ext)))
            }
            cache.remove(t.path)
        }
        val dirOf = { folderId: String? -> folderId?.let { folderPaths[it] } ?: "" }
        val taken = HashSet<String>()
        val target = HashMap<String, String>()
        // Notes that keep their title and folder keep their file name.
        for (n in document.notes) {
            val t = tracked[n.id] ?: continue
            if (t.note.title == n.title && VaultPath.parent(t.path) == dirOf(n.folderId) && t.path.lowercase() !in taken) {
                target[n.id] = t.path
                taken += t.path.lowercase()
            }
        }
        for (n in document.notes) {
            if (n.id in target) continue
            val dir = dirOf(n.folderId)
            val own = tracked[n.id]?.path
            val stem = fileStem(n.title)
            val ext = dotExt(tracked[n.id]?.note?.ext ?: n.ext)
            var k = 1
            while (true) {
                val p = VaultPath.join(dir, (if (k == 1) stem else "$stem $k") + ext)
                if (p.lowercase() !in taken && (p.equals(own, ignoreCase = true) || fs.stat(p) == null)) {
                    target[n.id] = p
                    taken += p.lowercase()
                    break
                }
                k++
            }
        }
        for (n in document.notes) {
            val want = target.getValue(n.id)
            val t = tracked[n.id]
            val md = (t?.note?.ext ?: n.ext) == "md"
            val binary = t?.note?.binary == true
            val changed = !binary && (
                t == null || t.note.body != n.body ||
                    (md && (VaultPath.name(t.path) != VaultPath.name(want) || t.note.title != n.title || t.note.pinned != n.pinned || t.note.createdAt != n.createdAt))
                )
            var path = t?.path
            var front = t?.front
            var modified = t?.modified ?: 0L
            if (t != null && !changed && t.path == want) continue
            if (t != null) {
                val st = fs.stat(t.path)
                when {
                    st == null -> path = null // gone outside the app: write it again
                    st.modified != t.modified -> {
                        // Changed outside the app since we read it: keep theirs, write ours beside it.
                        if (changed || t.path != want) {
                            if (!binary) {
                                val copy = freeName(VaultPath.parent(t.path), FileFormat.stem(VaultPath.name(t.path)) + " (conflict)", dotExt(t.note.ext))
                                val text = if (md) render(n, (t.front ?: Frontmatter()).with("id", newId()), VaultPath.name(copy)) else n.body
                                fs.write(copy, FileFormat.joinEol(text, t.note.crlf).toByteArray(Charsets.UTF_8))
                            }
                            conflict = true
                        }
                        continue
                    }
                }
            }
            if (path != null && path != want) {
                path = fs.move(path, want)
                cache.remove(t!!.path)
                modified = fs.stat(path)?.modified ?: modified
            }
            if (binary && path == null) {
                tracked.remove(n.id) // a binary file that vanished outside the app: nothing to write back
                continue
            }
            if (changed || path == null) {
                val dest = path ?: want
                val nextFront = if (md) frontFor(n, front, VaultPath.name(dest)) else null
                val text = if (md) MarkdownFile(nextFront, n.body).render() else n.body
                val e = fs.write(dest, FileFormat.joinEol(text, t?.note?.crlf ?: n.crlf).toByteArray(Charsets.UTF_8))
                path = e.path
                front = nextFront
                modified = e.modified
                cache.remove(dest)
            }
            val kept = n.copy(ext = t?.note?.ext ?: n.ext, binary = binary, crlf = t?.note?.crlf ?: n.crlf, reason = if (binary) t?.note?.reason ?: n.reason else null, size = if (binary) t?.note?.size ?: n.size else n.body.length.toLong())
            tracked[n.id] = Tracked(kept, path, modified, front)
        }
        return conflict
    }

    private fun removeFolders(document: NotesDocument) {
        val ids = document.folders.map { it.id }.toSet()
        val gone = folderPaths.entries.filter { it.key !in ids && it.key in knownFolders }.sortedByDescending { it.value.length }
        for ((id, path) in gone) {
            folderPaths.remove(id)
            // Only an empty directory goes; anything else in it (images, other files) stays on disk.
            val left = fs.list(path).filter { !VaultPath.hidden(it.name) }
            if (left.isEmpty()) fs.delete(path)
        }
    }

    private fun render(n: Note, front: Frontmatter, fileName: String): String =
        MarkdownFile(frontFor(n, front, fileName, keepId = true), n.body).render()

    private fun frontFor(n: Note, front: Frontmatter?, fileName: String, keepId: Boolean = false): Frontmatter {
        var f = front ?: Frontmatter()
        if (!keepId && f.scalar("id") != n.id) f = f.with("id", n.id)
        if (Yaml.instant(f.scalar("created")) != n.createdAt) f = f.with("created", Yaml.instantText(n.createdAt))
        val pinned = Yaml.bool(f.scalar("pinned")) == true
        if (pinned != n.pinned) f = f.with("pinned", if (n.pinned) "true" else null)
        val stem = fileName.dropLast(MD.length)
        if (f.has("title") || n.title != stem) {
            if (f.scalar("title") != n.title) f = f.with("title", Yaml.quote(n.title))
        }
        return f
    }

    private fun freeName(dir: String, stem: String, ext: String): String {
        var k = 1
        while (true) {
            val p = VaultPath.join(dir, (if (k == 1) stem else "$stem $k") + ext)
            if (fs.stat(p) == null) return p
            k++
        }
    }

    private fun validate(document: NotesDocument) {
        val folders = document.folders
        val notes = document.notes
        val bad = folders.any { it.id.isBlank() || it.name.isBlank() } ||
            folders.distinctBy { it.id }.size != folders.size ||
            notes.any { it.id.isBlank() } ||
            notes.distinctBy { it.id }.size != notes.size
        if (bad) throw NoteStoreException(NoteErrors.SAVE)
        val ids = folders.associateBy { it.id }
        if (notes.any { it.folderId != null && it.folderId !in ids }) throw NoteStoreException(NoteErrors.SAVE)
        for (f in folders) {
            var p = f.parentId
            var steps = 0
            while (p != null) {
                val parent = ids[p] ?: throw NoteStoreException(NoteErrors.SAVE)
                if (parent.id == f.id || ++steps > folders.size) throw NoteStoreException(NoteErrors.SAVE)
                p = parent.parentId
            }
        }
    }

    companion object {
        const val MD = ".md"

        /** Files read per batch: bounds memory while still keeping the parallel reads busy. */
        private const val READ_BATCH = 48
        const val TRASH = ".trash"

        fun isNote(path: String) = path.endsWith(MD, ignoreCase = true) && VaultPath.name(path).length > MD.length

        fun dotExt(ext: String) = if (ext.isEmpty()) "" else ".$ext"

        fun fileStem(title: String): String = if (title.isBlank()) "Untitled" else NoteExport.sanitizeStem(title)

        fun dirName(name: String): String = NoteExport.sanitizeStem(name)

    }
}
