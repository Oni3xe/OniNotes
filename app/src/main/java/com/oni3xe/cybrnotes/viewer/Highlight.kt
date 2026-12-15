package com.oni3xe.cybrnotes.viewer

/** What a highlighted piece of source is. Mapped to ChromeKit theme colours by the viewer. */
enum class Tok { Keyword, Function, Str, Comment, Number, Key, Tag }

/** [start] inclusive, [end] exclusive, into the text that was lexed. */
data class Token(val start: Int, val end: Int, val kind: Tok)

/** A language for the generic lexer, or one of the special ones ([mode]). */
data class Lang(
    val name: String,
    val keywords: Set<String> = emptySet(),
    val lineComments: List<String> = emptyList(),
    val blockComment: Pair<String, String>? = null,
    val quotes: String = "\"'",
    /** Quotes whose strings may span lines (JS template, Go raw strings). */
    val multilineQuotes: String = "",
    val triple: Boolean = false,
    val ignoreCase: Boolean = false,
    /** `#include` / `@Annotation` / `$var` style words, as keywords. */
    val prefixWords: String = "",
    val mode: Mode = Mode.Generic,
) {
    enum class Mode { Generic, Markup, Css, Json, Yaml }
}

/**
 * Small offline highlighter (no dependencies): keywords, function calls (a word followed by `(`),
 * strings, comments and numbers for common languages, plus tags/attributes for HTML/XML, properties
 * for CSS, keys for JSON/YAML. It only colours text; nothing is parsed further or run.
 */
object Highlight {
    private fun words(s: String) = s.split(' ', '\n').filter { it.isNotBlank() }.toSet()

    private val C_LIKE = "if else for while do switch case default break continue return goto sizeof typedef struct union enum " +
        "static const extern volatile register inline void char short int long float double signed unsigned bool true false NULL nullptr"
    private val CPP = "$C_LIKE class public private protected virtual override template typename namespace using new delete this " +
        "try catch throw operator friend auto constexpr noexcept nullptr explicit mutable final"

    val KOTLIN = Lang(
        "kotlin",
        words("package import class interface object fun val var if else when for while do return break continue in is as typealias " +
            "try catch finally throw true false null this super private public protected internal open override abstract sealed data " +
            "enum companion inline suspend lateinit const by get set init constructor annotation vararg reified out where"),
        listOf("//"), "/*" to "*/", triple = true, prefixWords = "@",
    )
    val JAVA = Lang(
        "java",
        words("package import class interface enum extends implements new return if else for while do switch case default break continue " +
            "try catch finally throw throws true false null this super private public protected static final abstract native synchronized " +
            "transient volatile void boolean byte char short int long float double instanceof var record sealed permits yield assert"),
        listOf("//"), "/*" to "*/", triple = true, prefixWords = "@",
    )
    val PYTHON = Lang(
        "python",
        words("def class return if elif else for while in not and or is None True False import from as with try except finally raise " +
            "pass break continue lambda yield global nonlocal assert del async await match case self"),
        listOf("#"), null, triple = true, prefixWords = "@",
    )
    val JS = Lang(
        "javascript",
        words("var let const function return if else for while do switch case default break continue new delete typeof instanceof in of " +
            "try catch finally throw class extends super this null undefined true false import export from as async await yield void " +
            "static get set interface type enum implements private public protected readonly namespace declare abstract keyof any number string boolean"),
        listOf("//"), "/*" to "*/", quotes = "\"'`", multilineQuotes = "`", prefixWords = "@",
    )
    val SHELL = Lang(
        "shell",
        words("if then else elif fi for while until do done case esac in function return local export readonly unset shift exit break continue " +
            "echo printf read cd source set true false"),
        listOf("#"), null, prefixWords = "$",
    )
    val C = Lang("c", words(C_LIKE), listOf("//"), "/*" to "*/", prefixWords = "#")
    val CPP_LANG = Lang("cpp", words(CPP), listOf("//"), "/*" to "*/", prefixWords = "#")
    val RUST = Lang(
        "rust",
        words("fn let mut const static struct enum impl trait type where pub crate mod use super self Self as if else match for while loop in " +
            "return break continue move ref dyn unsafe async await true false Some None Ok Err i8 i16 i32 i64 i128 isize u8 u16 u32 u64 u128 usize " +
            "f32 f64 bool char str String Vec Option Result"),
        listOf("//"), "/*" to "*/", quotes = "\"", prefixWords = "#",
    )
    val GO = Lang(
        "go",
        words("package import func var const type struct interface map chan go defer select return if else for range switch case default " +
            "break continue fallthrough goto true false nil iota string int int64 int32 uint byte rune float64 bool error any"),
        listOf("//"), "/*" to "*/", quotes = "\"'`", multilineQuotes = "`",
    )
    val SQL = Lang(
        "sql",
        words("select from where and or not insert into values update set delete create table drop alter add column index view primary key " +
            "foreign references join left right inner outer full on as group by order having limit offset distinct union all null is in like " +
            "between case when then else end exists default unique integer int text varchar char real boolean date timestamp begin commit rollback"),
        listOf("--"), "/*" to "*/", quotes = "'\"", ignoreCase = true,
    )
    val POWERSHELL = Lang(
        "powershell",
        words("function param begin process end if elseif else foreach for while do until switch return break continue try catch finally throw " +
            "trap exit filter in true false null"),
        listOf("#"), "<#" to "#>", ignoreCase = true, prefixWords = "$",
    )
    val MARKUP = Lang("markup", mode = Lang.Mode.Markup)
    val CSS = Lang("css", blockComment = "/*" to "*/", mode = Lang.Mode.Css)
    val JSON = Lang("json", mode = Lang.Mode.Json)
    val YAML = Lang("yaml", mode = Lang.Mode.Yaml)

