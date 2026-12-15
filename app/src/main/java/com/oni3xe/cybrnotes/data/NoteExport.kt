package com.oni3xe.cybrnotes.data

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One zip path and its bytes. Directory entries have a trailing slash and empty content. */
data class ZipItem(
    val path: String,
    val content: ByteArray,
    val directory: Boolean,
)

/**
 * SAF export helpers. Filename sanitization and zip layout are pure JVM, so tests do not need Android.
 * Individual notes are `.txt`. Folder names become directories; unfiled notes sit at the zip root.
 */
object NoteExport {
    private const val MAX_STEM = 80
    private val reserved = Regex("[\\\\/:*?\"<>|\\x00-\\x1F]")

    fun sanitizeStem(raw: String): String {
        val cleaned = reserved.replace(raw, "_")
            .replace(Regex("_+"), "_")
            .replace(Regex(" +"), " ")
            .trim()
            .trim('.', '_')
        val cut = if (cleaned.length > MAX_STEM) cleaned.take(MAX_STEM).trimEnd().trimEnd('.', '_') else cleaned
        return if (cut.isEmpty() || cut == "." || cut == "..") "untitled" else cut
    }

    fun uniqueName(used: MutableSet<String>, stem: String, ext: String?): String {
        val suffix = if (ext.isNullOrEmpty()) "" else ".$ext"
        var n = 1
        while (true) {
            val candidate = if (n == 1) stem + suffix else "$stem-$n$suffix"
            val key = candidate.lowercase()
            if (key !in used) {
                used.add(key)
                return candidate
            }
            n++
        }
    }

    fun suggestedZipName(): String = "cybr-notes.zip"

    fun suggestedTxtName(title: String): String = "${sanitizeStem(title.ifBlank { "untitled" })}.txt"

    fun suggestedTxtName(note: Note): String = suggestedTxtName(note.title)

    fun writeTxt(note: Note, out: OutputStream) {
        out.write(note.body.toByteArray(Charsets.UTF_8))
    }

    fun plan(document: NotesDocument): List<ZipItem> {
        val usedDirs = mutableSetOf<String>()
        val dirForId = LinkedHashMap<String, String>()
        for (folder in sortedFolders(document.folders)) {
            dirForId[folder.id] = uniqueName(usedDirs, sanitizeStem(folder.name), ext = null)
        }
        val items = ArrayList<ZipItem>(dirForId.size + document.notes.size)
        for (name in dirForId.values) {
            items += ZipItem("$name/", ByteArray(0), directory = true)
        }
        val usedByDir = HashMap<String, MutableSet<String>>()
        // Binary files have no text to export; other text files keep their own extension.
        val notes = document.notes.filter { !it.binary }.sortedWith(
            compareBy<Note> { it.folderId ?: "" }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { "untitled" } }
                .thenBy { it.id },
        )
        for (note in notes) {
            val dir = note.folderId?.let { dirForId[it] }.orEmpty()
            val used = usedByDir.getOrPut(dir) { mutableSetOf() }
            val file = uniqueName(used, sanitizeStem(note.title.ifBlank { "untitled" }), if (note.isMarkdown || note.ext.isEmpty()) "txt" else note.ext)
            val path = if (dir.isEmpty()) file else "$dir/$file"
            items += ZipItem(path, note.body.toByteArray(Charsets.UTF_8), directory = false)
        }
        return items
    }

    fun writeZip(document: NotesDocument, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            for (item in plan(document)) {
                zip.putNextEntry(ZipEntry(item.path))
                if (!item.directory) zip.write(item.content)
                zip.closeEntry()
            }
        }
    }
}
