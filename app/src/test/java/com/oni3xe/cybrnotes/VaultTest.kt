package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.boards.BoardStore
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.boards.CanvasDoc
import com.oni3xe.cybrnotes.boards.CanvasNode
import com.oni3xe.cybrnotes.boards.NoteRefs
import com.oni3xe.cybrnotes.data.FileNoteStore
import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteConflictException
import com.oni3xe.cybrnotes.data.NoteErrors
import com.oni3xe.cybrnotes.data.NotesDocument
import com.oni3xe.cybrnotes.ui.NoteTree
import com.oni3xe.cybrnotes.ui.NotesViewModel
import com.oni3xe.cybrnotes.ui.TreeRow
import com.oni3xe.cybrnotes.vault.Frontmatter
import com.oni3xe.cybrnotes.vault.JavaVaultFs
import com.oni3xe.cybrnotes.vault.MarkdownFile
import com.oni3xe.cybrnotes.vault.VaultMigration
import com.oni3xe.cybrnotes.vault.VaultNoteStore
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** File-backed vault: .md + frontmatter, folders on disk, migration, canvas paths, external edits (JVM, temp dirs). */
class VaultTest {
    private fun dir(): File = Files.createTempDirectory("vault").toFile()
    private var ids = 0
    private fun store(root: File) = VaultNoteStore(JavaVaultFs(root)) { "gen-${++ids}" }
    private fun note(id: String, title: String, body: String = "", folder: String? = null, pinned: Boolean = false, at: Long = 1_700_000_000_000L) =
        Note(id, title, body, at, at, folder, pinned)

    /** An edit made by another app: new bytes and a clearly newer modified time. */
    private fun external(f: File, text: String) {
        val before = f.lastModified()
        f.writeText(text)
        f.setLastModified(before + 5_000)
    }

    // ---- .md + frontmatter ----

    @Test
    fun markdownAndFrontmatterRoundTripKeepingUnknownKeys() {
        val text = "---\nid: n1\ntags:\n  - work\n  - \"x: y\"\naliases: [a, b]\ncssclass: wide # comment\n---\n# Heading\n\nBody line\n---\nnot frontmatter\n"
        val md = MarkdownFile.parse(text)
        assertEquals(listOf("id", "tags", "aliases", "cssclass"), md.front!!.keys)
        assertEquals("n1", md.front!!.scalar("id"))
        assertEquals("wide", md.front!!.scalar("cssclass"))
        assertNull(md.front!!.scalar("tags"))
        assertEquals("# Heading\n\nBody line\n---\nnot frontmatter\n", md.body)
        assertEquals(text, md.render())
        // No frontmatter: the whole file is the body.
        assertEquals(MarkdownFile(null, "plain\n"), MarkdownFile.parse("plain\n"))
        assertEquals("---\nnot closed", MarkdownFile.parse("---\nnot closed").body)
        // Setting a key keeps the order of the others.
        val f = Frontmatter.parse(listOf("a: 1", "b:", "  - x", "c: 3")).with("b", "2").with("d", "4").with("a", null)
        assertEquals("b: 2\nc: 3\nd: 4", f.render())
    }

    @Test
    fun notesSaveAsTitleMdAndReloadIdentically() {
        val root = dir()
        val s = store(root)
        val notes = listOf(
            note("a", "Groceries", "milk\neggs\n", pinned = true),
            note("b", "a/b: c?", "odd chars"),
            note("c", "", "no title"),
            note("d", "Groceries", "same title"),
            note("e", "  ", "blank title"),
        )
        s.save(NotesDocument(emptyList(), notes))
        val names = root.list()!!.filter { it.endsWith(".md") }.sorted()
        assertEquals(listOf("Groceries 2.md", "Groceries.md", "Untitled 2.md", "Untitled.md", "a_b_ c.md"), names)
        val g = File(root, "Groceries.md").readText()
        assertTrue(g, g.startsWith("---\nid: a\ncreated: 2023-11-14T22:13:20Z\npinned: true\n---\nmilk\neggs\n"))
        assertFalse("title only when it is not the file name", "title:" in g)
        assertTrue(File(root, "a_b_ c.md").readText().contains("title: \"a/b: c?\""))
        assertTrue(File(root, "Groceries 2.md").readText().contains("title: \"Groceries\""))

        val loaded = store(root).load()
        assertEquals(notes.associate { it.id to Triple(it.title, it.body, it.pinned) }, loaded.notes.associate { it.id to Triple(it.title, it.body, it.pinned) })
        assertTrue(loaded.notes.all { it.createdAt == 1_700_000_000_000L })
    }

