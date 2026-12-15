package com.oni3xe.cybrnotes.boards

import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteExport
import com.oni3xe.cybrnotes.data.NotesDocument
import com.oni3xe.cybrnotes.vault.JavaVaultFs
import com.oni3xe.cybrnotes.vault.VaultFs
import com.oni3xe.cybrnotes.vault.VaultPath
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** App-wide board view options, `boards-settings.json` in the app-private meta folder. */
data class BoardSettings(val snap: Boolean = true, val minimap: Boolean = true)

/** One board file in the list. [cards] is -1 when the file cannot be read. */
data class BoardInfo(val name: String, val cards: Int, val arrows: Int, val updatedAt: Long)

class BoardStoreException(message: String) : RuntimeException(message)

/**
 * Boards live in the vault: `Boards/<name>.canvas` (JSON Canvas 1.0) and
 * `attachments/<uuid>.<ext>` for picked images, both vault-relative so the folder opens in
 * Obsidian as is. App-only state (the seeded marker and view settings) is kept in [metaDir], an
 * app-private folder, so it never syncs into the vault.
 */
class BoardStore(val fs: VaultFs, private val metaDir: File) {
    /** A store on a plain directory with its meta folder inside it (JVM tests, pre-vault data). */
    constructor(vaultRoot: File) : this(JavaVaultFs(vaultRoot), File(vaultRoot, ".oninotes"))

    /** JVM-test stores only ([JavaVaultFs]). */
    val vaultRoot: File get() = (fs as JavaVaultFs).root
    val boardsDir: File get() = File(vaultRoot, BOARDS_DIR)

    private val marker = File(metaDir, "boards-seeded")
    private val settingsFile = File(metaDir, "boards-settings.json")

    fun loadSettings(): BoardSettings {
        if (!settingsFile.isFile) return BoardSettings()
        val obj = runCatching { Json.parse(settingsFile.readText(Charsets.UTF_8)) as? Json.Obj }.getOrNull() ?: return BoardSettings()
        return BoardSettings(
            snap = (obj["snap"] as? Json.Bool)?.value ?: true,
            minimap = (obj["minimap"] as? Json.Bool)?.value ?: true,
        )
    }

    fun saveSettings(settings: BoardSettings) {
        val obj = Json.Obj(linkedMapOf("snap" to Json.Bool(settings.snap), "minimap" to Json.Bool(settings.minimap)))
        writePrivate(settingsFile, (obj.write() + "\n").toByteArray(Charsets.UTF_8))
    }

    fun list(): List<BoardInfo> {
        val files = try {
            fs.list(BOARDS_DIR).filter { !it.dir && it.name.endsWith(EXT) && !VaultPath.hidden(it.name) }
        } catch (_: Exception) {
            emptyList()
        }
        return files.map { f ->
            val doc = runCatching { CanvasDoc.decode(fs.read(f.path)!!.toString(Charsets.UTF_8)) }.getOrNull()
            BoardInfo(
                name = f.name.removeSuffix(EXT),
                cards = doc?.nodes?.count { it.rendered } ?: -1,
                arrows = doc?.drawnEdges()?.size ?: 0,
                updatedAt = f.modified,
            )
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    fun exists(name: String) = runCatching { fs.stat(pathFor(name)) != null }.getOrDefault(false)

    fun load(name: String): CanvasDoc {
        val bytes = try { fs.read(pathFor(name)) } catch (_: Exception) { null } ?: throw BoardStoreException(READ)
        return try {
            CanvasDoc.decode(bytes.toString(Charsets.UTF_8))
        } catch (_: Exception) {
            throw BoardStoreException(READ)
        }
    }

    fun save(name: String, doc: CanvasDoc) = write(pathFor(name), doc.encode().toByteArray(Charsets.UTF_8))

    /** Creates an empty board; returns its file-safe, unique name. */
    fun create(rawName: String, doc: CanvasDoc = CanvasDoc()): String {
        val name = uniqueName(rawName, except = null)
        save(name, doc)
        return name
    }

    fun rename(old: String, rawName: String): String {
        val name = uniqueName(rawName, except = old)
        if (name == old) return old
        try {
            fs.move(pathFor(old), pathFor(name))
        } catch (_: Exception) {
            throw BoardStoreException(SAVE)
        }
        return name
    }

    fun delete(name: String) {
        try {
            fs.delete(pathFor(name))
        } catch (_: Exception) {
            throw BoardStoreException(SAVE)
        }
    }

    /** Copies picked image bytes into `attachments/`; returns the vault-relative path. */
    fun importImage(input: InputStream, ext: String): String {
        val safeExt = ext.lowercase().filter { it.isLetterOrDigit() }.take(5).ifEmpty { "jpg" }
        val rel = "$ATTACH_DIR/${UUID.randomUUID()}.$safeExt"
        val bytes = input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_IMAGE_BYTES) throw BoardStoreException(IMAGE)
            }
            out.toByteArray()
        }
        write(rel, bytes)
        return rel
    }

    /** Writes [bytes] to the vault-relative [rel] unless it exists; returns [rel]. */
    fun ensureAttachment(rel: String, bytes: () -> ByteArray?): String? {
        if (runCatching { fs.stat(rel) != null }.getOrDefault(false)) return rel
        val data = bytes() ?: return null
        write(rel, data)
        return rel
    }

    /** Bytes of a vault-relative file (an image card), or null when it is missing. */
    fun readFile(rel: String): ByteArray? = runCatching { fs.read(rel) }.getOrNull()

    /** Every `.canvas` under `Boards/` (name -> doc); unreadable files are skipped. */
    fun loadAll(): Map<String, CanvasDoc> = list().filter { it.cards >= 0 }.mapNotNull { b ->
        runCatching { b.name to load(b.name) }.getOrNull()
    }.toMap()

    fun isSeeded(): Boolean = marker.exists()

    fun markSeeded() {
        if (!marker.exists()) writePrivate(marker, "1".toByteArray())
    }

    private fun pathFor(name: String) = "$BOARDS_DIR/$name$EXT"

    private fun uniqueName(raw: String, except: String?): String {
        val stem = NoteExport.sanitizeStem(raw.ifBlank { "Board" })
        val used = runCatching { fs.list(BOARDS_DIR) }.getOrDefault(emptyList())
            .map { it.name.removeSuffix(EXT).lowercase() }
            .filter { it != except?.lowercase() }
            .toMutableSet()
        return NoteExport.uniqueName(used, stem, ext = null)
    }

    private fun write(rel: String, bytes: ByteArray) {
        try {
            fs.write(rel, bytes)
        } catch (_: Exception) {
            throw BoardStoreException(SAVE)
        }
    }

    private fun writePrivate(target: File, bytes: ByteArray) {
        try {
            val dir = target.parentFile ?: throw BoardStoreException(SAVE)
            if (!dir.exists() && !dir.mkdirs()) throw BoardStoreException(SAVE)
            val tmp = File(dir, target.name + ".tmp")
            FileOutputStream(tmp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: BoardStoreException) {
            throw e
        } catch (_: Exception) {
            throw BoardStoreException(SAVE)
        }
    }

    companion object {
        const val EXT = ".canvas"
        const val BOARDS_DIR = "Boards"
        const val ATTACH_DIR = "attachments"
        const val READ = "COULD NOT READ BOARD"
        const val SAVE = "COULD NOT SAVE BOARD"
        const val IMAGE = "IMAGE TOO LARGE (25 MB MAX)"
        const val MAX_IMAGE_BYTES = 25 * 1024 * 1024
    }
}

