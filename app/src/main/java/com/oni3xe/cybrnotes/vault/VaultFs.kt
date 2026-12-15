package com.oni3xe.cybrnotes.vault

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * One file or directory in the vault. [path] is vault-relative with '/' separators, no leading
 * or trailing slash; "" is the vault root.
 */
data class VaultEntry(val path: String, val dir: Boolean, val modified: Long, val size: Long) {
    val name: String get() = path.substringAfterLast('/')
    val parent: String get() = VaultPath.parent(path)
}

object VaultPath {
    fun parent(path: String): String = path.substringBeforeLast('/', "")
    fun name(path: String): String = path.substringAfterLast('/')
    fun join(dir: String, name: String): String = if (dir.isEmpty()) name else "$dir/$name"
    fun hidden(name: String): Boolean = name.startsWith(".")
    fun isUnder(path: String, dir: String): Boolean = dir.isEmpty() || path == dir || path.startsWith("$dir/")
    fun rebase(path: String, from: String, to: String): String =
        if (path == from) to else if (path.startsWith("$from/")) to + path.substring(from.length) else path
}

/**
 * The file layer under the note and board stores. The app uses [SafVaultFs] (a folder the user
 * picked through the system picker); tests and the pre-vault data use [JavaVaultFs]. Every method
 * may throw [IOException].
 */
interface VaultFs {
    /** Human-readable location for Settings. */
    val label: String

    /** How many files [readAll] may read at once. A provider that answers over IPC (SAF) wants several. */
    val readThreads: Int get() = 1

    /** [read] for many files, [readThreads] at a time; a file that cannot be read maps to null. */
    fun readAll(paths: List<String>): Map<String, ByteArray?> {
        val got = Parallel.map(paths, readThreads) { p -> try { read(p) } catch (_: Exception) { null } }
        val out = HashMap<String, ByteArray?>(paths.size * 2)
        for (i in paths.indices) out[paths[i]] = got[i]
        return out
    }

    /**
     * Every entry under the root, recursively. Names starting with '.' (`.obsidian`, `.trash`,
     * `.git`, temp files) are skipped with everything under them. One listing per directory.
     */
    fun scan(): List<VaultEntry>

    /** Direct children of [dir], hidden names included. Empty when [dir] does not exist. */
    fun list(dir: String): List<VaultEntry>

    fun stat(path: String): VaultEntry?

    /** File bytes, or null when [path] is not a file. */
    fun read(path: String): ByteArray?

    /** Creates or replaces the file (and missing parent directories). Returns the entry written. */
    fun write(path: String, bytes: ByteArray): VaultEntry

    fun mkdirs(path: String)

    /** Renames/moves a file or directory to [to], which must not exist. Returns the final path. */
    fun move(from: String, to: String): String

    /** Deletes a file or a directory with everything in it. Missing is not an error. */
    fun delete(path: String)
}

/** [VaultFs] on a plain directory: atomic writes (temp file, fsync, atomic replace). */
class JavaVaultFs(val root: File) : VaultFs {
    companion object {
        const val STALE_MS = 2 * 60 * 1000L
    }

    override val label: String get() = root.absolutePath

    private fun file(path: String) = if (path.isEmpty()) root else File(root, path)

    private fun entry(path: String, f: File) = VaultEntry(path, f.isDirectory, f.lastModified(), if (f.isFile) f.length() else 0L)

    override fun scan(): List<VaultEntry> {
        val out = ArrayList<VaultEntry>()
        val now = System.currentTimeMillis()
        fun walk(dir: String, f: File) {
            val kids = f.listFiles() ?: return
            for (k in kids.sortedBy { it.name }) {
                // A temp left by a crash before the atomic replace: the original is intact, drop it.
                if (k.isFile && SafeWrite.targetOf(k.name) != null && now - k.lastModified() > STALE_MS) {
                    k.delete()
                    continue
                }
                if (VaultPath.hidden(k.name)) continue
                val p = VaultPath.join(dir, k.name)
                out += entry(p, k)
                if (k.isDirectory) walk(p, k)
            }
        }
        walk("", root)
        return out
    }

    override fun list(dir: String): List<VaultEntry> =
        file(dir).listFiles().orEmpty().sortedBy { it.name }.map { entry(VaultPath.join(dir, it.name), it) }

    override fun stat(path: String): VaultEntry? = file(path).takeIf { it.exists() }?.let { entry(path, it) }

    override fun read(path: String): ByteArray? = file(path).takeIf { it.isFile }?.readBytes()

    override fun write(path: String, bytes: ByteArray): VaultEntry {
        val target = file(path)
        val dir = target.parentFile ?: throw IOException("no parent")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("mkdirs")
        val tmp = File(dir, SafeWrite.tmpName(target.name))
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        return entry(path, target)
    }

    override fun mkdirs(path: String) {
        val f = file(path)
        if (!f.isDirectory && !f.mkdirs()) throw IOException("mkdirs")
    }

    override fun move(from: String, to: String): String {
        val src = file(from)
        val dst = file(to)
        if (!src.exists()) throw IOException("missing")
        if (dst.exists() && !from.equals(to, ignoreCase = true)) throw IOException("exists")
        dst.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("mkdirs") }
        if (from != to && from.equals(to, ignoreCase = true)) {
            // Case-only rename: via an intermediate name, so a case-insensitive file system is fine too.
            val mid = File(src.parentFile, ".${src.name}.oninotes-case")
            Files.move(src.toPath(), mid.toPath(), StandardCopyOption.ATOMIC_MOVE)
            Files.move(mid.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return to
        }
        Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE)
        return to
    }

    override fun delete(path: String) {
        val f = file(path)
        if (f.exists() && !f.deleteRecursively()) throw IOException("delete")
    }
}