    private val byName: Map<String, Lang> = buildMap {
        fun put(lang: Lang, vararg names: String) = names.forEach { put(it, lang) }
        put(KOTLIN, "kt", "kts", "kotlin")
        put(JAVA, "java")
        put(PYTHON, "py", "pyw", "python", "py3")
        put(JS, "js", "mjs", "cjs", "jsx", "ts", "tsx", "javascript", "typescript", "node")
        put(SHELL, "sh", "bash", "zsh", "shell", "console", "fish")
        put(C, "c", "h")
        put(CPP_LANG, "cpp", "cc", "cxx", "hpp", "hh", "hxx", "c++")
        put(RUST, "rs", "rust")
        put(GO, "go", "golang")
        put(SQL, "sql")
        put(POWERSHELL, "ps1", "psm1", "psd1", "powershell", "pwsh", "ps")
        put(MARKUP, "html", "htm", "xhtml", "xml", "svg", "xsl", "plist", "vue")
        put(CSS, "css", "scss", "less")
        put(JSON, "json", "jsonc", "canvas", "geojson", "webmanifest")
        put(YAML, "yaml", "yml")
    }

    /** The language for a file extension or a markdown fence's info string; null = plain text. */
    fun languageOf(extOrName: String): Lang? = byName[extOrName.trim().lowercase()]

    fun tokens(text: String, lang: Lang): List<Token> = when (lang.mode) {
        Lang.Mode.Generic -> generic(text, lang)
        Lang.Mode.Markup -> markup(text)
        Lang.Mode.Css -> css(text)
        Lang.Mode.Json -> json(text)
        Lang.Mode.Yaml -> yaml(text)
    }

    private fun isWordStart(c: Char) = c.isLetter() || c == '_'
    private fun isWord(c: Char) = c.isLetterOrDigit() || c == '_'

    /** End of a quoted string starting at [i] (the quote), honouring backslash escapes. */
    private fun stringEnd(t: String, i: Int, q: String, multiline: Boolean): Int {
        var j = i + q.length
        while (j < t.length) {
            if (t.startsWith(q, j)) return j + q.length
            val c = t[j]
            if (c == '\\' && q != "'''" && j + 1 < t.length) {
                j += 2
                continue
            }
            if (c == '\n' && !multiline) return j
            j++
        }
        return t.length
    }

    private fun numberEnd(t: String, i: Int): Int {
        var j = i
        if (t.startsWith("0x", j, ignoreCase = true)) {
            j += 2
            while (j < t.length && (t[j].isLetterOrDigit() || t[j] == '_')) j++
            return j
        }
        while (j < t.length && (t[j].isDigit() || t[j] == '_' || t[j] == '.')) {
            if (t[j] == '.' && (j + 1 >= t.length || !t[j + 1].isDigit())) break
            j++
        }
        if (j < t.length && (t[j] == 'e' || t[j] == 'E') && j + 1 < t.length && (t[j + 1].isDigit() || t[j + 1] == '-' || t[j + 1] == '+')) {
            j += 2
            while (j < t.length && t[j].isDigit()) j++
        }
        while (j < t.length && t[j].isLetter()) j++ // suffixes: 10L, 1.5f, 3u8
        return j
    }