    @Test
    fun savingKeepsObsidianKeysAndOnlyTouchesChangedNotes() {
        val root = dir()
        File(root, "Ideas.md").writeText("---\ntags: [x]\nid: keep\npublish: true\n---\nfirst\n")
        File(root, "Other.md").writeText("written by obsidian, no frontmatter\n")
        val s = store(root)
        val doc = s.load()
        val otherBefore = File(root, "Other.md").let { it.readText() to it.lastModified() }
        val edited = doc.notes.map { if (it.id == "keep") it.copy(body = "second\n", pinned = true) else it }
        s.save(doc.copy(notes = edited))
        assertEquals("---\ntags: [x]\nid: keep\npublish: true\ncreated: " + File(root, "Ideas.md").readText().substringAfter("created: ").substringBefore("\n") + "\npinned: true\n---\nsecond\n", File(root, "Ideas.md").readText())
        assertEquals(otherBefore, File(root, "Other.md").let { it.readText() to it.lastModified() })
    }

    // ---- folders on disk ----

    @Test
    fun folderCreateRenameMoveDeleteHappenOnDisk() {
        val root = dir()
        val vm = NotesViewModel(store(root), newId = { "id-${++ids}" })
        vm.beginCreateFolder(null); vm.editPrompt("Work"); vm.confirmPrompt()
        val work = vm.state.folders.single().id
        vm.beginCreateFolder(work); vm.editPrompt("Projects"); vm.confirmPrompt()
        val projects = vm.state.folders.first { it.name == "Projects" }.id
        assertTrue(File(root, "Work/Projects").isDirectory)

        vm.beginCreateIn(projects); vm.editTitle("Plan"); vm.editBody("ship it"); vm.save(); vm.discardEditor()
        assertTrue(File(root, "Work/Projects/Plan.md").isFile)

        vm.beginRenameFolder(work); vm.editPrompt("Job"); vm.confirmPrompt()
        assertFalse(File(root, "Work").exists())
        assertTrue(File(root, "Job/Projects/Plan.md").isFile)

        vm.moveFolder(projects, null)
        assertTrue(File(root, "Projects/Plan.md").isFile)
        assertFalse(File(root, "Job/Projects").exists())

        val plan = vm.state.notes.single().id
        vm.moveNote(plan, work)
        assertTrue(File(root, "Job/Plan.md").isFile)
        assertFalse(File(root, "Projects/Plan.md").exists())

        // Deleting a folder moves what is inside up a level; the empty directory goes.
        vm.requestDeleteFolder(work); vm.confirmDeleteFolder()
        assertTrue(File(root, "Plan.md").isFile)
        assertFalse(File(root, "Job").exists())

        // Deleting a note moves its file to the vault's .trash.
        vm.requestDelete(plan); vm.confirmDelete()
        assertFalse(File(root, "Plan.md").exists())
        assertTrue(File(root, ".trash/Plan.md").isFile)

        // Renaming via the title renames the file.
        vm.beginCreateIn(null); vm.editTitle("Old"); vm.save()
        vm.editTitle("New"); vm.save()
        assertFalse(File(root, "Old.md").exists())
        assertTrue(File(root, "New.md").isFile)

        // A fresh store sees the same tree.
        val again = store(root).load()
        assertEquals(setOf("Projects"), again.folders.map { it.name }.toSet())
        assertEquals(setOf("New"), again.notes.map { it.title }.toSet())
    }

