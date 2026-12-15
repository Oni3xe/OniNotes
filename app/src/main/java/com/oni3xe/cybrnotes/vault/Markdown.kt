package com.oni3xe.cybrnotes.vault

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * YAML frontmatter kept as raw top-level blocks: a block is one `key:` line plus the indented or
 * list lines under it. Keys OniNotes does not own (Obsidian `tags`, `aliases`, plugins…) are
 * written back byte for byte, in their order. Only flat scalars are read.
 */
data class Frontmatter(val blocks: List<Block> = emptyList()) {
    data class Block(val key: String?, val lines: List<String>)

    val keys: List<String> get() = blocks.mapNotNull { it.key }

    fun has(key: String) = blocks.any { it.key == key }

    /** A one-line scalar value, unquoted; null when missing or not a flat scalar. */
    fun scalar(key: String): String? {
        val b = blocks.firstOrNull { it.key == key } ?: return null
        if (b.lines.size != 1) return null
        val raw = b.lines[0].substringAfter(':').trim()
        return Yaml.unquote(raw)
    }

    /** Sets `key: value` ([value] already YAML-encoded), in place when present; null removes it. */
    fun with(key: String, value: String?): Frontmatter {
        val i = blocks.indexOfFirst { it.key == key }
        if (value == null) return if (i < 0) this else Frontmatter(blocks.filterIndexed { j, _ -> j != i })
        val block = Block(key, listOf("$key: $value"))
        return if (i < 0) Frontmatter(blocks + block) else Frontmatter(blocks.toMutableList().also { it[i] = block })
    }

    fun render(): String = blocks.flatMap { it.lines }.joinToString("\n")

    companion object {
        private val keyLine = Regex("""^("[^"]*"|'[^']*'|[^\s#\-][^:]*):(\s|$).*""")

        fun parse(lines: List<String>): Frontmatter {
            val blocks = ArrayList<Block>()
            var key: String? = null
            var cur = ArrayList<String>()
            fun flush() {
                if (cur.isNotEmpty()) blocks += Block(key, cur)
                cur = ArrayList()
            }
            for (line in lines) {
                val m = keyLine.matchEntire(line)
                if (m != null && !line.startsWith(" ") && !line.startsWith("\t")) {
                    flush()
                    key = m.groupValues[1].trim().removeSurrounding("\"").removeSurrounding("'")
                }
                cur.add(line)
            }
            flush()
            return Frontmatter(blocks)
        }
    }
}

object Yaml {
    fun quote(s: String): String = buildString {
        append('"')
        for (ch in s) when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\t' -> append("\\t")
            else -> if (ch < ' ') append(' ') else append(ch)
        }
        append('"')
    }

    fun unquote(raw: String): String {
        if (raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"')) {
            val s = raw.substring(1, raw.length - 1)
            val out = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length) {
                    when (val n = s[i + 1]) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        else -> out.append(n)
                    }
                    i += 2
                } else {
                    out.append(c)
                    i++
                }
            }
            return out.toString()
        }
        if (raw.length >= 2 && raw.startsWith('\'') && raw.endsWith('\'')) return raw.substring(1, raw.length - 1).replace("''", "'")
        // Plain scalar: a trailing " # comment" is not part of the value.
        val hash = raw.indexOf(" #")
        return (if (hash >= 0) raw.substring(0, hash) else raw).trim()
    }

    fun bool(raw: String?): Boolean? = when (raw?.lowercase()) {
        "true", "yes", "on" -> true
        "false", "no", "off" -> false
        else -> null
    }

    /** ISO instant, local date-time or date (read as UTC); null when unreadable. */
    fun instant(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDateTime.parse(raw).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
            ?: runCatching { LocalDate.parse(raw).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull()
    }

    fun instantText(ms: Long): String = Instant.ofEpochMilli(ms).toString()
}

/** A `.md` file split into frontmatter (null when the file has none) and the body after it. */
data class MarkdownFile(val front: Frontmatter?, val body: String) {
    fun render(): String = if (front == null) body else "---\n" + front.render().let { if (it.isEmpty()) it else "$it\n" } + "---\n" + body

    companion object {
        fun parse(text: String): MarkdownFile {
            val t = text.removePrefix("\uFEFF")
            val firstEnd = t.indexOf('\n')
            if (firstEnd < 0 || t.substring(0, firstEnd).trimEnd('\r') != "---") return MarkdownFile(null, text)
            val lines = ArrayList<String>()
            var pos = firstEnd + 1
            while (pos <= t.length) {
                val end = t.indexOf('\n', pos).let { if (it < 0) t.length else it }
                val line = t.substring(pos, end).trimEnd('\r')
                if (line == "---" || line == "...") {
                    val bodyStart = if (end < t.length) end + 1 else t.length
                    return MarkdownFile(Frontmatter.parse(lines), t.substring(bodyStart))
                }
                lines += line
                if (end >= t.length) break
                pos = end + 1
            }
            return MarkdownFile(null, text)
        }
    }
}
