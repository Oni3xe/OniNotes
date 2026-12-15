package com.oni3xe.cybrnotes.data

/**
 * Versioned document for [FileNoteStore]. The codec throws [NoteStoreException] with [NoteErrors.READ]
 * and never copies input into the message, so a bad file cannot surface note text.
 *
 * v1 is a notes array only. v2 adds folders, and each note may carry folderId and pinned.
 * A v1 file still loads; saves are always v2.
 */
internal object NoteJson {
    private const val VERSION_V1 = 1L
    private const val VERSION = 2L

    fun encode(document: NotesDocument): String {
        val sb = StringBuilder()
        sb.append("{\"v\":").append(VERSION).append(",\"folders\":[")
        document.folders.forEachIndexed { index, folder ->
            if (index > 0) sb.append(',')
            sb.append("{\"id\":")
            string(sb, folder.id)
            sb.append(",\"name\":")
            string(sb, folder.name)
            sb.append(",\"createdAt\":").append(folder.createdAt)
            sb.append(",\"updatedAt\":").append(folder.updatedAt)
            sb.append('}')
        }
        sb.append("],\"notes\":[")
        document.notes.forEachIndexed { index, note ->
            if (index > 0) sb.append(',')
            sb.append("{\"id\":")
            string(sb, note.id)
            sb.append(",\"title\":")
            string(sb, note.title)
            sb.append(",\"body\":")
            string(sb, note.body)
            sb.append(",\"createdAt\":").append(note.createdAt)
            sb.append(",\"updatedAt\":").append(note.updatedAt)
            sb.append(",\"folderId\":")
            val folderId = note.folderId
            if (folderId == null) sb.append("null") else string(sb, folderId)
            sb.append(",\"pinned\":").append(if (note.pinned) "true" else "false")
            sb.append('}')
        }
        sb.append("]}")
        return sb.toString()
    }

    fun decode(text: String): NotesDocument {
        val p = Parser(text)
        return p.parseDocument()
    }

