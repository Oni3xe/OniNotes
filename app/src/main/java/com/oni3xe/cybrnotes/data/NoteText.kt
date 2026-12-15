package com.oni3xe.cybrnotes.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One line of body text for the list. Whitespace runs collapse. No note text is written to a log. */
object NoteText {
    const val SNIPPET_MAX = 120

    fun snippet(body: String, max: Int = SNIPPET_MAX): String {
        val flat = body.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= max) return flat
        return flat.take(max).trimEnd()
    }

    fun wordCount(text: String): Int {
        var n = 0
        var inWord = false
        for (ch in text) {
            val word = !ch.isWhitespace()
            if (word && !inWord) n++
            inWord = word
        }
        return n
    }

    fun charCount(text: String): Int = text.length
}

/** List date, `yyyy-MM-dd HH:mm` in [zone]. */
object NoteWhen {
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun format(epochMillis: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(epochMillis).atZone(zone).format(format)
}