/**
 * Vault-relative `.md` paths for notes, the same folder/title layout and sanitizing as the zip
 * export (folder directories, unfiled notes at the root), with the Obsidian `.md` extension.
 */
object NotePaths {
    fun of(document: NotesDocument): Map<String, String> {
        val usedDirs = mutableSetOf<String>()
        val dirForId = HashMap<String, String>()
        for (folder in com.oni3xe.cybrnotes.data.sortedFolders(document.folders)) dirForId[folder.id] = NoteExport.uniqueName(usedDirs, NoteExport.sanitizeStem(folder.name), null)
        val usedByDir = HashMap<String, MutableSet<String>>()
        val out = LinkedHashMap<String, String>()
        val notes = document.notes.sortedWith(
            compareBy<Note> { it.folderId ?: "" }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { "untitled" } }
                .thenBy { it.id },
        )
        for (note in notes) {
            val dir = note.folderId?.let { dirForId[it] }.orEmpty()
            val used = usedByDir.getOrPut(dir) { mutableSetOf() }
            val file = NoteExport.uniqueName(used, NoteExport.sanitizeStem(note.title.ifBlank { "untitled" }), "md")
            out[note.id] = if (dir.isEmpty()) file else "$dir/$file"
        }
        return out
    }
}

/** How board note cards find their note: the OniNotes note id first, then the vault-relative path. */
object NoteRefs {
    fun resolve(node: CanvasNode, notes: List<Note>, paths: Map<String, String>): Note? {
        node.noteId?.let { id -> notes.firstOrNull { it.id == id }?.let { return it } }
        val file = node.file ?: return null
        val id = paths.entries.firstOrNull { it.value == file }?.key ?: return null
        return notes.firstOrNull { it.id == id }
    }

    /** [doc] with note-card paths pointed at where their note now lives; null when nothing changed. */
    fun retarget(doc: CanvasDoc, paths: Map<String, String>): CanvasDoc? {
        var changed = false
        val nodes = doc.nodes.map { n ->
            val path = n.noteId?.let { paths[it] }
            if (n.kind == CardKind.NOTE && path != null && path != n.file) {
                changed = true
                n.withFile(path)
            } else {
                n
            }
        }
        return if (changed) doc.copy(nodes = nodes) else null
    }
}

/** Which vault files are boards: `Boards/<name>.canvas` directly in the boards folder. */
object BoardPaths {
    fun boardName(path: String): String? {
        val prefix = BoardStore.BOARDS_DIR + "/"
        if (!path.startsWith(prefix) || !path.endsWith(BoardStore.EXT)) return null
        val name = path.removePrefix(prefix).removeSuffix(BoardStore.EXT)
        return name.takeIf { it.isNotEmpty() && '/' !in it && !it.startsWith(".") }
    }
}
