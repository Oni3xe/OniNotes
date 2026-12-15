package com.oni3xe.cybrnotes.vault

import com.oni3xe.cybrnotes.ui.Draft
import java.io.File
import java.util.Properties

/**
 * Unsaved editor text kept in the app's private files dir while the app is in the background,
 * so a process death or a revoked vault folder does not lose it. Restored into the editor (still
 * unsaved) the next time a vault opens, then cleared. Never written into the vault itself.
 */
class DraftCache(private val file: File) {
    fun write(draft: Draft) {
        val p = Properties()
        draft.id?.let { p["id"] = it }
        p["title"] = draft.title
        p["body"] = draft.body
        draft.folderId?.let { p["folderId"] = it }
        p["pinned"] = draft.pinned.toString()
        draft.createdAt?.let { p["createdAt"] = it.toString() }
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { out ->
            p.store(out, null)
            out.fd.sync()
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    fun read(): Draft? {
        if (!file.isFile) return null
        val p = runCatching { Properties().apply { file.inputStream().use { load(it) } } }.getOrNull() ?: return null
        val title = p.getProperty("title") ?: return null
        val body = p.getProperty("body") ?: return null
        return Draft(
            id = p.getProperty("id"),
            title = title,
            body = body,
            baselineTitle = "",
            baselineBody = "",
            createdAt = p.getProperty("createdAt")?.toLongOrNull(),
            folderId = p.getProperty("folderId"),
            pinned = p.getProperty("pinned") == "true",
        )
    }

    fun clear() {
        file.delete()
    }
}
