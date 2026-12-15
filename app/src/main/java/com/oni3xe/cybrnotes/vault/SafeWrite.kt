package com.oni3xe.cybrnotes.vault

import java.io.IOException

/**
 * The few file operations a provider without atomic replace offers (the SAF document tree).
 * Paths are vault-relative; [rename] keeps the directory and returns the name the provider used.
 */
interface RawFiles {
    fun exists(path: String): Boolean
    fun create(path: String)
    /** Truncates and writes ("wt"). */
    fun overwrite(path: String, bytes: ByteArray)
    fun read(path: String): ByteArray?
    fun rename(path: String, newName: String): String
    fun delete(path: String)
}

/**
 * Crash-safe writes and renames on [RawFiles]:
 *
 * - New file: write `.name.oninotes-tmp`, read it back and compare, then rename it to `name`.
 * - Existing file: write and verify the temp, rename it to `.name.oninotes-ok` (verified copy),
 *   only then overwrite the original ("wt"), verify it, and delete the copy. The original is never
 *   truncated before a verified copy of the new bytes is on disk.
 * - [recover] (on scan) finishes an interrupted save from a leftover `-ok` copy and deletes
 *   leftover unverified `-tmp` files.
 * - Case-only renames (`plan.md` -> `Plan.md`) go through an intermediate name, so a
 *   case-insensitive provider never answers with `Plan (1).md`.
 */
object SafeWrite {
    const val TMP = ".oninotes-tmp"
    const val OK = ".oninotes-ok"
    private const val CASE = ".oninotes-case"

    fun tmpName(name: String) = ".$name$TMP"
    fun okName(name: String) = ".$name$OK"

    /** The real file name a leftover temp belongs to, or null when [name] is not one. */
    fun targetOf(name: String): String? = when {
        name.startsWith(".") && name.endsWith(TMP) -> name.substring(1, name.length - TMP.length)
        name.startsWith(".") && name.endsWith(OK) -> name.substring(1, name.length - OK.length)
        else -> null
    }.takeIf { !it.isNullOrEmpty() }

    fun write(fs: RawFiles, path: String, bytes: ByteArray) {
        val dir = VaultPath.parent(path)
        val name = VaultPath.name(path)
        val tmp = VaultPath.join(dir, tmpName(name))
        val ok = VaultPath.join(dir, okName(name))
        if (fs.exists(tmp)) fs.delete(tmp)
        fs.create(tmp)
        try {
            fs.overwrite(tmp, bytes)
            if (!fs.read(tmp).contentEquals(bytes)) throw IOException("verify")
        } catch (e: Exception) {
            runCatching { fs.delete(tmp) }
            throw e as? IOException ?: IOException(e)
        }
        if (!fs.exists(path)) {
            val got = fs.rename(tmp, name)
            if (got != name) {
                // The provider picked another name: keep the bytes under the right one instead.
                fs.create(path)
                fs.overwrite(path, bytes)
                fs.delete(VaultPath.join(dir, got))
            }
            return
        }
        if (fs.exists(ok)) fs.delete(ok)
        val okGot = fs.rename(tmp, okName(name))
        val okPath = VaultPath.join(dir, okGot)
        fs.overwrite(path, bytes)
        if (!fs.read(path).contentEquals(bytes)) throw IOException("verify") // the -ok copy stays for recover()
        fs.delete(okPath)
    }

    /** Renames [path] to [newName] in the same directory; returns the final name. */
    fun rename(fs: RawFiles, path: String, newName: String): String {
        val name = VaultPath.name(path)
        if (name == newName) return name
        if (name.equals(newName, ignoreCase = true)) {
            val mid = fs.rename(path, ".$name$CASE")
            return fs.rename(VaultPath.join(VaultPath.parent(path), mid), newName)
        }
        return fs.rename(path, newName)
    }

    /**
     * Finishes or drops leftovers in [dir] ([names] = everything listed there). A verified `-ok`
     * copy is written over its file (or becomes it when the file is missing); an unverified
     * `-tmp` is deleted. Returns how many leftovers were handled.
     */
    fun recover(fs: RawFiles, dir: String, names: Collection<String>): Int {
        var n = 0
        for (leftover in names) {
            val target = targetOf(leftover) ?: continue
            val at = VaultPath.join(dir, leftover)
            val dest = VaultPath.join(dir, target)
            runCatching {
                if (leftover.endsWith(OK)) {
                    val bytes = fs.read(at) ?: return@runCatching
                    if (!fs.exists(dest)) fs.create(dest)
                    fs.overwrite(dest, bytes)
                    if (fs.read(dest).contentEquals(bytes)) fs.delete(at)
                } else {
                    fs.delete(at)
                }
                n++
            }
        }
        return n
    }
}
