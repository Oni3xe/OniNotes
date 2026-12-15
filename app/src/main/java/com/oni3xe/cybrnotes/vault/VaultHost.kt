package com.oni3xe.cybrnotes.vault

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.oni3xe.cybrnotes.boards.BoardStore
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.ui.NotesViewModel
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the app shows before (or instead of) the notes: the vault picker, or the opened vault. */
sealed interface VaultState {
    data object Opening : VaultState

    /** [lost] is the previous vault's label when access to it went away; [error] a fixed message. */
    data class NeedsPick(val lost: String?, val legacyNotes: Int, val legacyBoards: Int, val error: String? = null) : VaultState

    data class Ready(val label: String, val store: VaultNoteStore, val notes: NotesViewModel, val boards: BoardsViewModel) : VaultState
}

/**
 * Owns the vault: the tree URI the user picked (SAF, persisted permission, no storage permission),
 * the one-time migration of the old app-private data, and the note/board models on top. Survives
 * rotation. App-only state stays private in `filesDir/notes/.oninotes` (seeded marker, board view
 * settings, migration marker); the old `filesDir/notes/notes.json` is left as a backup.
 */
class VaultHost(app: Application) : AndroidViewModel(app) {
    var state: VaultState by mutableStateOf(VaultState.Opening)
        private set

    private val prefs = app.getSharedPreferences("vault", Application.MODE_PRIVATE)
    private val legacyDir = File(app.filesDir, "notes")
    private val metaDir = File(legacyDir, ".oninotes")
    private var started = false
    private val io = BackgroundIo()
    private val drafts = DraftCache(File(metaDir, "draft.properties"))

    val savedUri: Uri? get() = prefs.getString(KEY_URI, null)?.toUri()

    /** Where the picker opens: the current vault, else the suggested Documents/OniNotes. */
    fun pickerStart(): Uri = savedUri?.let { tree ->
        runCatching { DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree)) }.getOrNull()
    } ?: SUGGESTED

    fun start() {
        if (started) return
        started = true
        val uri = savedUri
        if (uri == null) needsPick(lost = null) else open(uri)
    }

    /** Result of the system folder picker; null (backed out) keeps the current state. */
    fun onPicked(uri: Uri?) {
        if (uri == null) return
        val resolver = getApplication<Application>().contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.takePersistableUriPermission(uri, flags)
        } catch (_: SecurityException) {
            needsPick(lost = null, error = NO_ACCESS)
            return
        }
        val old = savedUri
        prefs.edit { putString(KEY_URI, uri.toString()) }
        if (old != null && old != uri) runCatching { resolver.releasePersistableUriPermission(old, flags) }
        open(uri)
    }

    /** App going to the background: keep unsaved editor text in the private draft cache. */
    fun onPause() {
        val ready = state as? VaultState.Ready ?: return
        val draft = ready.notes.state.draft
        runCatching { if (draft != null && draft.dirty) drafts.write(draft) else drafts.clear() }
    }

    /** App resume: re-check access (re-prompt if it was revoked), then pick up external changes. */
    fun onResume() {
        val ready = state as? VaultState.Ready ?: return
        val uri = savedUri ?: return
        if (!hasAccess(uri)) {
            needsPick(lost = ready.label)
            return
        }
        // The live editor still holds the text; the cache is only for a process death or re-pick.
        drafts.clear()
        viewModelScope.launch { rescan() }
    }

    suspend fun rescan() {
        val ready = state as? VaultState.Ready ?: return
        val ok = withContext(io.dispatcher) { runCatching { ready.store.preload() }.isSuccess }
        if (state !== ready) return
        ready.notes.refresh()
        ready.boards.rescan()
        if (!ok) savedUri?.let { if (!hasAccess(it)) needsPick(lost = ready.label) }
    }

    private fun open(uri: Uri) {
        state = VaultState.Opening
        viewModelScope.launch {
            val label = labelOf(uri)
            val store = withContext(io.dispatcher) {
                runCatching {
                    if (!hasAccess(uri)) return@runCatching null
                    val fs = SafVaultFs(getApplication<Application>().contentResolver, uri, label)
                    val store = VaultNoteStore(fs, index = scanIndexFor(uri))
                    if (VaultMigration.needed(legacyDir, metaDir)) {
                        VaultMigration.run(legacyDir, store)
                        VaultMigration.markDone(metaDir)
                    }
                    store.preload()
                    store
                }
            }
            val opened = store.getOrNull()
            when {
                opened != null -> {
                    val notes = NotesViewModel(opened, io = io)
                    state = VaultState.Ready(label, opened, notes, BoardsViewModel(BoardStore(opened.fs, metaDir), io = io))
                    // After the first load (same queue): put back text that was not saved before.
                    notes.afterPending {
                        runCatching { drafts.read() }.getOrNull()?.let(notes::restoreDraft)
                        drafts.clear()
                    }
                }
                store.isFailure && hasAccess(uri) -> needsPick(lost = null, error = MIGRATE_FAILED)
                else -> needsPick(lost = label)
            }
        }
    }

    /** The last-scan index of this vault; the ones of vaults that were left behind are removed. */
    private fun scanIndexFor(uri: Uri): ScanIndex {
        val name = "index-" + MessageDigest.getInstance("SHA-256").digest(uri.toString().toByteArray()).take(8).joinToString("") { "%02x".format(it) } + ".bin"
        metaDir.listFiles { f -> f.name.startsWith("index-") && f.name != name }?.forEach { it.delete() }
        return FileScanIndex(File(metaDir, name))
    }

    private fun needsPick(lost: String?, error: String? = null) {
        viewModelScope.launch {
            val (n, b) = withContext(Dispatchers.IO) {
                if (VaultMigration.needed(legacyDir, metaDir)) VaultMigration.legacyCounts(legacyDir) else 0 to 0
            }
            state = VaultState.NeedsPick(lost, n, b, error)
        }
    }

    private fun hasAccess(uri: Uri): Boolean =
        getApplication<Application>().contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }

    companion object {
        private const val KEY_URI = "tree"
        const val NO_ACCESS = "THE PICKER DID NOT GRANT ACCESS. PICK THE FOLDER AGAIN"
        const val MIGRATE_FAILED = "COULD NOT COPY THE OLD NOTES INTO THE VAULT. NOTHING WAS CHANGED; TRY AGAIN OR PICK ANOTHER FOLDER"

        /** `Documents/OniNotes` on the primary volume, as the picker's starting folder. */
        val SUGGESTED: Uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents/OniNotes")

        /** "primary:Documents/OniNotes" -> "Documents/OniNotes"; other volumes keep their name. */
        fun labelOf(uri: Uri): String {
            val id = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return uri.toString()
            val volume = id.substringBefore(':', "")
            val path = id.substringAfter(':', id)
            return when {
                volume == "primary" -> path.ifEmpty { "Internal storage" }
                volume.isEmpty() -> path
                else -> "$volume/$path".trimEnd('/')
            }
        }
    }
}
