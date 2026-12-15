package com.oni3xe.cybrnotes.data

import java.text.Normalizer
import java.util.Locale

/**
 * Substring search over the title and the body. Case-insensitive, and accent-insensitive for marks
 * that Unicode NFD splits off the base letter (é matches e). Sharp s (ß) is not expanded to ss.
 */
object NoteSearch {
    private val marks = Regex("\\p{M}+")
    private val space = Regex("\\s+")

    fun matches(note: Note, query: String): Boolean {
        val needle = fold(query)
        if (needle.isEmpty()) return true
        return fold(note.title).contains(needle) || fold(note.body).contains(needle)
    }

    fun fold(raw: String): String {
        val stripped = Normalizer.normalize(raw, Normalizer.Form.NFD).replace(marks, "")
        return stripped.lowercase(Locale.ROOT).replace(space, " ").trim()
    }
}
