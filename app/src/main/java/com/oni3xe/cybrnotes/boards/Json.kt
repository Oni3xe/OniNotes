package com.oni3xe.cybrnotes.boards

/**
 * A small order-preserving JSON model for `.canvas` files. Objects keep their key order and every
 * field, so fields this app does not know (Obsidian's `color`, `label`, group nodes, future keys)
 * survive a load / save round-trip. Numbers keep their source text so they are written back as read.
 */
sealed class Json {
    data class Obj(val fields: LinkedHashMap<String, Json> = LinkedHashMap()) : Json() {
        operator fun get(key: String): Json? = fields[key]
        fun str(key: String): String? = (fields[key] as? Str)?.value
        fun num(key: String): Double? = (fields[key] as? Num)?.value
        fun copyWith(vararg pairs: Pair<String, Json?>): Obj {
            val next = LinkedHashMap(fields)
            for ((k, v) in pairs) if (v == null) next.remove(k) else next[k] = v
            return Obj(next)
        }
    }
    data class Arr(val items: List<Json>) : Json()
    data class Str(val value: String) : Json()
    data class Num(val raw: String) : Json() {
        val value: Double get() = raw.toDouble()
        companion object {
            fun of(v: Int) = Num(v.toString())
            fun of(v: Long) = Num(v.toString())
        }
    }
    data class Bool(val value: Boolean) : Json()
    data object Null : Json()

    fun write(): String = StringBuilder().also { JsonWriter.write(it, this, 0, pretty = true) }.toString()

    companion object {
        /** Parses [text]; throws [JsonException] (no input is copied into the message). */
        fun parse(text: String): Json = JsonParser(text).parseRoot()
    }
}

class JsonException : RuntimeException("Invalid JSON")

internal object JsonWriter {
    fun write(sb: StringBuilder, v: Json, indent: Int, pretty: Boolean) {
        when (v) {
            is Json.Obj -> {
                if (v.fields.isEmpty()) { sb.append("{}"); return }
                sb.append('{')
                var first = true
                for ((k, value) in v.fields) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) newline(sb, indent + 1)
                    string(sb, k)
                    sb.append(if (pretty) ": " else ":")
                    write(sb, value, indent + 1, pretty)
                }
                if (pretty) newline(sb, indent)
                sb.append('}')
            }
            is Json.Arr -> {
                if (v.items.isEmpty()) { sb.append("[]"); return }
                sb.append('[')
                v.items.forEachIndexed { i, item ->
                    if (i > 0) sb.append(',')
                    if (pretty) newline(sb, indent + 1)
                    write(sb, item, indent + 1, pretty)
                }
                if (pretty) newline(sb, indent)
                sb.append(']')
            }
            is Json.Str -> string(sb, v.value)
            is Json.Num -> sb.append(v.raw)
            is Json.Bool -> sb.append(if (v.value) "true" else "false")
            Json.Null -> sb.append("null")
        }
    }

    private fun newline(sb: StringBuilder, indent: Int) {
        sb.append('\n')
        repeat(indent) { sb.append('\t') }
    }

    fun string(sb: StringBuilder, value: String) {
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (ch < ' ') sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
    }
}

private class JsonParser(private val s: String) {
    private var i = 0
    private var depth = 0

    fun parseRoot(): Json {
        val v = value()
        ws()
        if (i != s.length) fail()
        return v
    }

    private fun value(): Json {
        ws()
        return when (peek()) {
            '{' -> obj()
            '[' -> arr()
            '"' -> Json.Str(str())
            't' -> literal("true", Json.Bool(true))
            'f' -> literal("false", Json.Bool(false))
            'n' -> literal("null", Json.Null)
            else -> num()
        }
    }

    private fun obj(): Json.Obj {
        if (++depth > MAX_DEPTH) fail()
        expect('{')
        val map = LinkedHashMap<String, Json>()
        ws()
        if (peek() == '}') { i++; depth--; return Json.Obj(map) }
        while (true) {
            ws()
            val k = str()
            ws(); expect(':')
            map[k] = value()
            ws()
            when (peek()) {
                ',' -> i++
                '}' -> { i++; depth--; return Json.Obj(map) }
                else -> fail()
            }
        }
    }

    private fun arr(): Json.Arr {
        if (++depth > MAX_DEPTH) fail()
        expect('[')
        val items = ArrayList<Json>()
        ws()
        if (peek() == ']') { i++; depth--; return Json.Arr(items) }
        while (true) {
            items += value()
            ws()
            when (peek()) {
                ',' -> i++
                ']' -> { i++; depth--; return Json.Arr(items) }
                else -> fail()
            }
        }
    }

    private fun str(): String {
        expect('"')
        val sb = StringBuilder()
        while (true) {
            if (i >= s.length) fail()
            val c = s[i++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (i >= s.length) fail()
                    when (val e = s[i++]) {
                        '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                        'b' -> sb.append('\b'); 'f' -> sb.append('\u000C'); 'n' -> sb.append('\n')
                        'r' -> sb.append('\r'); 't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) fail()
                            sb.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: fail())
                            i += 4
                        }
                        else -> fail()
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun num(): Json.Num {
        val start = i
        if (peek() == '-') i++
        while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
        val raw = s.substring(start, i)
        if (raw.isEmpty() || raw.toDoubleOrNull() == null) fail()
        return Json.Num(raw)
    }

    private fun literal(word: String, v: Json): Json {
        if (!s.startsWith(word, i)) fail()
        i += word.length
        return v
    }

    private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
    private fun peek(): Char = if (i < s.length) s[i] else '\u0000'
    private fun expect(c: Char) { if (peek() != c) fail(); i++ }
    private fun fail(): Nothing = throw JsonException()

    companion object { const val MAX_DEPTH = 64 }
}
