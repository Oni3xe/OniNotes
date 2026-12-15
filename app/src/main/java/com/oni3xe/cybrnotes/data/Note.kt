package com.oni3xe.cybrnotes.data

/**
 * One file in the vault (a note is a `.md` file; any other file is listed and shown as raw text).
 * Times are epoch milliseconds. [ext] is the lowercase extension without the dot ("" for none);
 * [binary] is a file that cannot be shown as text (its [body] is empty and it cannot be edited);
 * [crlf] means the file uses CRLF line endings (the body is held with LF and written back with CRLF).
 */
data class Note(
    val id: String,
    val title: String,
    val body: String,
    val createdAt: Long,
    val updatedAt: Long,
    val folderId: String? = null,
    val pinned: Boolean = false,
    val ext: String = "md",
    val binary: Boolean = false,
    val crlf: Boolean = false,
    /** File size in bytes when read from the vault (0 when unknown). */
    val size: Long = 0L,
    /** Why a [binary] file has no preview (binary, not UTF-8, too large). */
    val reason: String? = null,
) {
    val isMarkdown: Boolean get() = ext == "md"

    /** File name as shown in the tree: the title, plus the extension for anything but `.md`. */
    val displayName: String get() = if (isMarkdown || ext.isEmpty()) title else "$title.$ext"
}

/**
 * A folder (a directory in the vault). Notes with a null [Note.folderId] are at the vault root;
 * [parentId] null is a top-level folder.
 */
data class Folder(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val parentId: String? = null,
)

/** The on-disk document: folders and notes together. */
data class NotesDocument(
    val folders: List<Folder> = emptyList(),
    val notes: List<Note> = emptyList(),
)

enum class NoteSort { EDITED, CREATED, TITLE }

sealed class FolderFilter {
    data object All : FolderFilter()
    data object Unfiled : FolderFilter()
    data class Id(val id: String) : FolderFilter()
}

/** Fixed messages. They never include a title, a body, or a path. */
object NoteErrors {
    const val READ = "COULD NOT READ NOTES"
    const val SAVE = "COULD NOT SAVE NOTES"
    const val EXPORT = "COULD NOT EXPORT NOTES"
    const val FOLDER_NAME = "FOLDER NAME REQUIRED"
    const val CONFLICT = "CHANGED OUTSIDE THE APP. YOUR EDIT WAS SAVED AS A CONFLICT COPY"
    const val VAULT = "VAULT FOLDER NOT AVAILABLE"
}

open class NoteStoreException(message: String) : RuntimeException(message)

/** The file changed on disk since it was read; the app's version went to a separate copy. */
class NoteConflictException : NoteStoreException(NoteErrors.CONFLICT)

fun matchesFolder(note: Note, filter: FolderFilter): Boolean =
    when (filter) {
        FolderFilter.All -> true
        FolderFilter.Unfiled -> note.folderId == null
        is FolderFilter.Id -> note.folderId == filter.id
    }

fun sortedFolders(folders: List<Folder>): List<Folder> =
    folders.sortedWith(compareBy<Folder, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })

/**
 * Pinned notes first, then the active [sort]. Equal keys fall back so the order is stable.
 */
fun sortedNotes(notes: List<Note>, sort: NoteSort = NoteSort.EDITED): List<Note> {
    val byId = compareBy<Note> { it.id }
    val rest = when (sort) {
        NoteSort.EDITED ->
            compareByDescending<Note> { it.updatedAt }.thenByDescending { it.createdAt }.then(byId)
        NoteSort.CREATED ->
            compareByDescending<Note> { it.createdAt }.thenByDescending { it.updatedAt }.then(byId)
        NoteSort.TITLE ->
            compareBy<Note, String>(String.CASE_INSENSITIVE_ORDER) { it.title.ifBlank { "UNTITLED" } }.then(byId)
    }
    return notes.sortedWith(compareByDescending<Note> { it.pinned }.then(rest))
}
