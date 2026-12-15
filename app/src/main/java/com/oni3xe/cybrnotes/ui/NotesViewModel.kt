package com.oni3xe.cybrnotes.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.FolderFilter
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.IoQueue
import com.oni3xe.cybrnotes.data.NoteConflictException
import com.oni3xe.cybrnotes.data.NoteErrors
import com.oni3xe.cybrnotes.data.NoteExport
import com.oni3xe.cybrnotes.data.NoteRepository
import com.oni3xe.cybrnotes.data.NoteSearch
import com.oni3xe.cybrnotes.data.NoteSort
import com.oni3xe.cybrnotes.data.NoteStoreException
import com.oni3xe.cybrnotes.data.NotesDocument
import com.oni3xe.cybrnotes.data.matchesFolder
import com.oni3xe.cybrnotes.data.sortedFolders
import com.oni3xe.cybrnotes.data.sortedNotes
import java.io.OutputStream
import java.util.UUID

/** Main list, note editor, and Settings (theme + buttons; layout v2 has no separate Customization screen). */
/** Main list, read mode ([View]), the raw editor, and Settings. */
enum class NotesScreen { List, View, Edit, Settings }

sealed class NamePrompt {
    /** New folder inside [parentId] (null: the vault root). */
    data class CreateFolder(val parentId: String? = null) : NamePrompt()
    data class RenameFolder(val id: String) : NamePrompt()
}

/** Editor buffer. [dirty] is any field differing from the last saved values. */
data class Draft(
    val id: String?,
    val title: String,
    val body: String,
    val baselineTitle: String,
    val baselineBody: String,
    val createdAt: Long?,
    val folderId: String? = null,
    val baselineFolderId: String? = null,
    val pinned: Boolean = false,
    val baselinePinned: Boolean = false,
) {
    val dirty: Boolean
        get() = title != baselineTitle ||
            body != baselineBody ||
            folderId != baselineFolderId ||
            pinned != baselinePinned
}

data class NotesUi(
    val notes: List<Note> = emptyList(),
    val folders: List<Folder> = emptyList(),
    val query: String = "",
    val filter: FolderFilter = FolderFilter.All,
    val sort: NoteSort = NoteSort.EDITED,
    val screen: NotesScreen = NotesScreen.List,
    val draft: Draft? = null,
    val pendingDeleteId: String? = null,
    val pendingDeleteFolderId: String? = null,
    val namePrompt: NamePrompt? = null,
    val promptText: String = "",
    val folderBrowser: Boolean = false,
    val movePicker: Boolean = false,
    /** Move window for a note row (long-press MOVE) or a folder (tree folder window). */
    val moveNoteId: String? = null,
    val moveFolderId: String? = null,
    /** The file shown in read mode; the editor returns here after Save or Back. */
    val viewId: String? = null,
    /** Writes still running in the background. */
    val saving: Boolean = false,
    val error: String? = null,
) {
    val visible: List<Note>
        get() = notes.filter { matchesFolder(it, filter) && NoteSearch.matches(it, query) }
}

/**
 * List, edit, search, folders, and delete. Save is explicit. Back from the editor asks before it
 * drops unsaved edits ([discardEditor]); [closeEditor] saves and leaves. A new note that is still blank is dropped. A store that failed to load is not overwritten.
 */