    private fun generic(t: String, lang: Lang): List<Token> {
        val out = ArrayList<Token>()
        val keywords = if (lang.ignoreCase) lang.keywords.map { it.lowercase() }.toSet() else lang.keywords
        var i = 0
        val n = t.length
        while (i < n) {
            val c = t[i]
            val line = lang.lineComments.firstOrNull { t.startsWith(it, i) }
            if (line != null && !(line == "#" && lang.prefixWords.contains('$') && i > 0 && t[i - 1] == '$')) {
                val end = t.indexOf('\n', i).let { if (it < 0) n else it }
                out += Token(i, end, Tok.Comment)
                i = end
                continue
            }
            val block = lang.blockComment
            if (block != null && t.startsWith(block.first, i)) {
                val close = t.indexOf(block.second, i + block.first.length)
                val end = if (close < 0) n else close + block.second.length
                out += Token(i, end, Tok.Comment)
                i = end
                continue
            }
            if (c in lang.quotes) {
                val q = if (lang.triple && t.startsWith("$c$c$c", i)) "$c$c$c" else c.toString()
                val end = stringEnd(t, i, q, multiline = q.length == 3 || c in lang.multilineQuotes)
                out += Token(i, end, Tok.Str)
                i = end
                continue
            }
            if (c.isDigit() && (i == 0 || !isWord(t[i - 1]))) {
                val end = numberEnd(t, i)
                out += Token(i, end, Tok.Number)
                i = end
                continue
            }
            if (c in lang.prefixWords && i + 1 < n && (isWordStart(t[i + 1]) || (c == '$' && t[i + 1] == '{'))) {
                var j = i + 1
                if (t[j] == '{') j = t.indexOf('}', j).let { if (it < 0) n else it + 1 } else while (j < n && (isWord(t[j]) || t[j] == '.' && c != '$')) j++
                out += Token(i, j, if (c == '$') Tok.Key else Tok.Keyword)
                i = j
                continue
            }
            if (isWordStart(c)) {
                var j = i
                while (j < n && (isWord(t[j]) || (lang === POWERSHELL && t[j] == '-'))) j++
                val word = t.substring(i, j)
                val key = if (lang.ignoreCase) word.lowercase() else word
                var k = j
                while (k < n && t[k] == ' ') k++
                when {
                    key in keywords -> out += Token(i, j, Tok.Keyword)
                    k < n && t[k] == '(' -> out += Token(i, j, Tok.Function)
                }
                i = j
                continue
            }
            i++
        }
        return out
    }

    private fun markup(t: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        val n = t.length
        while (i < n) {
            if (t.startsWith("<!--", i)) {
                val close = t.indexOf("-->", i + 4)
                val end = if (close < 0) n else close + 3
                out += Token(i, end, Tok.Comment)
                i = end
                continue
            }
            if (t[i] == '<' && i + 1 < n && (t[i + 1].isLetter() || t[i + 1] in "/!?")) {
                var j = i + 1
                if (t[j] in "/!?") j++
                while (j < n && (t[j].isLetterOrDigit() || t[j] in ":-_.")) j++
                out += Token(i, j, Tok.Tag)
                // attributes up to '>'
                while (j < n && t[j] != '>') {
                    val c = t[j]
                    when {
                        c == '"' || c == '\'' -> {
                            val e = t.indexOf(c, j + 1).let { if (it < 0) n else it + 1 }
                            out += Token(j, e, Tok.Str)
                            j = e
                        }
                        c.isLetter() -> {
                            var e = j
                            while (e < n && (t[e].isLetterOrDigit() || t[e] in ":-_.")) e++
                            out += Token(j, e, Tok.Key)
                            j = e
                        }
                        c == '/' || c == '?' -> {
                            out += Token(j, j + 1, Tok.Tag)
                            j++
                        }
                        else -> j++
                    }
                }
                if (j < n) {
                    out += Token(j, j + 1, Tok.Tag)
                    j++
                }
                i = j
                continue
            }
            if (t[i] == '&') {
                val semi = t.indexOf(';', i)
                if (semi in (i + 2)..(i + 10)) {
                    out += Token(i, semi + 1, Tok.Number)
                    i = semi + 1
                    continue
                }
            }
            i++
        }
        return out
    }

