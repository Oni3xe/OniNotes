package com.oni3xe.cybrnotes.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * One JSON file in a directory the app owns (`context.filesDir/notes`).
 *
 * A file store, not Room: folders and notes are one document, with no migration beyond reading
 * v1 files as unfiled, unpinned notes. Callers can test it on the JVM against a temp directory.
 * The write is a temp file in the same directory, an fsync, then an atomic replace, so a crash
 * keeps the previous document. Backup is off for the whole file domain; this class does not log
 * note text.
 */
class FileNoteStore(private val directory: File) : NoteRepository {
    private val file = File(directory, FILE_NAME)

    override fun load(): NotesDocument {
        if (!file.exists()) return NotesDocument()
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (_: IOException) {
            throw NoteStoreException(NoteErrors.READ)
        }
        if (text.isEmpty()) throw NoteStoreException(NoteErrors.READ)
        val document = try {
            NoteJson.decode(text)
        } catch (e: NoteStoreException) {
            throw e
        } catch (_: RuntimeException) {
            throw NoteStoreException(NoteErrors.READ)
        }
        validate(document, NoteErrors.READ)
        return document
    }

    override fun save(document: NotesDocument) {
        validate(document, NoteErrors.SAVE)
        try {
            if (!directory.exists() && !directory.mkdirs()) throw NoteStoreException(NoteErrors.SAVE)
            val tmp = File(directory, "$FILE_NAME.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(NoteJson.encode(document).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (e: NoteStoreException) {
            throw e
        } catch (_: Exception) {
            throw NoteStoreException(NoteErrors.SAVE)
        }
    }

    private fun validate(document: NotesDocument, error: String) {
        val folders = document.folders
        val notes = document.notes
        if (folders.any { it.id.isBlank() } || folders.distinctBy { it.id }.size != folders.size) {
            throw NoteStoreException(error)
        }
        if (folders.any { it.name.isBlank() }) {
            throw NoteStoreException(error)
        }
        if (notes.any { it.id.isBlank() } || notes.distinctBy { it.id }.size != notes.size) {
            throw NoteStoreException(error)
        }
        val ids = folders.map { it.id }.toSet()
        if (notes.any { it.folderId != null && it.folderId !in ids }) {
            throw NoteStoreException(error)
        }
    }

    private companion object {
        const val FILE_NAME = "notes.json"
    }
}
