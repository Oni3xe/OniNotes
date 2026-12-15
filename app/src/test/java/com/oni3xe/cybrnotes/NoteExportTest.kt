package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteExport
import com.oni3xe.cybrnotes.data.NotesDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class NoteExportTest {
    @Test
    fun sanitizeStripsReservedAndEmptyBecomesUntitled() {
        assertEquals("untitled", NoteExport.sanitizeStem(""))
        assertEquals("untitled", NoteExport.sanitizeStem("  ...  "))
        assertEquals("untitled", NoteExport.sanitizeStem(".."))
        assertEquals("a_b_c", NoteExport.sanitizeStem("a/b\\c"))
        assertEquals("name_x", NoteExport.sanitizeStem("name:x*?\"<>|"))
        assertEquals("hello world", NoteExport.sanitizeStem("  hello   world  "))
        val long = "n".repeat(120)
        assertEquals(80, NoteExport.sanitizeStem(long).length)
    }

    @Test
    fun uniqueNameHandlesCollisionsCaseInsensitively() {
        val used = mutableSetOf<String>()
        assertEquals("Note.txt", NoteExport.uniqueName(used, "Note", "txt"))
        assertEquals("note-2.txt", NoteExport.uniqueName(used, "note", "txt"))
        assertEquals("NOTE-3.txt", NoteExport.uniqueName(used, "NOTE", "txt"))
        val dirs = mutableSetOf<String>()
        assertEquals("Work", NoteExport.uniqueName(dirs, "Work", null))
        assertEquals("work-2", NoteExport.uniqueName(dirs, "work", null))
    }

    @Test
    fun suggestedTxtNameUsesSanitizedTitle() {
        assertEquals("untitled.txt", NoteExport.suggestedTxtName(Note("a", "", "body", 1, 1)))
        assertEquals("Meeting_notes.txt", NoteExport.suggestedTxtName(Note("a", "Meeting/notes", "x", 1, 1)))
    }

    @Test
    fun writeTxtWritesTheBodyOnly() {
        val out = ByteArrayOutputStream()
        NoteExport.writeTxt(Note("a", "Title", "hello\nworld", 1, 1), out)
        assertEquals("hello\nworld", out.toString(Charsets.UTF_8))
    }

    @Test
    fun zipPreservesFolderDirectoriesAndRootNotes() {
        val document = NotesDocument(
            folders = listOf(Folder("w", "Work", 1, 1), Folder("h", "Home", 2, 2), Folder("e", "Empty", 3, 3)),
            notes = listOf(
                Note("1", "Alpha", "in work", 1, 3, "w", false),
                Note("2", "Root", "loose", 1, 2, null, false),
                Note("3", "Beta", "also work", 1, 1, "w", false),
            ),
        )
        val entries = zipMap(document)
        assertTrue(entries.keys.containsAll(listOf("Work/", "Home/", "Empty/")))
        assertEquals("in work", entries["Work/Alpha.txt"]?.decodeToString())
        assertEquals("also work", entries["Work/Beta.txt"]?.decodeToString())
        assertEquals("loose", entries["Root.txt"]?.decodeToString())
        assertEquals(ByteArray(0).toList(), entries["Empty/"]?.toList())
        assertEquals(ByteArray(0).toList(), entries["Home/"]?.toList())
    }

    @Test
    fun zipCollisionsAndUnsafeNamesAreDisambiguated() {
        val document = NotesDocument(
            folders = listOf(Folder("a", "Work", 1, 1), Folder("b", "Work", 2, 2), Folder("c", "Work/foo", 3, 3)),
            notes = listOf(
                Note("1", "Same", "one", 1, 1, "a", false),
                Note("2", "Same", "two", 1, 2, "a", false),
                Note("3", "../secret", "nope", 1, 3, null, false),
                Note("4", "", "blank", 1, 4, null, false),
            ),
        )
        val entries = zipMap(document)
        assertTrue(entries.containsKey("Work/"))
        assertTrue(entries.containsKey("Work-2/"))
        assertTrue(entries.containsKey("Work_foo/"))
        assertTrue(entries.containsKey("Work/Same.txt"))
        assertTrue(entries.containsKey("Work/Same-2.txt"))
        assertEquals("one", entries["Work/Same.txt"]?.decodeToString())
        assertEquals("two", entries["Work/Same-2.txt"]?.decodeToString())
        assertEquals("nope", entries["secret.txt"]?.decodeToString())
        assertFalse(entries.keys.any { ".." in it || it.startsWith("/") })
        assertFalsePathEscape(entries.keys)
        assertEquals("blank", entries["untitled.txt"]?.decodeToString())
    }

    @Test
    fun writeZipRoundTripsPlanBytes() {
        val document = NotesDocument(
            folders = listOf(Folder("f", "Docs", 1, 1)),
            notes = listOf(Note("n", "Readme", "text", 1, 1, "f", false)),
        )
        val out = ByteArrayOutputStream()
        NoteExport.writeZip(document, out)
        val entries = readZip(out.toByteArray())
        assertEquals(setOf("Docs/", "Docs/Readme.txt"), entries.keys)
        assertEquals("text", entries["Docs/Readme.txt"]?.decodeToString())
    }

    private fun zipMap(document: NotesDocument): Map<String, ByteArray> {
        val out = ByteArrayOutputStream()
        NoteExport.writeZip(document, out)
        return readZip(out.toByteArray())
    }

    private fun readZip(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                out[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        return out
    }

    private fun assertFalsePathEscape(paths: Set<String>) {
        for (path in paths) {
            val parts = path.split('/').filter { it.isNotEmpty() }
            assertTrue(parts.none { it == ".." || it == "." })
            assertTrue(!path.startsWith("/"))
        }
    }
}