    private fun string(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun parseDocument(): NotesDocument {
            skip()
            expect('{')
            var version: Long? = null
            var notes: List<Note>? = null
            var folders: List<Folder>? = null
            val seen = HashSet<String>()
            var first = true
            while (true) {
                skip()
                if (peek() == '}') {
                    i++
                    break
                }
                if (!first) expect(',') else first = false
                val key = parseString()
                if (!seen.add(key)) fail()
                skip()
                expect(':')
                skip()
                when (key) {
                    "v" -> version = parseLong()
                    "notes" -> notes = parseNotes()
                    "folders" -> folders = parseFolders()
                    else -> fail()
                }
            }
            skip()
            if (i != s.length || notes == null) fail()
            return when (version) {
                VERSION_V1 -> {
                    if (folders != null) fail()
                    NotesDocument(emptyList(), notes)
                }
                VERSION -> {
                    if (folders == null) fail()
                    if (folders.any { it.id.isBlank() } || folders.distinctBy { it.id }.size != folders.size) fail()
                    val ids = folders.map { it.id }.toSet()
                    val cleaned = notes.map { note ->
                        if (note.folderId != null && note.folderId !in ids) note.copy(folderId = null) else note
                    }
                    NotesDocument(folders, cleaned)
                }
                else -> fail()
            }
        }

        private fun parseNotes(): List<Note> {
            expect('[')
            val out = ArrayList<Note>()
            var first = true
            while (true) {
                skip()
                if (peek() == ']') {
                    i++
                    return out
                }
                if (!first) expect(',') else first = false
                out += parseNote()
            }
        }

        private fun parseFolders(): List<Folder> {
            expect('[')
            val out = ArrayList<Folder>()
            var first = true
            while (true) {
                skip()
                if (peek() == ']') {
                    i++
                    return out
                }
                if (!first) expect(',') else first = false
                out += parseFolder()
            }
        }

        private fun parseFolder(): Folder {
            expect('{')
            var id: String? = null
            var name: String? = null
            var createdAt: Long? = null
            var updatedAt: Long? = null
            val seen = HashSet<String>()
            var first = true
            while (true) {
                skip()
                if (peek() == '}') {
                    i++
                    break
                }
                if (!first) expect(',') else first = false
                val key = parseString()
                if (!seen.add(key)) fail()
                skip()
                expect(':')
                skip()
                when (key) {
                    "id" -> id = parseString()
                    "name" -> name = parseString()
                    "createdAt" -> createdAt = parseLong()
                    "updatedAt" -> updatedAt = parseLong()
                    else -> fail()
                }
            }
            if (id == null || name == null || createdAt == null || updatedAt == null) fail()
            return Folder(id, name, createdAt, updatedAt)
        }

        private fun parseNote(): Note {
            expect('{')
            var id: String? = null
            var title: String? = null
            var body: String? = null
            var createdAt: Long? = null
            var updatedAt: Long? = null
            var folderId: String? = null
            var folderIdSeen = false
            var pinned = false
            val seen = HashSet<String>()
            var first = true
            while (true) {
                skip()
                if (peek() == '}') {
                    i++
                    break
                }
                if (!first) expect(',') else first = false
                val key = parseString()
                if (!seen.add(key)) fail()
                skip()
                expect(':')
                skip()
                when (key) {
                    "id" -> id = parseString()
                    "title" -> title = parseString()
                    "body" -> body = parseString()
                    "createdAt" -> createdAt = parseLong()
                    "updatedAt" -> updatedAt = parseLong()
                    "folderId" -> {
                        folderIdSeen = true
                        folderId = parseNullableString()
                    }
                    "pinned" -> pinned = parseBoolean()
                    else -> fail()
                }
            }
            if (id == null || title == null || body == null || createdAt == null || updatedAt == null) fail()
            if (!folderIdSeen) folderId = null
            return Note(id, title, body, createdAt, updatedAt, folderId, pinned)
        }

        private fun parseNullableString(): String? {
            if (peek() == 'n') {
                parseNull()
                return null
            }
            return parseString()
        }

        private fun parseNull() {
            if (i + 4 > s.length || s.substring(i, i + 4) != "null") fail()
            i += 4
        }

        private fun parseBoolean(): Boolean {
            return when {
                i + 4 <= s.length && s.substring(i, i + 4) == "true" -> {
                    i += 4
                    true
                }
                i + 5 <= s.length && s.substring(i, i + 5) == "false" -> {
                    i += 5
                    false
                }
                else -> fail()
            }
        }

        private fun parseString(): String {
            expect('"')
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> sb.append(escape())
                    else -> if (c.code < 0x20) fail() else sb.append(c)
                }
            }
            fail()
        }

        private fun escape(): Char {
            if (i >= s.length) fail()
            return when (val c = s[i++]) {
                '\\', '"', '/' -> c
                'b' -> '\b'
                'f' -> '\u000c'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    if (i + 4 > s.length) fail()
                    val hex = s.substring(i, i + 4)
                    i += 4
                    val code = hex.toIntOrNull(16) ?: fail()
                    code.toChar()
                }
                else -> fail()
            }
        }

        private fun parseLong(): Long {
            val start = i
            if (peek() == '-') i++
            val digits = i
            if (i >= s.length || !s[i].isDigit()) fail()
            while (i < s.length && s[i].isDigit()) i++
            val raw = s.substring(digits, i)
            if (raw.length > 1 && raw[0] == '0') fail()
            if (start == digits && raw == "0") return 0L
            return s.substring(start, i).toLongOrNull() ?: fail()
        }

        private fun skip() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

        private fun expect(c: Char) {
            if (peek() != c) fail()
            i++
        }

        private fun fail(): Nothing = throw NoteStoreException(NoteErrors.READ)
    }
}