    private fun css(t: String): List<Token> {
        val out = ArrayList<Token>()
        var depth = 0
        var i = 0
        val n = t.length
        while (i < n) {
            val c = t[i]
            when {
                t.startsWith("/*", i) -> {
                    val close = t.indexOf("*/", i + 2)
                    val end = if (close < 0) n else close + 2
                    out += Token(i, end, Tok.Comment)
                    i = end
                }
                c == '"' || c == '\'' -> {
                    val end = stringEnd(t, i, c.toString(), false)
                    out += Token(i, end, Tok.Str)
                    i = end
                }
                c == '{' -> { depth++; i++ }
                c == '}' -> { depth = (depth - 1).coerceAtLeast(0); i++ }
                c == '@' -> {
                    var j = i + 1
                    while (j < n && (t[j].isLetterOrDigit() || t[j] == '-')) j++
                    out += Token(i, j, Tok.Keyword)
                    i = j
                }
                c == '#' && depth > 0 -> {
                    var j = i + 1
                    while (j < n && t[j].isLetterOrDigit()) j++
                    out += Token(i, j, Tok.Number)
                    i = j
                }
                (c.isDigit() || (c == '.' && i + 1 < n && t[i + 1].isDigit())) && depth > 0 && (i == 0 || !(t[i - 1].isLetterOrDigit() || t[i - 1] == '-')) -> {
                    var j = i
                    while (j < n && (t[j].isDigit() || t[j] == '.')) j++
                    while (j < n && (t[j].isLetter() || t[j] == '%')) j++
                    out += Token(i, j, Tok.Number)
                    i = j
                }
                c.isLetter() || c == '-' || c == '_' || c == '.' || c == '#' || c == ':' -> {
                    var j = i + 1
                    while (j < n && (t[j].isLetterOrDigit() || t[j] in "-_")) j++
                    if (depth > 0) {
                        var k = j
                        while (k < n && t[k] == ' ') k++
                        when {
                            k < n && t[k] == ':' && c.isLetter() || c == '-' && k < n && t[k] == ':' -> out += Token(i, j, Tok.Key)
                            k < n && t[k] == '(' -> out += Token(i, j, Tok.Function)
                        }
                    } else {
                        out += Token(i, j, Tok.Tag)
                    }
                    i = j
                }
                else -> i++
            }
        }
        return out
    }

    private fun json(t: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        val n = t.length
        while (i < n) {
            val c = t[i]
            when {
                c == '"' -> {
                    val end = stringEnd(t, i, "\"", false)
                    var k = end
                    while (k < n && t[k].isWhitespace()) k++
                    out += Token(i, end, if (k < n && t[k] == ':') Tok.Key else Tok.Str)
                    i = end
                }
                c == '-' || c.isDigit() -> {
                    var j = i + 1
                    while (j < n && (t[j].isDigit() || t[j] in ".eE+-")) j++
                    out += Token(i, j, Tok.Number)
                    i = j
                }
                t.startsWith("true", i) || t.startsWith("null", i) -> { out += Token(i, i + 4, Tok.Keyword); i += 4 }
                t.startsWith("false", i) -> { out += Token(i, i + 5, Tok.Keyword); i += 5 }
                t.startsWith("//", i) -> {
                    val end = t.indexOf('\n', i).let { if (it < 0) n else it }
                    out += Token(i, end, Tok.Comment)
                    i = end
                }
                else -> i++
            }
        }
        return out
    }

    private val YAML_WORDS = setOf("true", "false", "null", "yes", "no", "on", "off", "~")

    private fun yaml(t: String): List<Token> {
        val out = ArrayList<Token>()
        var start = 0
        while (start <= t.length) {
            val nl = t.indexOf('\n', start).let { if (it < 0) t.length else it }
            yamlLine(t, start, nl, out)
            start = nl + 1
        }
        return out
    }

    private fun yamlLine(t: String, from: Int, to: Int, out: MutableList<Token>) {
        var i = from
        while (i < to && t[i] == ' ') i++
        if (i < to && t[i] == '#') {
            out += Token(i, to, Tok.Comment)
            return
        }
        while (i + 1 < to && t[i] == '-' && t[i + 1] == ' ') {
            i += 2
            while (i < to && t[i] == ' ') i++
        }
        // key: up to ": " or ":" at end of line, outside quotes
        var j = i
        var key = -1
        while (j < to) {
            val c = t[j]
            if (c == '"' || c == '\'' || c == '#' && j > i && t[j - 1] == ' ') break
            if (c == ':' && (j + 1 == to || t[j + 1] == ' ')) {
                key = j
                break
            }
            j++
        }
        var v = i
        if (key > i) {
            out += Token(i, key, Tok.Key)
            v = key + 1
        }
        while (v < to && t[v] == ' ') v++
        if (v >= to) return
        val c = t[v]
        when {
            c == '"' || c == '\'' -> out += Token(v, stringEnd(t, v, c.toString(), false).coerceAtMost(to), Tok.Str)
            c == '#' -> out += Token(v, to, Tok.Comment)
            else -> {
                val hash = t.indexOf(" #", v).let { if (it < 0 || it >= to) to else it }
                val value = t.substring(v, hash).trim()
                when {
                    value.lowercase() in YAML_WORDS -> out += Token(v, v + value.length, Tok.Keyword)
                    value.toDoubleOrNull() != null -> out += Token(v, v + value.length, Tok.Number)
                }
                if (hash < to) out += Token(hash + 1, to, Tok.Comment)
            }
        }
    }
}
