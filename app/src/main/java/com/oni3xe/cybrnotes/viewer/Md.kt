package com.oni3xe.cybrnotes.viewer

/** Markdown blocks the read mode draws. Anything else stays a paragraph of plain text. */
sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()

    /** [marker] is "•" or "1." etc.; [task] is null for a plain item, else whether it is checked. */
    data class Item(val depth: Int, val marker: String, val task: Boolean?, val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Code(val lang: String, val text: String) : MdBlock()
    data object Rule : MdBlock()
}

/** One styled run of inline text. [url] is an external link; [wiki] a `[[note]]` target. */
data class MdRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val url: String? = null,
    val wiki: String? = null,
)

/** A small CommonMark-ish parser for read mode (no HTML: raw tags are shown as text). */
object Md {
    private val HEADING = Regex("^ {0,3}(#{1,6})(?:[ \t]+(.*?))?[ \t]*#*[ \t]*$")
    private val RULE = Regex("^ {0,3}([-*_])(?:[ \t]*\\1){2,}[ \t]*$")
    private val BULLET = Regex("^([ \t]*)([-*+])[ \t]+(.*)$")
    private val ORDERED = Regex("^([ \t]*)(\\d{1,9})([.)])[ \t]+(.*)$")
    private val TASK = Regex("^\\[([ xX])][ \t]+(.*)$")
    private val FENCE = Regex("^ {0,3}(`{3,}|~{3,})[ \t]*([^`\\s]*).*$")

    /** Drops a leading YAML frontmatter block (`---` … `---`), as Obsidian hides it. */
    fun stripFrontmatter(text: String): String {
        val body = text.removePrefix("\uFEFF")
        if (!body.startsWith("---\n") && body != "---") return text
        val lines = body.split('\n')
        for (i in 1 until lines.size) {
            val l = lines[i].trimEnd()
            if (l == "---" || l == "...") return lines.drop(i + 1).joinToString("\n")
        }
        return text
    }

    private fun depthOf(indent: String): Int = indent.replace("\t", "    ").length / 2