class NotesViewModel(
    private val repo: NoteRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val io: IoQueue = IoQueue.Direct,
) : ViewModel() {
    var state: NotesUi = NotesUi()
        private set

    private var notes: List<Note> = emptyList()
    private var folders: List<Folder> = emptyList()
    private var loaded = false
    private var pending = 0
    private var listener: ((NotesUi) -> Unit)? = null

    init {
        reload()
    }

    fun observe(onChange: ((NotesUi) -> Unit)?) {
        listener = onChange
        if (onChange != null) onChange(state)
    }

    fun setQuery(query: String) {
        publish(state.copy(query = query))
    }

    fun setFilter(filter: FolderFilter) {
        val next = when (filter) {
            is FolderFilter.Id -> if (folders.any { it.id == filter.id }) filter else FolderFilter.All
            else -> filter
        }
        publish(state.copy(filter = next, folderBrowser = false))
    }

    fun cycleSort() {
        val next = when (state.sort) {
            NoteSort.EDITED -> NoteSort.CREATED
            NoteSort.CREATED -> NoteSort.TITLE
            NoteSort.TITLE -> NoteSort.EDITED
        }
        publish(state.copy(sort = next, notes = sortedNotes(notes, next)))
    }

    fun openFolderBrowser() {
        publish(state.copy(folderBrowser = true, pendingDeleteId = null, movePicker = false))
    }

    fun closeFolderBrowser() {
        publish(state.copy(folderBrowser = false))
    }

    fun openMovePicker() {
        if (state.draft == null && state.pendingDeleteId == null) return
        publish(state.copy(movePicker = true, folderBrowser = false))
    }

    fun closeMovePicker() {
        publish(state.copy(movePicker = false))
    }

    fun beginCreate() {
        val folderId = when (val filter = state.filter) {
            is FolderFilter.Id -> filter.id
            else -> null
        }
        beginCreateIn(folderId)
    }

    /** New note in [folderId] (the tree's folder window, or the root). */
    fun beginCreateIn(folderId: String?) {
        @Suppress("NAME_SHADOWING")
        val folderId = folderId?.takeIf { id -> folders.any { it.id == id } }
        publish(
            state.copy(
                screen = NotesScreen.Edit,
                viewId = null,
                draft = Draft(null, "", "", "", "", null, folderId, folderId, false, false),
                pendingDeleteId = null,
                folderBrowser = false,
                movePicker = false,
                namePrompt = null,
            ),
        )
    }

    /** Read mode for a file (tree tap, board note card, wikilink). */
    fun openNote(id: String) {
        if (notes.none { it.id == id }) return
        publish(state.copy(screen = NotesScreen.View, viewId = id, draft = null, pendingDeleteId = null, movePicker = false, namePrompt = null))
    }

    fun closeView() {
        publish(state.copy(screen = NotesScreen.List, viewId = null))
    }

    /** EDIT in read mode: the raw editor for the viewed file. Binary files have no editor. */
    fun editViewed() {
        val id = state.viewId ?: return
        if (notes.find { it.id == id }?.binary != false) return
        beginEdit(id)
    }

    /** Runs [block] on the main thread once every store call queued so far has finished. */
    fun afterPending(block: () -> Unit) = io.run({ }) { block() }

    /** Puts back editor text kept across a pause/revoke ([com.oni3xe.cybrnotes.vault.DraftCache]). */
    fun restoreDraft(draft: Draft) {
        val known = draft.id?.let { id -> notes.find { it.id == id } }
        val folderId = draft.folderId?.takeIf { f -> folders.any { it.id == f } }
        val restored = if (known != null) {
            draft.copy(baselineTitle = known.title, baselineBody = known.body, baselinePinned = known.pinned, baselineFolderId = known.folderId, createdAt = known.createdAt, folderId = folderId)
        } else {
            draft.copy(id = null, baselineTitle = "", baselineBody = "", baselinePinned = false, baselineFolderId = folderId, folderId = folderId)
        }
        publish(state.copy(screen = NotesScreen.Edit, draft = restored, viewId = known?.id, pendingDeleteId = null, movePicker = false, namePrompt = null))
    }

    fun beginEdit(id: String) {
        val note = notes.find { it.id == id } ?: return
        if (note.binary) return
        publish(
            state.copy(
                screen = NotesScreen.Edit,
                viewId = state.viewId?.takeIf { it == id },
                draft = Draft(
                    note.id,
                    note.title,
                    note.body,
                    note.title,
                    note.body,
                    note.createdAt,
                    note.folderId,
                    note.folderId,
                    note.pinned,
                    note.pinned,
                ),
                pendingDeleteId = null,
                folderBrowser = false,
                movePicker = false,
                namePrompt = null,
            ),
        )
    }

    fun editTitle(value: String) {
        val draft = state.draft ?: return
        val cleaned = value.replace('\r', ' ').replace('\n', ' ')
        publish(state.copy(draft = draft.copy(title = cleaned)))
    }

    fun editBody(value: String) {
        val draft = state.draft ?: return
        publish(state.copy(draft = draft.copy(body = value)))
    }

    fun setPinned(pinned: Boolean) {
        val draft = state.draft ?: return
        publish(state.copy(draft = draft.copy(pinned = pinned)))
    }

    fun togglePinned(id: String) {
        if (!loaded) {
            publish(state.copy(error = NoteErrors.SAVE))
            return
        }
        val note = notes.find { it.id == id } ?: return
        val next = notes.map { if (it.id == id) it.copy(pinned = !note.pinned) else it }
        commit(nextNotes = next)
    }

    fun moveDraft(folderId: String?) {
        val draft = state.draft ?: return
        val resolved = folderId?.takeIf { id -> folders.any { it.id == id } }
        publish(state.copy(draft = draft.copy(folderId = resolved), movePicker = false))
    }

    fun moveNote(id: String, folderId: String?) {
        if (!loaded) {
            publish(state.copy(error = NoteErrors.SAVE))
            return
        }
        if (notes.none { it.id == id }) return
        val resolved = folderId?.takeIf { fid -> folders.any { it.id == fid } }
        val next = notes.map { if (it.id == id) it.copy(folderId = resolved) else it }
        commit(nextNotes = next) { ui ->
            val draft = ui.draft
            ui.copy(
                movePicker = false,
                moveNoteId = null,
                draft = if (draft?.id == id) draft.copy(folderId = resolved, baselineFolderId = resolved) else draft,
            )
        }
    }

    /**
     * Writes the draft when it changed. Blank new notes are not created. [onDone] gets whether the
     * write went through; the return value is that result when the store is synchronous (tests),
     * else true once the write is queued. Text typed while the write runs stays dirty.
     */
    fun save(onDone: (Boolean) -> Unit = {}): Boolean {
        val draft = state.draft ?: return true.also { onDone(true) }
        if (draft.id == null && draft.title.isBlank() && draft.body.isBlank()) return true.also { onDone(true) }
        if (!draft.dirty) return true.also { onDone(true) }
        if (!loaded) {
            publish(state.copy(error = NoteErrors.SAVE))
            onDone(false)
            return false
        }
        val now = clock()
        val id = draft.id ?: newId()
        val created = draft.createdAt ?: now
        val folderId = draft.folderId?.takeIf { fid -> folders.any { it.id == fid } }
        val prior = notes.find { it.id == id }
        val note = Note(id, draft.title, draft.body, created, now, folderId, draft.pinned, prior?.ext ?: "md", false, prior?.crlf ?: false)
        val next = notes.filter { it.id != id } + note
        // The id is fixed now, so a second SAVE while this one runs updates the same file.
        if (draft.id == null) publish(state.copy(draft = draft.copy(id = id, createdAt = created)))
        var result = true
        commit(nextNotes = next, done = { ok -> result = ok; onDone(ok) }) { ui ->
            val cur = ui.draft
            ui.copy(
                draft = if (cur?.id == id) {
                    cur.copy(
                        baselineTitle = draft.title,
                        baselineBody = draft.body,
                        createdAt = created,
                        folderId = if (cur.folderId == draft.folderId) folderId else cur.folderId,
                        baselineFolderId = folderId,
                        baselinePinned = draft.pinned,
                    )
                } else {
                    cur
                },
            )
        }
        return result
    }

    /** Save from the editor dock: write, then back to read mode (or the list for a file never opened there). */
    fun saveAndView() {
        save { ok ->
            val id = state.draft?.id
            if (ok && id != null && state.screen == NotesScreen.Edit && state.draft?.dirty == false) {
                publish(state.copy(screen = NotesScreen.View, viewId = id, draft = null, movePicker = false))
            }
        }
    }

    /** Autosave, then return to read mode or the list. Stays on the editor when the write fails. */
    fun closeEditor() {
        save { ok ->
            if (ok) publish(state.copy(screen = returnScreen(), draft = null, pendingDeleteId = null, movePicker = false))
        }
    }

    private fun returnScreen(): NotesScreen = if (state.viewId != null && notes.any { it.id == state.viewId }) NotesScreen.View else NotesScreen.List

    /**
     * Back from the editor (layout v2): leaves without writing. The dock's Back guard calls this
     * at once when the draft is clean and only after DISCARD when it is dirty; SAVE writes.
     */
    fun discardEditor() {
        publish(state.copy(screen = returnScreen(), draft = null, pendingDeleteId = null, movePicker = false))
    }

    fun openSettings() {
        publish(state.copy(screen = NotesScreen.Settings, pendingDeleteId = null, folderBrowser = false, movePicker = false))
    }

    fun closeSettings() {
        publish(state.copy(screen = NotesScreen.List))
    }

    fun requestDelete(id: String) {
        if (notes.none { it.id == id }) return
        publish(state.copy(pendingDeleteId = id, folderBrowser = false, movePicker = false))
    }

    fun cancelDelete() {
        publish(state.copy(pendingDeleteId = null))
    }

    fun confirmDelete() {
        val id = state.pendingDeleteId ?: return
        if (!loaded) {
            publish(state.copy(error = NoteErrors.SAVE))
            return
        }
        val next = notes.filter { it.id != id }
        val editingThis = state.draft?.id == id || state.viewId == id
        commit(nextNotes = next) { ui ->
            ui.copy(
                pendingDeleteId = null,
                movePicker = false,
                draft = if (editingThis) null else ui.draft,
                viewId = if (editingThis) null else ui.viewId,
                screen = if (editingThis) NotesScreen.List else ui.screen,
            )
        }
    }

    fun openMoveNote(id: String) {
        if (notes.none { it.id == id }) return
        publish(state.copy(moveNoteId = id, moveFolderId = null, movePicker = false))
    }

    fun openMoveFolder(id: String) {
        if (folders.none { it.id == id }) return
        publish(state.copy(moveFolderId = id, moveNoteId = null, movePicker = false))
    }

    fun closeMove() {
        publish(state.copy(moveNoteId = null, moveFolderId = null, movePicker = false))
    }

    /** Folders [id] may move into: not itself and not anything inside it. */
    fun moveTargets(id: String): List<Folder> = folders.filter { f -> !isInside(f.id, id) }

    private fun isInside(candidate: String?, ancestor: String): Boolean {
        var cur = candidate
        var steps = 0
        while (cur != null && steps++ <= folders.size) {
            if (cur == ancestor) return true
            cur = folders.find { it.id == cur }?.parentId
        }
        return false
    }

    fun moveFolder(id: String, parentId: String?) {
        if (!loaded) {
            publish(state.copy(error = NoteErrors.SAVE))
            return
        }
        val folder = folders.find { it.id == id } ?: return
        val target = parentId?.takeIf { p -> folders.any { it.id == p } }
        if (target != null && isInside(target, id)) return
        if (folder.parentId == target) {
            closeMove()
            return
        }
        val now = clock()
        commit(nextFolders = folders.map { if (it.id == id) it.copy(parentId = target, updatedAt = now) else it }) { ui ->
            ui.copy(moveFolderId = null)
        }
    }

    fun beginCreateFolder() = beginCreateFolder(null)

    fun beginCreateFolder(parentId: String?) {
        publish(
            state.copy(
                namePrompt = NamePrompt.CreateFolder(parentId?.takeIf { p -> folders.any { it.id == p } }),
                promptText = "",
                folderBrowser = false,
                pendingDeleteId = null,
            ),
        )
    }

    fun beginRenameFolder() {
        beginRenameFolder((state.filter as? FolderFilter.Id)?.id ?: return)
    }

    fun beginRenameFolder(id: String) {
        val folder = folders.find { it.id == id } ?: return
        publish(
            state.copy(
                namePrompt = NamePrompt.RenameFolder(id),
                promptText = folder.name,
                folderBrowser = false,
                pendingDeleteId = null,
            ),
        )
    }

    fun editPrompt(value: String) {
        if (state.namePrompt == null) return
        publish(state.copy(promptText = value.replace('\r', ' ').replace('\n', ' ')))
    }

    fun cancelPrompt() {
        publish(state.copy(namePrompt = null, promptText = ""))
    }

    fun confirmPrompt() {
        val prompt = state.namePrompt ?: return
        val name = state.promptText.trim()
        if (name.isEmpty()) {
            publish(state.copy(error = NoteErrors.FOLDER_NAME))
            return
        }
        if (!loaded) {
            publish(state.copy(error = NoteErrors.SAVE))
            return
        }
        when (prompt) {
            is NamePrompt.CreateFolder -> {
                val id = newId()
                val now = clock()
                val parent = prompt.parentId?.takeIf { p -> folders.any { it.id == p } }
                commit(nextFolders = folders + Folder(id, name, now, now, parent)) { ui ->
                    ui.copy(namePrompt = null, promptText = "", filter = if (parent == null) FolderFilter.Id(id) else ui.filter)
                }
            }
            is NamePrompt.RenameFolder -> {
                if (folders.none { it.id == prompt.id }) return
                val now = clock()
                commit(
                    nextFolders = folders.map { if (it.id == prompt.id) it.copy(name = name, updatedAt = now) else it },
                ) { ui ->
                    ui.copy(namePrompt = null, promptText = "")
                }
            }
        }
    }

    fun requestDeleteFolder() {
        requestDeleteFolder((state.filter as? FolderFilter.Id)?.id ?: return)
    }

    fun requestDeleteFolder(id: String) {
        if (folders.none { it.id == id }) return
        publish(state.copy(pendingDeleteFolderId = id, folderBrowser = false, pendingDeleteId = null))
    }

    fun cancelDeleteFolder() {
        publish(state.copy(pendingDeleteFolderId = null))
    }

    fun confirmDeleteFolder() {
        val id = state.pendingDeleteFolderId ?: return
        if (!loaded) {
            publish(state.copy(error = NoteErrors.SAVE))
            return
        }
        // Notes and subfolders move up one level (to the vault root for a top-level folder); nothing is deleted.
        val up = folders.find { it.id == id }?.parentId
        val nextNotes = notes.map { if (it.folderId == id) it.copy(folderId = up) else it }
        val nextFolders = folders.filter { it.id != id }.map { if (it.parentId == id) it.copy(parentId = up) else it }
        val filter = if (state.filter == FolderFilter.Id(id)) FolderFilter.Unfiled else state.filter
        commit(nextNotes = nextNotes, nextFolders = nextFolders) { ui ->
            val draft = ui.draft
            ui.copy(
                pendingDeleteFolderId = null,
                filter = filter,
                draft = if (draft?.folderId == id) {
                    draft.copy(folderId = up, baselineFolderId = if (draft.baselineFolderId == id) up else draft.baselineFolderId)
                } else {
                    draft
                },
            )
        }
    }

    fun exportSnapshot(): NotesDocument? = if (loaded) NotesDocument(folders, notes) else null

    fun noteById(id: String): Note? = notes.find { it.id == id }

    /**
     * Notes for the Boards seed: the three most recently edited notes, after creating samples from
     * [samples] until there are three. Returns null when the store is not loaded or the save fails.
     */
    fun ensureSampleNotes(samples: List<Pair<String, String>>, onDone: (List<Note>?) -> Unit = {}): List<Note>? {
        if (!loaded) return null.also { onDone(null) }
        val pick = { notes.filter { it.isMarkdown }.sortedByDescending { it.updatedAt }.take(3) }
        val missing = (3 - notes.count { it.isMarkdown }).coerceAtLeast(0)
        if (missing == 0) return pick().also(onDone)
        val now = clock()
        val created = samples.take(missing).mapIndexed { i, (title, body) ->
            Note(newId(), title, body, now + i, now + i)
        }
        var result: List<Note>? = null
        commit(nextNotes = notes + created, done = { ok -> result = if (ok) pick() else null; onDone(result) })
        return result
    }

    fun writeAllZip(out: OutputStream): Boolean {
        val document = exportSnapshot()
        if (document == null) {
            publish(state.copy(error = NoteErrors.EXPORT))
            return false
        }
        return try {
            NoteExport.writeZip(document, out)
            true
        } catch (_: Exception) {
            publish(state.copy(error = NoteErrors.EXPORT))
            false
        }
    }

    fun writeNoteTxt(id: String, out: OutputStream): Boolean {
        val note = notes.find { it.id == id }
        if (note == null || !loaded) {
            publish(state.copy(error = NoteErrors.EXPORT))
            return false
        }
        return try {
            NoteExport.writeTxt(note, out)
            true
        } catch (_: Exception) {
            publish(state.copy(error = NoteErrors.EXPORT))
            false
        }
    }

    fun exportFailed() {
        publish(state.copy(error = NoteErrors.EXPORT))
    }

    fun dismissError() {
        if (state.error != null) publish(state.copy(error = null))
    }

    /**
     * Rescan (app resume, pull to refresh, after a conflict). An open editor keeps unsaved edits;
     * a clean editor picks up the file's new text. A filter or picker pointing at something that
     * went away falls back.
     */
    fun refresh() = reload(keepError = false)

    private fun reload(keepError: Boolean = false, then: () -> Unit = {}) {
        io.run({ repo.load() }) { result ->
            result.onSuccess { document -> applyLoaded(document, keepError) }
            result.onFailure { e ->
                loaded = false
                notes = emptyList()
                folders = emptyList()
                publish(state.copy(notes = emptyList(), folders = emptyList(), error = (e as? NoteStoreException)?.message ?: NoteErrors.READ))
            }
            then()
        }
    }

    private fun applyLoaded(document: NotesDocument, keepError: Boolean) {
        notes = document.notes
        folders = document.folders
        loaded = true
        val draft = state.draft?.let { d ->
            val n = d.id?.let { id -> notes.find { it.id == id } } ?: return@let d
            val folderId = if (d.folderId == d.baselineFolderId) n.folderId else d.folderId?.takeIf { f -> folders.any { it.id == f } }
            if (d.dirty) {
                d.copy(folderId = folderId, baselineFolderId = n.folderId)
            } else {
                d.copy(title = n.title, body = n.body, baselineTitle = n.title, baselineBody = n.body, folderId = n.folderId, baselineFolderId = n.folderId, pinned = n.pinned, baselinePinned = n.pinned, createdAt = n.createdAt)
            }
        }
        val filter = (state.filter as? FolderFilter.Id)?.let { f -> if (folders.any { it.id == f.id }) f else FolderFilter.All } ?: state.filter
        publish(
            state.copy(
                notes = sortedNotes(notes, state.sort),
                folders = sortedFolders(folders),
                draft = draft,
                filter = filter,
                moveNoteId = state.moveNoteId?.takeIf { id -> notes.any { it.id == id } },
                moveFolderId = state.moveFolderId?.takeIf { id -> folders.any { it.id == id } },
                pendingDeleteId = state.pendingDeleteId?.takeIf { id -> notes.any { it.id == id } },
                error = if (keepError) state.error else null,
            ),
        )
    }

    /**
     * Writes the next document on [io]. The in-memory model moves on at once (so a second change
     * queued behind this one builds on it); the screen state ([reduce]) follows when the write is
     * done. A failed write puts back the files' real state; [done] gets the outcome.
     */
    private fun commit(
        nextNotes: List<Note> = notes,
        nextFolders: List<Folder> = folders,
        done: (Boolean) -> Unit = {},
        reduce: (NotesUi) -> NotesUi = { it },
    ): Boolean {
        val prevNotes = notes
        val prevFolders = folders
        val doc = NotesDocument(nextFolders, nextNotes)
        notes = nextNotes
        folders = nextFolders
        pending++
        if (pending == 1 && io !== IoQueue.Direct) publish(state.copy(saving = true))
        var outcome = true
        io.run({ repo.save(doc) }) { result ->
            pending--
            val e = result.exceptionOrNull()
            when {
                e == null -> {
                    publish(
                        reduce(state).copy(
                            notes = sortedNotes(notes, state.sort),
                            folders = sortedFolders(folders),
                            saving = pending > 0,
                            error = null,
                        ),
                    )
                    done(true)
                }
                e is NoteConflictException -> {
                    // Our version went to a conflict copy; show the newer file (the copy is in the list too).
                    outcome = false
                    publish(state.copy(error = e.message, saving = pending > 0))
                    reload(keepError = true) {
                        val d = state.draft
                        val fresh = d?.id?.let { id -> notes.find { it.id == id } }
                        if (fresh != null) {
                            publish(state.copy(draft = Draft(fresh.id, fresh.title, fresh.body, fresh.title, fresh.body, fresh.createdAt, fresh.folderId, fresh.folderId, fresh.pinned, fresh.pinned)))
                        }
                        done(false)
                    }
                }
                else -> {
                    outcome = false
                    if (pending == 0) {
                        notes = prevNotes
                        folders = prevFolders
                    } else {
                        reload(keepError = true)
                    }
                    publish(state.copy(error = (e as? NoteStoreException)?.message ?: NoteErrors.SAVE, saving = pending > 0))
                    done(false)
                }
            }
        }
        return outcome
    }

    private fun publish(next: NotesUi) {
        state = next
        listener?.invoke(next)
    }

    override fun onCleared() {
        listener = null
    }

    companion object {
        fun factory(repo: NoteRepository): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                if (modelClass.isAssignableFrom(NotesViewModel::class.java)) {
                    @Suppress("UNCHECKED_CAST")
                    return NotesViewModel(repo) as T
                }
                throw IllegalArgumentException("unknown model")
            }
        }
    }
}
