package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.FolderFilter
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteErrors
import com.oni3xe.cybrnotes.data.NoteExport
import com.oni3xe.cybrnotes.data.NoteRepository
import com.oni3xe.cybrnotes.data.NoteSort
import com.oni3xe.cybrnotes.data.NoteStoreException
import com.oni3xe.cybrnotes.data.NotesDocument
import com.oni3xe.cybrnotes.ui.NotesScreen
import com.oni3xe.cybrnotes.ui.NotesViewModel
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesViewModelTest {
    @Test
    fun listIsNewestEditedFirst() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreate()
        vm.editTitle("first")
        assertTrue(vm.save())
        vm.closeEditor()
        vm.beginCreate()
        vm.editTitle("second")
        vm.closeEditor()
        assertEquals(listOf("second", "first"), vm.state.visible.map { it.title })
        assertEquals(NotesScreen.List, vm.state.screen)
    }

    @Test
    fun editingMovesTheNoteToTheTopAndKeepsCreatedAt() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreate()
        vm.editTitle("older")
        vm.editBody("body")
        vm.save()
        val created = vm.state.notes.single().createdAt
        vm.closeEditor()
        vm.beginCreate()
        vm.editTitle("newer")
        vm.save()
        vm.closeEditor()
        vm.beginEdit(vm.state.notes.first { it.title == "older" }.id)
        vm.editBody("changed")
        assertTrue(vm.state.draft!!.dirty)
        assertTrue(vm.save())
        assertFalse(vm.state.draft!!.dirty)
        assertEquals(NotesScreen.Edit, vm.state.screen)
        assertEquals(listOf("older", "newer"), vm.state.notes.map { it.title })
        assertEquals(created, vm.state.notes.first().createdAt)
        assertTrue(vm.state.notes.first().updatedAt > vm.state.notes.last().updatedAt)
    }

    @Test
    fun cleanSaveDoesNotWriteAgain() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreate()
        vm.editTitle("kept")
        vm.save()
        val writes = repo.writes
        assertTrue(vm.save())
        assertEquals(writes, repo.writes)
    }

    @Test
    fun blankNewNoteIsDropped() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreate()
        vm.closeEditor()
        assertEquals(emptyList<Note>(), vm.state.notes)
        assertEquals(0, repo.writes)
        assertEquals(NotesScreen.List, vm.state.screen)
    }

    @Test
    fun leavingADirtyEditorAutosaves() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreate()
        vm.editTitle("from back")
        vm.editBody("text")
        vm.closeEditor()
        assertEquals("from back", repo.notes.single().title)
        assertEquals("text", repo.notes.single().body)
        assertNull(vm.state.draft)
    }

    @Test
    fun titleNewlinesBecomeSpaces() {
        val vm = model(MemoryNotes())
        vm.beginCreate()
        vm.editTitle("a\nb\rc")
        assertEquals("a b c", vm.state.draft!!.title)
    }

    @Test
    fun deleteAsksFirst() {
        val repo = MemoryNotes(listOf(Note("n1", "keep", "body", 1, 5)))
        val vm = model(repo)
        vm.requestDelete("missing")
        assertNull(vm.state.pendingDeleteId)
        vm.requestDelete("n1")
        assertEquals("n1", vm.state.pendingDeleteId)
        assertEquals(1, repo.notes.size)
        vm.cancelDelete()
        assertNull(vm.state.pendingDeleteId)
        assertEquals(1, repo.notes.size)
        vm.requestDelete("n1")
        vm.confirmDelete()
        assertTrue(repo.notes.isEmpty())
        assertTrue(vm.state.notes.isEmpty())
        assertNull(vm.state.pendingDeleteId)
    }

    @Test
    fun deletingTheOpenNoteClosesTheEditor() {
        val repo = MemoryNotes(listOf(Note("n1", "open", "body", 1, 5)))
        val vm = model(repo)
        vm.beginEdit("n1")
        vm.requestDelete("n1")
        vm.confirmDelete()
        assertEquals(NotesScreen.List, vm.state.screen)
        assertNull(vm.state.draft)
        assertTrue(vm.state.notes.isEmpty())
    }

    @Test
    fun searchFiltersTitleAndBody() {
        val repo = MemoryNotes(
            listOf(
                Note("a", "Café notes", "plain", 1, 30),
                Note("b", "other", "find the résumé", 1, 20),
                Note("c", "skip", "nope", 1, 10),
            ),
        )
        val vm = model(repo)
        vm.setQuery("CAFE")
        assertEquals(listOf("a"), vm.state.visible.map { it.id })
        vm.setQuery("resume")
        assertEquals(listOf("b"), vm.state.visible.map { it.id })
        vm.setQuery("")
        assertEquals(listOf("a", "b", "c"), vm.state.visible.map { it.id })
    }

    @Test
    fun failedSaveStaysOnTheDraftAndKeepsThePreviousFile() {
        val repo = MemoryNotes(listOf(Note("n1", "old", "body", 1, 5)))
        repo.failWrite = true
        val vm = model(repo)
        vm.beginEdit("n1")
        vm.editTitle("new")
        assertFalse(vm.save())
        assertEquals(NoteErrors.SAVE, vm.state.error)
        assertEquals(NotesScreen.Edit, vm.state.screen)
        assertEquals("old", repo.notes.single().title)
        assertEquals("new", vm.state.draft!!.title)
        vm.closeEditor()
        assertEquals(NotesScreen.Edit, vm.state.screen)
    }

    @Test
    fun unreadableStoreIsNotOverwritten() {
        val repo = MemoryNotes()
        repo.failRead = true
        val vm = model(repo)
        assertEquals(NoteErrors.READ, vm.state.error)
        vm.beginCreate()
        vm.editTitle("should not land")
        assertFalse(vm.save())
        assertEquals(0, repo.writes)
        assertEquals(NoteErrors.SAVE, vm.state.error)
    }

    @Test
    fun corruptFileSurvivesASaveAttempt() {
        val folder = java.nio.file.Files.createTempDirectory("cybr-notes-vm").toFile()
        try {
            val secret = "do-not-echo-this-body"
            val file = java.io.File(folder, "notes.json")
            file.writeText("{\"v\":1,\"oops\":\"$secret\"")
            val vm = NotesViewModel(com.oni3xe.cybrnotes.data.FileNoteStore(folder), clock = { 5L }, newId = { "x" })
            assertEquals(NoteErrors.READ, vm.state.error)
            vm.beginCreate()
            vm.editBody(secret)
            assertFalse(vm.save())
            assertEquals("{\"v\":1,\"oops\":\"$secret\"", file.readText())
            assertEquals(listOf("notes.json"), folder.list()?.sorted())
            assertFalse(vm.state.error!!.contains(secret))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun foldersCanBeCreatedRenamedAndDeletedWithoutLosingNotes() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreateFolder()
        vm.editPrompt("Work")
        vm.confirmPrompt()
        assertEquals("Work", repo.folders.single().name)
        val work = repo.folders.single().id
        assertEquals(FolderFilter.Id(work), vm.state.filter)
        vm.beginCreate()
        vm.editTitle("in work")
        vm.closeEditor()
        assertEquals(work, repo.notes.single().folderId)
        vm.beginRenameFolder()
        vm.editPrompt("Jobs")
        vm.confirmPrompt()
        assertEquals("Jobs", repo.folders.single().name)
        assertEquals("in work", repo.notes.single().title)
        vm.requestDeleteFolder()
        assertEquals(work, vm.state.pendingDeleteFolderId)
        vm.cancelDeleteFolder()
        assertEquals(1, repo.notes.size)
        vm.requestDeleteFolder()
        vm.confirmDeleteFolder()
        assertTrue(repo.folders.isEmpty())
        assertEquals(null, repo.notes.single().folderId)
        assertEquals(FolderFilter.Unfiled, vm.state.filter)
        assertEquals("in work", repo.notes.single().title)
    }

    @Test
    fun blankFolderNameIsRejected() {
        val vm = model(MemoryNotes())
        vm.beginCreateFolder()
        vm.editPrompt("   ")
        vm.confirmPrompt()
        assertEquals(NoteErrors.FOLDER_NAME, vm.state.error)
        assertTrue(vm.state.folders.isEmpty())
        assertTrue(vm.state.namePrompt != null)
    }

    @Test
    fun notesCanMoveBetweenFoldersAndAllNotesShowsEverything() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreateFolder()
        vm.editPrompt("A")
        vm.confirmPrompt()
        val a = repo.folders.single().id
        vm.beginCreateFolder()
        vm.editPrompt("B")
        vm.confirmPrompt()
        val b = repo.folders.first { it.name == "B" }.id
        vm.setFilter(FolderFilter.Id(a))
        vm.beginCreate()
        vm.editTitle("one")
        vm.closeEditor()
        vm.moveNote(repo.notes.single().id, b)
        assertEquals(b, repo.notes.single().folderId)
        vm.setFilter(FolderFilter.Id(a))
        assertTrue(vm.state.visible.isEmpty())
        vm.setFilter(FolderFilter.Id(b))
        assertEquals(listOf("one"), vm.state.visible.map { it.title })
        vm.setFilter(FolderFilter.All)
        assertEquals(listOf("one"), vm.state.visible.map { it.title })
        vm.setFilter(FolderFilter.Unfiled)
        assertTrue(vm.state.visible.isEmpty())
        vm.moveNote(repo.notes.single().id, null)
        assertEquals(1, vm.state.visible.size)
    }

    @Test
    fun pinStaysOnTopAcrossSorts() {
        val repo = MemoryNotes(
            listOf(
                Note("a", "alpha", "x", 10, 30),
                Note("b", "beta", "y", 20, 20),
                Note("c", "gamma", "z", 30, 10),
            ),
        )
        val vm = model(repo)
        assertEquals(listOf("a", "b", "c"), vm.state.visible.map { it.id })
        vm.togglePinned("c")
        assertEquals(listOf("c", "a", "b"), vm.state.visible.map { it.id })
        vm.cycleSort()
        assertEquals(NoteSort.CREATED, vm.state.sort)
        assertEquals(listOf("c", "b", "a"), vm.state.visible.map { it.id })
        vm.cycleSort()
        assertEquals(NoteSort.TITLE, vm.state.sort)
        assertEquals(listOf("c", "a", "b"), vm.state.visible.map { it.id })
        assertTrue(repo.notes.first { it.id == "c" }.pinned)
        val updated = repo.notes.first { it.id == "c" }.updatedAt
        assertEquals(10L, updated)
    }

    @Test
    fun newNoteInAFolderStaysThereAndPinMarksDirty() {
        val repo = MemoryNotes(initialFolders = listOf(Folder("f", "Work", 1, 1)))
        val vm = model(repo)
        vm.setFilter(FolderFilter.Id("f"))
        vm.beginCreate()
        assertEquals("f", vm.state.draft!!.folderId)
        vm.editTitle("kept")
        vm.setPinned(true)
        assertTrue(vm.state.draft!!.dirty)
        vm.closeEditor()
        val note = repo.notes.single()
        assertEquals("f", note.folderId)
        assertTrue(note.pinned)
    }

    @Test
    fun zipAndTxtExportGoThroughTheViewModel() {
        val repo = MemoryNotes(
            listOf(Note("n1", "Hello", "world", 1, 2, "f", false)),
            listOf(Folder("f", "Work", 1, 1)),
        )
        val vm = model(repo)
        val zip = ByteArrayOutputStream()
        assertTrue(vm.writeAllZip(zip))
        val txt = ByteArrayOutputStream()
        assertTrue(vm.writeNoteTxt("n1", txt))
        assertEquals("world", txt.toString(Charsets.UTF_8))
        assertEquals("Hello.txt", NoteExport.suggestedTxtName(repo.notes.single()))
        repo.failRead = false
        val empty = MemoryNotes()
        empty.failRead = true
        val broken = model(empty)
        val fail = ByteArrayOutputStream()
        assertFalse(broken.writeAllZip(fail))
        assertEquals(NoteErrors.EXPORT, broken.state.error)
    }

    private var time = 1_000L

    @Test
    fun discardEditorLeavesWithoutWriting() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreate()
        vm.editTitle("kept")
        assertTrue(vm.save())
        val writes = repo.writes
        vm.editBody("dropped")
        assertTrue(vm.state.draft!!.dirty)
        vm.discardEditor()
        assertEquals(NotesScreen.List, vm.state.screen)
        assertNull(vm.state.draft)
        assertEquals(writes, repo.writes)
        assertEquals("", vm.state.notes.single().body)
    }

    @Test
    fun discardEditorDropsAnUnsavedNewNote() {
        val repo = MemoryNotes()
        val vm = model(repo)
        vm.beginCreate()
        vm.editTitle("never saved")
        vm.discardEditor()
        assertEquals(NotesScreen.List, vm.state.screen)
        assertTrue(vm.state.notes.isEmpty())
        assertEquals(0, repo.writes)
    }

    @Test
    fun settingsOpensAndCloses() {
        val vm = model(MemoryNotes())
        vm.openSettings()
        assertEquals(NotesScreen.Settings, vm.state.screen)
        vm.closeSettings()
        assertEquals(NotesScreen.List, vm.state.screen)
    }

    private fun model(repo: MemoryNotes): NotesViewModel {
        var n = 0
        return NotesViewModel(repo, clock = { time += 1_000L; time }, newId = { "id-${++n}" })
    }

    internal class MemoryNotes(
        initial: List<Note> = emptyList(),
        initialFolders: List<Folder> = emptyList(),
    ) : NoteRepository {
        var notes: List<Note> = initial
        var folders: List<Folder> = initialFolders
        var writes: Int = 0
        var failRead: Boolean = false
        var failWrite: Boolean = false

        override fun load(): NotesDocument {
            if (failRead) throw NoteStoreException(NoteErrors.READ)
            return NotesDocument(folders, notes)
        }

        override fun save(document: NotesDocument) {
            writes += 1
            if (failWrite) throw NoteStoreException(NoteErrors.SAVE)
            this.folders = document.folders
            this.notes = document.notes
        }
    }
}