    /**
     * Blocks of [source]. [hideFrontmatter] drops a leading `---` YAML block; the vault store has
     * already taken it off a note's body, so the viewer passes false (a body may start with a rule).
     */
    fun blocks(source: String, hideFrontmatter: Boolean = true): List<MdBlock> {
        val lines = (if (hideFrontmatter) stripFrontmatter(source) else source).replace("\r\n", "\n").split('\n')
        val out = ArrayList<MdBlock>()
        val para = StringBuilder()
        fun flush() {
            if (para.isNotEmpty()) out += MdBlock.Paragraph(para.toString())
            para.setLength(0)
        }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val fence = FENCE.matchEntire(line)
            if (fence != null) {
                flush()
                val mark = fence.groupValues[1]
                val code = ArrayList<String>()
                i++
                while (i < lines.size && !(lines[i].trimStart().startsWith(mark) && lines[i].trim().all { it == mark[0] })) {
                    code += lines[i]
                    i++
                }
                out += MdBlock.Code(fence.groupValues[2].lowercase(), code.joinToString("\n"))
                i++
                continue
            }
            if (line.isBlank()) {
                flush()
                i++
                continue
            }
            val heading = HEADING.matchEntire(line)
            if (heading != null) {
                flush()
                out += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2])
                i++
                continue
            }
            if (RULE.matches(line)) {
                // "text\n---" is a setext heading; otherwise a rule.
                if (para.isNotEmpty() && line.trim().all { it == '-' || it == '=' }) {
                    out += MdBlock.Heading(2, para.toString())
                    para.setLength(0)
                } else {
                    flush()
                    out += MdBlock.Rule
                }
                i++
                continue
            }
            if (para.isNotEmpty() && line.trim().length >= 2 && line.trim().all { it == '=' }) {
                out += MdBlock.Heading(1, para.toString())
                para.setLength(0)
                i++
                continue
            }
            if (line.trimStart().startsWith(">")) {
                flush()
                val quote = StringBuilder()
                while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                    if (quote.isNotEmpty()) quote.append('\n')
                    quote.append(lines[i].trimStart().removePrefix(">").removePrefix(" "))
                    i++
                }
                out += MdBlock.Quote(quote.toString())
                continue
            }
            val bullet = BULLET.matchEntire(line)
            val ordered = if (bullet == null) ORDERED.matchEntire(line) else null
            if (bullet != null || ordered != null) {
                flush()
                val depth = depthOf((bullet ?: ordered)!!.groupValues[1])
                val marker = if (bullet != null) "•" else ordered!!.groupValues[2] + ordered.groupValues[3]
                var text = if (bullet != null) bullet.groupValues[3] else ordered!!.groupValues[4]
                val task = TASK.matchEntire(text)
                val checked = task?.let { it.groupValues[1] != " " }
                if (task != null) text = task.groupValues[2]
                out += MdBlock.Item(depth, marker, checked, text)
                i++
                continue
            }
            if (para.isNotEmpty()) para.append('\n')
            para.append(line.trim())
            i++
        }
        flush()
        return out
    }

    private val BARE_URL = Regex("^(https?://|mailto:)[^\\s<>]+")

    /** Inline runs of [text]: emphasis, code, links, `[[wikilinks]]`, bare URLs, `\` escapes. */
    fun inline(text: String): List<MdRun> {
        val out = ArrayList<MdRun>()
        parse(text, MdRun(""), out)
        // merge neighbours with the same style
        val merged = ArrayList<MdRun>()
        for (r in out) {
            val last = merged.lastOrNull()
            if (last != null && last.copy(text = "") == r.copy(text = "") && r.url == null && r.wiki == null) {
                merged[merged.size - 1] = last.copy(text = last.text + r.text)
            } else if (r.text.isNotEmpty()) {
                merged += r
            }
        }
        return merged
    }

    private fun parse(t: String, style: MdRun, out: MutableList<MdRun>) {
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) out += style.copy(text = buf.toString())
            buf.setLength(0)
        }
        var i = 0
        val n = t.length
        while (i < n) {
            val c = t[i]
            if (c == '\\' && i + 1 < n && !t[i + 1].isLetterOrDigit() && !t[i + 1].isWhitespace()) {
                buf.append(t[i + 1])
                i += 2
                continue
            }
            if (c == '`') {
                var ticks = 1
                while (i + ticks < n && t[i + ticks] == '`') ticks++
                val fence = "`".repeat(ticks)
                val close = t.indexOf(fence, i + ticks)
                if (close > 0) {
                    flush()
                    out += style.copy(text = t.substring(i + ticks, close).trim(' '), code = true)
                    i = close + ticks
                    continue
                }
            }
            if (t.startsWith("[[", i)) {
                val close = t.indexOf("]]", i + 2)
                if (close > i + 2) {
                    flush()
                    val inner = t.substring(i + 2, close)
                    val target = inner.substringBefore('|').trim()
                    val label = inner.substringAfter('|', target).trim()
                    out += style.copy(text = label, wiki = target)
                    i = close + 2
                    continue
                }
            }
            val image = c == '!' && i + 1 < n && t[i + 1] == '['
            if (c == '[' || image) {
                val open = if (image) i + 1 else i
                val labelEnd = matching(t, open, '[', ']')
                if (labelEnd > 0 && labelEnd + 1 < n && t[labelEnd + 1] == '(') {
                    val urlEnd = matching(t, labelEnd + 1, '(', ')')
                    if (urlEnd > 0) {
                        flush()
                        val url = t.substring(labelEnd + 2, urlEnd).trim().substringBefore(' ').removeSurrounding("<", ">")
                        val label = t.substring(open + 1, labelEnd)
                        val linkStyle = style.copy(url = url)
                        if (image) {
                            out += linkStyle.copy(text = "[IMAGE: ${label.ifBlank { url }}]")
                        } else {
                            parse(label.ifEmpty { url }, linkStyle, out)
                        }
                        i = urlEnd + 1
                        continue
                    }
                }
            }
            if (c == '<') {
                val close = t.indexOf('>', i)
                val inner = if (close > 0) t.substring(i + 1, close) else ""
                if (BARE_URL.matches(inner)) {
                    flush()
                    out += style.copy(text = inner, url = inner)
                    i = close + 1
                    continue
                }
            }
            if ((c == 'h' || c == 'm') && (i == 0 || !t[i - 1].isLetterOrDigit())) {
                val m = BARE_URL.find(t.substring(i, minOf(n, i + 2048)))
                if (m != null) {
                    var url = m.value
                    while (url.isNotEmpty() && url.last() in ".,;:!?)'\"") url = url.dropLast(1)
                    flush()
                    out += style.copy(text = url, url = url)
                    i += url.length
                    continue
                }
            }
            if (c == '*' || c == '_' || c == '~') {
                var count = 1
                while (i + count < n && t[i + count] == c) count++
                val wordy = c == '_' && i > 0 && t[i - 1].isLetterOrDigit()
                if (!(c == '~' && count < 2) && !wordy && i + count < n && !t[i + count].isWhitespace()) {
                    val take = when {
                        c == '~' -> 2
                        count >= 3 -> 3
                        else -> count
                    }
                    val delim = c.toString().repeat(take)
                    val close = closing(t, i + take, delim)
                    if (close > 0) {
                        flush()
                        val inner = t.substring(i + take, close)
                        val next = when {
                            c == '~' -> style.copy(strike = true)
                            take == 3 -> style.copy(bold = true, italic = true)
                            take == 2 -> style.copy(bold = true)
                            else -> style.copy(italic = true)
                        }
                        parse(inner, next, out)
                        i = close + take
                        continue
                    }
                }
                buf.append(t, i, i + count)
                i += count
                continue
            }
            buf.append(c)
            i++
        }
        flush()
    }

    /** Index of the bracket closing the one at [open], or -1. */
    private fun matching(t: String, open: Int, a: Char, b: Char): Int {
        var depth = 0
        var i = open
        while (i < t.length) {
            when (t[i]) {
                '\\' -> i++
                a -> depth++
                b -> if (--depth == 0) return i
            }
            i++
        }
        return -1
    }

    /** Closing [delim] not preceded by whitespace (and, for `_`, not inside a word). */
    private fun closing(t: String, from: Int, delim: String): Int {
        var i = from
        while (true) {
            val k = t.indexOf(delim, i)
            if (k < 0) return -1
            val after = k + delim.length
            val okBefore = k > from && !t[k - 1].isWhitespace()
            val okAfter = delim[0] != '_' || after >= t.length || !t[after].isLetterOrDigit()
            val longer = after < t.length && t[after] == delim[0] && delim.length < 3 && delim[0] != '~'
            if (okBefore && okAfter && !longer) return k
            if (okBefore && okAfter && longer) {
                // "**bold** more*": skip runs that are longer than the delimiter
                i = after
                while (i < t.length && t[i] == delim[0]) i++
                continue
            }
            i = k + 1
        }
    }
}

