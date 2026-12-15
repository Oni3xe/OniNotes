package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteSearch
import com.oni3xe.cybrnotes.data.NoteText
import com.oni3xe.cybrnotes.data.NoteWhen
import com.oni3xe.cybrnotes.data.NoteSort
import com.oni3xe.cybrnotes.data.sortedNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class NoteSearchTest {
    @Test
    fun emptyQueryMatchesEverything() {
        val note = Note("a", "Title", "Body", 1, 1)
        assertTrue(NoteSearch.matches(note, ""))
        assertTrue(NoteSearch.matches(note, "   "))
    }

    @Test
    fun matchesTitleOrBodyIgnoringCase() {
        val note = Note("a", "Alpha Launch", "second line", 1, 1)
        assertTrue(NoteSearch.matches(note, "ALPHA"))
        assertTrue(NoteSearch.matches(note, "second"))
        assertFalse(NoteSearch.matches(note, "missing"))
    }

    @Test
    fun accentInsensitiveEitherWay() {
        val composed = Note("a", "Café", "résumé", 1, 1)
        assertTrue(NoteSearch.matches(composed, "cafe"))
        assertTrue(NoteSearch.matches(composed, "RESUME"))
        val combining = Note("b", "Cafe\u0301", "naive", 1, 1)
        assertTrue(NoteSearch.matches(combining, "café"))
        val plain = Note("c", "naive", "body", 1, 1)
        assertTrue(NoteSearch.matches(plain, "naïve"))
    }

    @Test
    fun whitespaceRunsCollapse() {
        val note = Note("a", "hello   world", "x", 1, 1)
        assertTrue(NoteSearch.matches(note, "hello world"))
        assertTrue(NoteSearch.matches(note, "  HELLO   WORLD  "))
    }

    @Test
    fun sharpSIsNotExpanded() {
        val note = Note("a", "straße", "body", 1, 1)
        assertTrue(NoteSearch.matches(note, "STRASSE").not())
        assertTrue(NoteSearch.matches(note, "straße"))
    }

    @Test
    fun snippetCollapsesAndCaps() {
        assertEquals("a b c", NoteText.snippet("a\n\n b\tc"))
        assertEquals("", NoteText.snippet("  \n"))
        val long = "word ".repeat(40)
        val snippet = NoteText.snippet(long)
        assertTrue(snippet.length <= NoteText.SNIPPET_MAX)
        assertFalse(snippet.contains('\n'))
    }

    @Test
    fun newestEditIsFirst() {
        val older = Note("b", "B", "", 1, 10)
        val newer = Note("a", "A", "", 1, 20)
        val laterCreate = Note("c", "C", "", 50, 20)
        val sameStampEarlierId = Note("d", "D", "", 40, 20)
        val sameStampLaterId = Note("e", "E", "", 50, 20)
        assertEquals(
            listOf("c", "e", "d", "a", "b"),
            sortedNotes(listOf(older, newer, sameStampLaterId, sameStampEarlierId, laterCreate)).map { it.id },
        )
    }

    @Test
    fun dateFormatUsesTheZone() {
        val millis = LocalDateTime.of(2026, 1, 2, 3, 4).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals("2026-01-02 03:04", NoteWhen.format(millis, ZoneOffset.UTC))
    }

    @Test
    fun wordAndCharCounts() {
        assertEquals(0, NoteText.wordCount(""))
        assertEquals(0, NoteText.wordCount("   \n\t"))
        assertEquals(2, NoteText.wordCount("hello   world"))
        assertEquals(3, NoteText.wordCount("one\ntwo three"))
        assertEquals(5, NoteText.charCount("hello"))
        assertEquals(0, NoteText.charCount(""))
    }

    @Test
    fun pinnedNotesStayFirstWhenSorting() {
        val older = Note("b", "B", "", 1, 10)
        val pinned = Note("z", "A late", "", 1, 5, pinned = true)
        val newer = Note("a", "A", "", 1, 20)
        assertEquals(
            listOf("z", "a", "b"),
            sortedNotes(listOf(older, pinned, newer), NoteSort.EDITED).map { it.id },
        )
        assertEquals(
            listOf("z", "a", "b"),
            sortedNotes(listOf(older, pinned, newer), NoteSort.TITLE).map { it.id },
        )
    }

}