    @Test
    fun folderWithOtherFilesIsKeptAndTreeListsFoldersFirst() {
        val root = dir()
        File(root, "Pics").mkdirs(); File(root, "Pics/photo.png").writeBytes(byteArrayOf(1))
        File(root, "Pics/Note.md").writeText("x")
        File(root, "Boards").mkdirs(); File(root, "Boards/B.canvas").writeText("{}")
        File(root, ".obsidian").mkdirs(); File(root, ".obsidian/app.json").writeText("{}")
        File(root, "Top.md").writeText("t")
        val s = store(root)
        val doc = s.load()
        // Every folder and file is listed (Boards too); hidden ones (.obsidian) are not.
        assertEquals(setOf("Boards", "Pics"), doc.folders.map { it.name }.toSet())
        assertEquals(setOf("Note.md", "photo.png", "B.canvas", "Top.md"), doc.notes.map { if (it.isMarkdown) it.title + ".md" else it.displayName }.toSet())
        assertTrue(doc.notes.single { it.ext == "png" }.binary)
        assertEquals("{}", doc.notes.single { it.ext == "canvas" }.body)
        s.save(NotesDocument(doc.folders, doc.notes.map { if (it.isMarkdown) it.copy(folderId = null) else it }))
        assertTrue("non-note files keep the folder", File(root, "Pics/photo.png").isFile)
        assertEquals(listOf<Byte>(1), File(root, "Pics/photo.png").readBytes().toList())
        assertTrue(File(root, "Note.md").isFile)

        val folders = listOf(Folder("f1", "B", 0, 0), Folder("f2", "A", 0, 0), Folder("f3", "Inner", 0, 0, "f2"))
        val notes = listOf(note("n1", "root note"), note("n2", "in A", folder = "f2"), note("n3", "deep", folder = "f3"))
        val collapsed = NoteTree.rows(folders, notes, emptySet())
        assertEquals(listOf("f:f2", "f:f1", "n:n1"), collapsed.map { it.key })
        assertEquals(2, (collapsed[0] as TreeRow.FolderLine).count)
        val open = NoteTree.rows(folders, notes, setOf("f2", "f3"))
        assertEquals(listOf("f:f2", "f:f3", "n:n3", "n:n2", "f:f1", "n:n1"), open.map { it.key })
        assertEquals(listOf(0, 1, 2, 1, 0, 0), open.map { it.depth })
        assertEquals("A / Inner", NoteTree.path(folders, "f3"))
    }

    // ---- migration ----

    private fun legacy(): File {
        val old = dir()
        val folders = listOf(Folder("f1", "Work", 1, 1), Folder("f2", "Wo/rk", 2, 2))
        val notes = listOf(
            note("n1", "Plan", "a", "f1", pinned = true),
            note("n2", "Plan", "b", "f1"),
            note("n3", "", "untitled one"),
            note("n4", "", "untitled two"),
            note("n5", "Slash", "c", "f2"),
        )
        FileNoteStore(old).save(NotesDocument(folders, notes))
        val boards = BoardStore(old)
        boards.create("Test Board", CanvasDoc(nodes = listOf(CanvasNode.note("c1", 0, 0, 200, 100, "Work/Plan.md", "n2"))))
        File(old, "attachments").mkdirs(); File(old, "attachments/img.png").writeBytes(byteArrayOf(9, 9))
        return old
    }

