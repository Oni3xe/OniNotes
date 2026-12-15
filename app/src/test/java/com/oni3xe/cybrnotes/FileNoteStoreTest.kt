package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.data.FileNoteStore
import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteErrors
import com.oni3xe.cybrnotes.data.NoteJson
import com.oni3xe.cybrnotes.data.NoteStoreException
import com.oni3xe.cybrnotes.data.NotesDocument
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

class FileNoteStoreTest {
    private val dirs = mutableListOf<Path>()

    @After
    fun cleanup() {
        dirs.forEach { it.toFile().deleteRecursively() }
    }

    @Test
    fun missingFileIsAnEmptyList() {
        val store = FileNoteStore(dir())
        assertEquals(NotesDocument(), store.load())
    }

    @Test
    fun roundTripKeepsOrderAndSpecialText() {
        val folder = dir()
        val store = FileNoteStore(folder)
        val notes = listOf(
            Note("b", "quotes \" and \\ slash", "line\nline\r\n\ttab", 10, 20),
            Note("a", "", "café ☕", 1, 2),
        )
        store.save(NotesDocument(notes = notes))
        assertEquals(notes, store.load().notes)
        val names = folder.list()?.toList().orEmpty()
        assertEquals(listOf("notes.json"), names)
        val json = folder.resolve("notes.json").readText()
        assertFalse(json.contains("\nline"))
        assertTrue(json.contains("\\n"))
    }

    @Test
    fun secondSaveReplacesTheFile() {
        val folder = dir()
        val store = FileNoteStore(folder)
        store.save(NotesDocument(notes = listOf(Note("a", "one", "body", 1, 1))))
        store.save(NotesDocument(notes = listOf(Note("a", "two", "next", 1, 2))))
        assertEquals("two", store.load().notes.single().title)
        assertEquals(listOf("notes.json"), folder.list()?.sorted())
    }

    @Test
    fun duplicateIdIsRejectedAndNotWritten() {
        val folder = dir()
        val store = FileNoteStore(folder)
        val dup = listOf(
            Note("a", "one", "x", 1, 1),
            Note("a", "two", "y", 1, 2),
        )
        try {
            store.save(NotesDocument(notes = dup))
            error("expected failure")
        } catch (e: NoteStoreException) {
            assertEquals(NoteErrors.SAVE, e.message)
        }
        assertEquals(emptyList<String>(), folder.list()?.toList().orEmpty())
    }

    @Test
    fun corruptFileIsRejectedWithoutEchoingContents() {
        val folder = dir()
        val secret = "super-secret-body"
        folder.resolve("notes.json").writeText("{\"v\":1,\"notes\":[{\"body\":\"$secret\"")
        try {
            FileNoteStore(folder).load()
            error("expected failure")
        } catch (e: NoteStoreException) {
            assertEquals(NoteErrors.READ, e.message)
            assertFalse(e.message!!.contains(secret))
        }
    }

    @Test
    fun wrongVersionIsRejected() {
        val folder = dir()
        folder.resolve("notes.json").writeText("{\"v\":3,\"notes\":[]}")
        try {
            FileNoteStore(folder).load()
            error("expected failure")
        } catch (e: NoteStoreException) {
            assertEquals(NoteErrors.READ, e.message)
        }
    }

    @Test
    fun codecRoundTrip() {
        val document = NotesDocument(
            folders = listOf(Folder("f1", "Work", 1, 2)),
            notes = listOf(Note("id", "title", "body", 3, 4, "f1", true)),
        )
        assertEquals(document, NoteJson.decode(NoteJson.encode(document)))
    }

    @Test
    fun v1FileLoadsAsUnfiledAndSavesAsV2() {
        val folder = dir()
        folder.resolve("notes.json").writeText(
            "{\"v\":1,\"notes\":[{\"id\":\"a\",\"title\":\"t\",\"body\":\"b\",\"createdAt\":1,\"updatedAt\":2}]}",
        )
        val store = FileNoteStore(folder)
        val loaded = store.load()
        assertEquals(emptyList<Folder>(), loaded.folders)
        assertEquals(listOf(Note("a", "t", "b", 1, 2, null, false)), loaded.notes)
        store.save(loaded)
        val json = folder.resolve("notes.json").readText()
        assertTrue(json.contains("\"v\":2"))
        assertTrue(json.contains("\"folders\":[]"))
        assertTrue(json.contains("\"pinned\":false"))
        assertEquals(loaded, store.load())
    }

    @Test
    fun foldersRoundTripAndOrphanFolderIdIsClearedOnLoad() {
        val folder = dir()
        val store = FileNoteStore(folder)
        val document = NotesDocument(
            folders = listOf(Folder("work", "Work", 1, 1), Folder("home", "Home", 2, 2)),
            notes = listOf(
                Note("n1", "in work", "body", 1, 3, "work", false),
                Note("n2", "loose", "x", 1, 2, null, true),
            ),
        )
        store.save(document)
        assertEquals(document, store.load())
        val encoded = NoteJson.encode(document)
        val orphan = encoded.replace("\"folderId\":\"work\"", "\"folderId\":\"gone\"")
        folder.resolve("notes.json").writeText(orphan)
        val loaded = store.load()
        assertEquals(null, loaded.notes.first { it.id == "n1" }.folderId)
        assertTrue(loaded.notes.first { it.id == "n2" }.pinned)
    }

    private fun dir(): java.io.File =
        Files.createTempDirectory("cybr-notes").also { dirs.add(it) }.toFile()
}
