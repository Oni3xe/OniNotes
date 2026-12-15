package com.oni3xe.cybrnotes.vault

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** What the last scan learned about one vault file: its stamp (modified time, size) and what was read from it. */
class IndexedFile(val modified: Long, val size: Long, val text: String?, val crlf: Boolean, val reason: String?)

/**
 * Remembers the last scan between app starts, so opening the vault only has to list the folders and
 * re-read files whose modified time or size changed (a read is one binder round trip per file, which
 * is what made a big vault take 10 s or more to open). The vault files stay the source of truth: an
 * entry is used only while its stamp still matches the file, and a missing or unreadable index just
 * means a full read once. Lives in app-private storage next to the draft cache.
 */
interface ScanIndex {
    fun load(): Map<String, IndexedFile>
    fun save(files: Map<String, IndexedFile>)
}

class FileScanIndex(private val file: File) : ScanIndex {
    override fun load(): Map<String, IndexedFile> = try {
        if (!file.isFile) emptyMap() else DataInputStream(BufferedInputStream(file.inputStream(), 64 * 1024)).use { input ->
            if (input.readInt() != MAGIC || input.readInt() != VERSION) return emptyMap()
            val n = input.readInt()
            val out = HashMap<String, IndexedFile>(n * 2)
            repeat(n) {
                val path = readString(input) ?: return@repeat
                val modified = input.readLong()
                val size = input.readLong()
                val crlf = input.readBoolean()
                val reason = readString(input)
                val text = readString(input)
                out[path] = IndexedFile(modified, size, text, crlf, reason)
            }
            out
        }
    } catch (_: Exception) {
        emptyMap()
    }

    override fun save(files: Map<String, IndexedFile>) {
        try {
            var chars = 0L
            for (f in files.values) chars += f.text?.length ?: 0
            if (chars > MAX_CHARS) {
                file.delete()
                return
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 64 * 1024)).use { out ->
                out.writeInt(MAGIC)
                out.writeInt(VERSION)
                out.writeInt(files.size)
                for ((path, f) in files) {
                    writeString(out, path)
                    out.writeLong(f.modified)
                    out.writeLong(f.size)
                    out.writeBoolean(f.crlf)
                    writeString(out, f.reason)
                    writeString(out, f.text)
                }
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            // Only a cache: the next open reads the files again.
        }
    }

    private fun writeString(out: DataOutputStream, s: String?) {
        if (s == null) {
            out.writeInt(-1)
            return
        }
        val bytes = s.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readString(input: DataInputStream): String? {
        val n = input.readInt()
        if (n < 0) return null
        val bytes = ByteArray(n)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    companion object {
        private const val MAGIC = 1330530648 // "ONIX" as an int
        private const val VERSION = 1

        /** Above this much note text the index is not kept (a huge vault just reads files each time). */
        private const val MAX_CHARS = 48L * 1024 * 1024
    }
}
