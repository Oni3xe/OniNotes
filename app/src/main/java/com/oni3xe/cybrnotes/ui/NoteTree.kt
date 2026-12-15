package com.oni3xe.cybrnotes.ui

import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.sortedFolders

/** One line of the NOTES tab tree. */
sealed class TreeRow {
    abstract val key: String
    abstract val depth: Int

    data class FolderLine(val folder: Folder, override val depth: Int, val expanded: Boolean, val count: Int) : TreeRow() {
        override val key get() = "f:" + folder.id
    }

    data class NoteLine(val note: Note, override val depth: Int) : TreeRow() {
        override val key get() = "n:" + note.id
    }
}

/** The vault as a collapsible tree (Obsidian style): at each level folders first (by name), then notes. */
object NoteTree {
    private fun children(folders: List<Folder>): Map<String?, List<Folder>> {
        val ids = folders.map { it.id }.toSet()
        return sortedFolders(folders).groupBy { f -> f.parentId?.takeIf { it in ids && it != f.id } }
    }

    /** Every folder depth-first with its depth (the move picker). */
    fun folderOrder(folders: List<Folder>): List<Pair<Folder, Int>> {
        val kids = children(folders)
        val out = ArrayList<Pair<Folder, Int>>()
        val seen = HashSet<String>()
        fun walk(parent: String?, depth: Int) {
            for (f in kids[parent].orEmpty()) {
                if (!seen.add(f.id)) continue
                out += f to depth
                walk(f.id, depth + 1)
            }
        }
        walk(null, 0)
        return out
    }

    /** Notes in [folderId] and every folder under it. */
    fun count(folders: List<Folder>, notes: List<Note>, folderId: String): Int {
        val kids = children(folders)
        val inside = HashSet<String>()
        fun walk(id: String) {
            if (!inside.add(id)) return
            kids[id].orEmpty().forEach { walk(it.id) }
        }
        walk(folderId)
        return notes.count { it.folderId in inside }
    }

    /** [notes] keep their given order (pinned first, then the active sort) inside each folder. */
    fun rows(folders: List<Folder>, notes: List<Note>, expanded: Set<String>): List<TreeRow> {
        val kids = children(folders)
        val ids = folders.map { it.id }.toSet()
        val byFolder = notes.groupBy { n -> n.folderId?.takeIf { it in ids } }
        val out = ArrayList<TreeRow>()
        val seen = HashSet<String>()
        fun walk(parent: String?, depth: Int) {
            for (f in kids[parent].orEmpty()) {
                if (!seen.add(f.id)) continue
                val open = f.id in expanded
                out += TreeRow.FolderLine(f, depth, open, count(folders, notes, f.id))
                if (open) walk(f.id, depth + 1)
            }
            byFolder[parent].orEmpty().forEach { out += TreeRow.NoteLine(it, depth) }
        }
        walk(null, 0)
        return out
    }

    /** "WORK / PROJECTS" for a folder id; null for the root. */
    fun path(folders: List<Folder>, id: String?): String? {
        if (id == null) return null
        val byId = folders.associateBy { it.id }
        val parts = ArrayList<String>()
        var cur = byId[id]
        var steps = 0
        while (cur != null && steps++ <= folders.size) {
            parts.add(0, cur.name)
            cur = cur.parentId?.let(byId::get)
        }
        return parts.joinToString(" / ").ifEmpty { null }
    }
}
