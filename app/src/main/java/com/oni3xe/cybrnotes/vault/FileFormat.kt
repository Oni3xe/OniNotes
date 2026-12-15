package com.oni3xe.cybrnotes.vault

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** How a vault file can be shown: as text, or not at all ("can't preview"). Nothing is ever executed or rendered as HTML. */
sealed class FilePreview {
    data class Text(val text: String) : FilePreview()
    data class Binary(val reason: String) : FilePreview()
}

object FileFormat {
    /** Files above this are not read as text (shown as "can't preview", not editable). */
    const val MAX_TEXT_BYTES = 1L * 1024 * 1024

    const val REASON_BINARY = "BINARY FILE"
    const val REASON_ENCODING = "NOT UTF-8 TEXT"
    const val REASON_LARGE = "TOO LARGE TO PREVIEW (OVER 1 MB)"

    /** Extensions that are never text, so they are not even read. */
    private val binaryExt = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "heif", "tif", "tiff", "avif",
        "pdf", "zip", "gz", "tgz", "tar", "7z", "rar", "xz", "bz2", "zst",
        "mp3", "mp4", "m4a", "m4v", "wav", "ogg", "opus", "flac", "aac", "mov", "mkv", "avi", "webm",
        "apk", "aab", "jar", "class", "dex", "so", "dll", "exe", "bin", "o", "a", "pyc",
        "ttf", "otf", "woff", "woff2", "sqlite", "db", "keystore", "jks", "p12",
    )

    fun ext(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase()
    }

    fun stem(name: String): String {
        val e = ext(name)
        return if (e.isEmpty()) name else name.substring(0, name.length - e.length - 1)
    }

    /** True when the file is not worth reading as text: a known binary type or too large. */
    fun skipRead(ext: String, size: Long): FilePreview.Binary? = when {
        ext in binaryExt -> FilePreview.Binary(REASON_BINARY)
        size > MAX_TEXT_BYTES -> FilePreview.Binary(REASON_LARGE)
        else -> null
    }

    /** Text when [bytes] are valid UTF-8 without NUL bytes and not too large; else the reason. */
    fun detect(bytes: ByteArray): FilePreview {
        if (bytes.size > MAX_TEXT_BYTES) return FilePreview.Binary(REASON_LARGE)
        if (bytes.any { it == 0.toByte() }) return FilePreview.Binary(REASON_BINARY)
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            FilePreview.Text(decoder.decode(ByteBuffer.wrap(bytes)).toString())
        } catch (_: CharacterCodingException) {
            FilePreview.Binary(REASON_ENCODING)
        }
    }

    /** (text with LF endings, true) when every line break is CRLF; otherwise the text untouched. */
    fun splitEol(text: String): Pair<String, Boolean> {
        if (!text.contains("\r\n")) return text to false
        var pairs = 0
        var lf = 0
        var cr = 0
        for (i in text.indices) {
            when (text[i]) {
                '\n' -> { lf++; if (i > 0 && text[i - 1] == '\r') pairs++ }
                '\r' -> cr++
            }
        }
        if (pairs != lf || pairs != cr) return text to false
        return text.replace("\r\n", "\n") to true
    }

    fun joinEol(text: String, crlf: Boolean): String = if (crlf) text.replace("\n", "\r\n") else text
}
