package com.oni3xe.cybrnotes.vault

import com.oni3xe.cybrnotes.boards.BoardStore
import com.oni3xe.cybrnotes.boards.CanvasDoc
import com.oni3xe.cybrnotes.boards.NoteRefs
import com.oni3xe.cybrnotes.data.FileNoteStore
import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.NotesDocument
import java.io.File

/**
 * One-time copy of the pre-vault data (`filesDir/notes`: notes.json, Boards/, attachments/) into
 * the vault. notes.json is only read: it stays where it was as the backup. Safe to run again
 * (after a crash, or if the marker is lost): a note whose id is already in the vault is skipped,
 * a board or attachment already there with the same bytes is skipped, and a different board with
 * the same name is written as "<name> 2". Nothing in the vault is overwritten or deleted.
 */
object VaultMigration {
    const val MARKER = "vault-migrated"

    data class Result(val notes: Int, val skipped: Int, val boards: Int, val attachments: Int)

    /** Counts for the first-launch prompt: (notes, boards) in the old data. */
    fun legacyCounts(legacyDir: File): Pair<Int, Int> {
        val notes = runCatching { if (File(legacyDir, "notes.json").isFile) FileNoteStore(legacyDir).load().notes.size else 0 }.getOrDefault(0)
        val boards = File(legacyDir, BoardStore.BOARDS_DIR).listFiles { f -> f.name.endsWith(BoardStore.EXT) }?.size ?: 0
        return notes to boards
    }

    fun needed(legacyDir: File, metaDir: File): Boolean =
        !File(metaDir, MARKER).exists() && (File(legacyDir, "notes.json").isFile || File(legacyDir, BoardStore.BOARDS_DIR).isDirectory)

    fun markDone(metaDir: File) {
        metaDir.mkdirs()
        File(metaDir, MARKER).writeText("1")
    }

    /** Throws when the old notes cannot be read (nothing is marked done, so it runs again next time). */
    fun run(legacyDir: File, store: VaultNoteStore): Result {
        val fs = store.fs
        val legacy = if (File(legacyDir, "notes.json").isFile) FileNoteStore(legacyDir).load() else NotesDocument()
        val current = store.load()
        val rootFolders = current.folders.filter { it.parentId == null }
        val folders = current.folders.toMutableList()
        val folderMap = HashMap<String, String>()
        for (f in legacy.folders) {
            val dir = VaultNoteStore.dirName(f.name)
            val match = rootFolders.firstOrNull { it.name.equals(dir, ignoreCase = true) } ?: folders.firstOrNull { it.id == f.id }
            if (match != null) {
                folderMap[f.id] = match.id
            } else {
                folders += Folder(f.id, f.name, f.createdAt, f.updatedAt, null)
                folderMap[f.id] = f.id
            }
        }
        val have = current.notes.map { it.id }.toSet()
        val add = legacy.notes.filter { it.id !in have }.map { it.copy(folderId = it.folderId?.let(folderMap::get)) }
        if (add.isNotEmpty() || folders.size != current.folders.size) store.save(NotesDocument(folders, current.notes + add))
        val paths = store.notePaths()

        var boards = 0
        File(legacyDir, BoardStore.BOARDS_DIR).listFiles { f -> f.isFile && f.name.endsWith(BoardStore.EXT) }.orEmpty().sortedBy { it.name }.forEach { f ->
            val raw = f.readBytes()
            // Note cards point at the note's real .md path in the vault.
            val bytes = runCatching { CanvasDoc.decode(raw.toString(Charsets.UTF_8)) }.getOrNull()
                ?.let { doc -> NoteRefs.retarget(doc, paths)?.encode()?.toByteArray(Charsets.UTF_8) } ?: raw
            if (copyOnce(fs, BoardStore.BOARDS_DIR, f.name.removeSuffix(BoardStore.EXT), BoardStore.EXT, bytes, raw)) boards++
        }
        var files = 0
        File(legacyDir, BoardStore.ATTACH_DIR).listFiles { f -> f.isFile }.orEmpty().forEach { f ->
            val rel = VaultPath.join(BoardStore.ATTACH_DIR, f.name)
            if (fs.stat(rel) == null) {
                fs.write(rel, f.readBytes())
                files++
            }
        }
        return Result(add.size, legacy.notes.size - add.size, boards, files)
    }

    /** Writes [bytes] as `<dir>/<stem>[ n]<ext>` unless a file there already holds [bytes] (or [alt]). */
    private fun copyOnce(fs: VaultFs, dir: String, stem: String, ext: String, bytes: ByteArray, alt: ByteArray): Boolean {
        var k = 1
        while (true) {
            val p = VaultPath.join(dir, (if (k == 1) stem else "$stem $k") + ext)
            val existing = fs.read(p)
            if (existing == null) {
                fs.write(p, bytes)
                return true
            }
            if (existing.contentEquals(bytes) || existing.contentEquals(alt)) return false
            k++
        }
    }
}