    @Test
    fun migrationCopiesEverythingKeepsBackupAndIsIdempotent() {
        val old = legacy()
        val jsonBefore = File(old, "notes.json").readText()
        val root = dir()
        val r1 = VaultMigration.run(old, store(root))
        assertEquals(5, r1.notes); assertEquals(1, r1.boards); assertEquals(1, r1.attachments)
        assertEquals(jsonBefore, File(old, "notes.json").readText())
        assertTrue(File(root, "Work/Plan.md").isFile)
        assertTrue(File(root, "Work/Plan 2.md").isFile)
        assertTrue(File(root, "Untitled.md").isFile && File(root, "Untitled 2.md").isFile)
        assertTrue(File(root, "Wo_rk/Slash.md").isFile)
        assertTrue(File(root, "attachments/img.png").isFile)
        // The board's note card points at the note's real file.
        val s = store(root)
        val loaded = s.load()
        val board = CanvasDoc.decode(File(root, "Boards/Test Board.canvas").readText())
        assertEquals(s.notePaths()["n2"], board.nodes.single().file)
        assertEquals("b", NoteRefs.resolve(board.nodes.single(), loaded.notes, s.notePaths())!!.body)

        val snapshot = root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readText() }
        val r2 = VaultMigration.run(old, store(root))
        assertEquals(0, r2.notes); assertEquals(5, r2.skipped); assertEquals(0, r2.boards); assertEquals(0, r2.attachments)
        assertEquals(snapshot, root.walkTopDown().filter { it.isFile }.associate { it.relativeTo(root).path to it.readText() })
        assertEquals(5, store(root).load().notes.count { it.isMarkdown })
    }

    @Test
    fun migrationRerunAfterPartialRunAndIntoAVaultWithFiles() {
        val old = legacy()
        val root = dir()
        File(root, "Work").mkdirs()
        File(root, "Work/Plan.md").writeText("my own obsidian note\n")
        File(root, "Boards").mkdirs(); File(root, "Boards/Test Board.canvas").writeText("{\"nodes\":[],\"edges\":[]}")
        // A crash after two notes: run again.
        val s = store(root)
        val d = s.load()
        s.save(d.copy(notes = d.notes + note("n3", "", "untitled one")))
        VaultMigration.run(old, store(root))
        assertEquals("my own obsidian note\n", File(root, "Work/Plan.md").readText())
        val all = store(root).load().notes.filter { it.isMarkdown }
        assertEquals(6, all.size)
        assertEquals(1, all.count { it.id == "n3" })
        assertEquals("{\"nodes\":[],\"edges\":[]}", File(root, "Boards/Test Board.canvas").readText())
        assertTrue("a different board with the same name is kept beside it", File(root, "Boards/Test Board 2.canvas").isFile)
    }

    @Test
    fun migrationNeededOnlyOnceAndFailsSafeOnUnreadableJson() {
        val old = legacy()
        val meta = File(old, ".oninotes")
        assertTrue(VaultMigration.needed(old, meta))
        VaultMigration.markDone(meta)
        assertFalse(VaultMigration.needed(old, meta))
        val broken = dir()
        File(broken, "notes.json").writeText("{not json")
        val root = dir()
        try {
            VaultMigration.run(broken, store(root))
            fail("must throw")
        } catch (_: Exception) {
        }
        assertEquals("{not json", File(broken, "notes.json").readText())
        assertTrue(VaultMigration.needed(broken, File(broken, ".oninotes")))
    }

    // ---- canvas path resolution ----

    @Test
    fun boardsLiveInTheVaultAndNoteCardsResolveByIdOrPath() {
        val root = dir()
        val s = store(root)
        s.save(NotesDocument(listOf(Folder("f", "Ideas", 0, 0)), listOf(note("n1", "Alpha", "a", "f"), note("n2", "Beta", "b"))))
        val boards = BoardStore(JavaVaultFs(root), File(dir(), "meta"))
        val doc = CanvasDoc(
            nodes = listOf(
                CanvasNode.note("byId", 0, 0, 100, 100, "stale/Alpha.md", "n1"),
                CanvasNode.create("byPath", "file", 200, 0, 100, 100, "file" to com.oni3xe.cybrnotes.boards.Json.Str("Beta.md")),
                CanvasNode.create("gone", "file", 400, 0, 100, 100, "file" to com.oni3xe.cybrnotes.boards.Json.Str("Nope.md")),
            ),
        )
        boards.create("Map", doc)
        assertTrue(File(root, "Boards/Map.canvas").isFile)
        val loaded = s.load()
        val notes = loaded.notes
        val paths = s.notePaths()
        assertEquals("Ideas/Alpha.md", paths["n1"])
        assertEquals("n1", NoteRefs.resolve(doc.nodes[0], notes, paths)!!.id)
        assertEquals("n2", NoteRefs.resolve(doc.nodes[1], notes, paths)!!.id)
        assertNull("missing file shows the missing state", NoteRefs.resolve(doc.nodes[2], notes, paths))

        // Renaming a note rewrites the card path in boards that are not open.
        // The tree lists the board file too; a save keeps it (it is in the document).
        s.save(NotesDocument(loaded.folders, notes.map { if (it.id == "n1") it.copy(title = "Alpha prime") else it }))
        assertTrue(File(root, "Boards/Map.canvas").isFile)
        val vm = BoardsViewModel(boards)
        assertEquals(1, vm.syncAllNotePaths(s.notePaths()))
        assertEquals("Ideas/Alpha prime.md", CanvasDoc.decode(File(root, "Boards/Map.canvas").readText()).nodes[0].file)
        assertEquals(0, vm.syncAllNotePaths(s.notePaths()))
        // Images are read through the vault.
        val rel = boards.importImage(byteArrayOf(1, 2, 3).inputStream(), "png")
        assertTrue(rel.startsWith("attachments/"))
        assertEquals(listOf<Byte>(1, 2, 3), boards.readFile(rel)!!.toList())
    }

    // ---- external changes ----

    @Test
    fun externalEditsRenamesAndDeletesArePickedUp() {
        val root = dir()
        val vm = NotesViewModel(store(root), newId = { "id-${++ids}" })
        vm.beginCreateIn(null); vm.editTitle("Log"); vm.editBody("one"); vm.save(); vm.discardEditor()
        val id = vm.state.notes.single().id
        val f = File(root, "Log.md")
        external(f, f.readText().replace("one", "two"))
        File(root, "New from Obsidian.md").writeText("hello")
        vm.refresh()
        assertEquals("two", vm.state.notes.first { it.id == id }.body)
        assertTrue(vm.state.notes.any { it.title == "New from Obsidian" })

        // Renamed outside the app: the id in the frontmatter keeps it the same note.
        File(root, "Archive").mkdirs()
        assertTrue(f.renameTo(File(root, "Archive/Log renamed.md")))
        vm.refresh()
        val moved = vm.state.notes.first { it.id == id }
        assertEquals("Log renamed", moved.title)
        assertEquals("Archive", vm.state.folders.first { it.id == moved.folderId }.name)

        // The open editor keeps working when its file disappears; saving writes it again.
        vm.beginEdit(id); vm.editBody("three")
        File(root, "Archive/Log renamed.md").delete()
        vm.refresh()
        assertNotNull(vm.state.draft)
        assertTrue(vm.save())
        assertTrue(File(root, "Archive/Log renamed.md").readText().endsWith("three"))
    }

    @Test
    fun newerExternalEditIsNeverOverwritten() {
        val root = dir()
        val vm = NotesViewModel(store(root), newId = { "id-${++ids}" })
        vm.beginCreateIn(null); vm.editTitle("Shared"); vm.editBody("base"); vm.save()
        val f = File(root, "Shared.md")
        external(f, f.readText().replace("base", "theirs"))
        vm.editBody("mine")
        assertFalse(vm.save())
        assertEquals(NoteErrors.CONFLICT, vm.state.error)
        assertTrue(f.readText().endsWith("theirs"))
        val copy = File(root, "Shared (conflict).md")
        assertTrue(copy.readText().endsWith("mine"))
        // The editor now shows the newer file; both notes are in the list.
        assertEquals("theirs", vm.state.draft!!.body)
        assertEquals(2, vm.state.notes.size)
        assertEquals(2, vm.state.notes.map { it.id }.toSet().size)
    }

    @Test
    fun conflictIsThrownByTheStoreWhenFileChangedSinceRead() {
        val root = dir()
        val s = store(root)
        s.save(NotesDocument(emptyList(), listOf(note("x", "X", "1"))))
        external(File(root, "X.md"), "---\nid: x\n---\nexternal")
        try {
            s.save(NotesDocument(emptyList(), listOf(note("x", "X", "2"))))
            fail("expected conflict")
        } catch (_: NoteConflictException) {
        }
        assertEquals("---\nid: x\n---\nexternal", File(root, "X.md").readText())
    }

    @Test
    fun duplicateIdsFromCopiedFilesGetTheirOwnId() {
        val root = dir()
        File(root, "A.md").writeText("---\nid: same\n---\na")
        File(root, "B.md").writeText("---\nid: same\n---\nb")
        val notes = store(root).load().notes
        assertEquals(2, notes.map { it.id }.toSet().size)
    }
}