/** `[[Note]]`, `[[Folder/Note]]`, `[[Note#Heading]]`, `[[file.png]]`: the note it points at, Obsidian style. */
object WikiLinks {
    /** [paths] is note id -> vault-relative path. Returns the id, or null when nothing matches. */
    fun resolve(target: String, paths: Map<String, String>, from: String? = null): String? {
        val clean = target.substringBefore('#').substringBefore('^').trim().replace('\\', '/').trimStart('/')
        if (clean.isEmpty()) return null
        val want = clean.lowercase()
        val wantMd = if (want.endsWith(".md")) want else "$want.md"
        val entries = paths.entries.map { it.key to it.value.lowercase() }
        fun pick(c: List<Pair<String, String>>): String? {
            if (c.isEmpty()) return null
            val dir = from?.substringBeforeLast('/', "")?.lowercase()
            // Same folder as the linking note first, then the shortest path (Obsidian's "shortest" mode), then A-Z.
            return c.sortedWith(compareBy({ if (dir != null && it.second.substringBeforeLast('/', "") == dir) 0 else 1 }, { it.second.count { ch -> ch == '/' } }, { it.second }))
                .first().first
        }
        if ('/' in want) {
            pick(entries.filter { it.second == want || it.second == wantMd })?.let { return it }
            return pick(entries.filter { it.second.endsWith("/$want") || it.second.endsWith("/$wantMd") })
        }
        val name = { p: String -> p.substringAfterLast('/') }
        return pick(entries.filter { name(it.second) == wantMd }) ?: pick(entries.filter { name(it.second) == want })
    }
}
