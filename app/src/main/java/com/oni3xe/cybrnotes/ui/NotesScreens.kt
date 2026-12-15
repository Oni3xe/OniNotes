package com.oni3xe.cybrnotes.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.Alignment
import com.oni3xe.cybrnotes.data.NoteSearch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.result.PickVisualMediaRequest
import com.oni3xe.cybrnotes.boards.BoardPaths
import com.oni3xe.cybrnotes.boards.BoardSeed
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.boards.NotePaths
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.oni3xe.chromekit.HudBackGuard
import com.oni3xe.chromekit.HudDockAction
import com.oni3xe.chromekit.HudEditDock
import com.oni3xe.chromekit.HudEmptyState
import com.oni3xe.chromekit.HudForm
import com.oni3xe.chromekit.HudFormDefaults
import com.oni3xe.chromekit.HudFormLabelColumn
import com.oni3xe.chromekit.HudFormRow
import com.oni3xe.chromekit.HudList
import com.oni3xe.chromekit.HudListRow
import com.oni3xe.chromekit.HudMainDock
import com.oni3xe.chromekit.HudMoreItem
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudSeparator
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.Tokens
import com.oni3xe.chromekit.HudWindow
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.chromekit.rememberHudBackGuard
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteExport
import com.oni3xe.cybrnotes.data.NoteSort
import com.oni3xe.cybrnotes.data.NoteText
import com.oni3xe.cybrnotes.data.NoteWhen
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NotesRoot(vm: NotesViewModel, boards: BoardsViewModel, vault: VaultUi? = null) {
    NotesChrome { NotesScaffold(vm, boards, vault) }
}

/** Theme, backdrop, frame and header glitch around any page (the notes tabs or the vault picker). */
@Composable
fun NotesChrome(content: @Composable () -> Unit) {
    val theme = rememberNotesTheme()
    com.oni3xe.chromekit.theme.ChromekitTheme(theme) {
        // Wallpaper/blur edge to edge behind the bars; tint + UI clipped inside the frame.
        HudWindow(
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                .padding(CybrTheme.tokens.spacing.s),
            backdrop = { ThemeBackdrop(theme) },
        ) {
            ProvideHudGlitch { content() }
        }
    }
}

@Composable
private fun NotesScaffold(vm: NotesViewModel, boards: BoardsViewModel, vault: VaultUi?) {
    var ui by remember { mutableStateOf(vm.state) }
    DisposableEffect(vm) {
        vm.observe { ui = it }
        onDispose { vm.observe(null) }
    }
    var boardsUi by remember { mutableStateOf(boards.state) }
    DisposableEffect(boards) {
        boards.observe { boardsUi = it }
        onDispose { boards.observe(null) }
    }
    var tab by rememberSaveable { mutableStateOf(MainTab.Notes) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // First Boards visit seeds "Test Board" once (sample notes are created only if the vault has < 3).
    LaunchedEffect(tab) {
        if (tab == MainTab.Boards) {
            boards.ensureSeededWith(
                notes = { done ->
                    vm.ensureSampleNotes(BoardSeed.SAMPLE_NOTES) { picked ->
                        val paths = vault?.notePaths?.invoke() ?: vm.exportSnapshot()?.let(NotePaths::of).orEmpty()
                        done(picked.orEmpty().mapNotNull { n -> paths[n.id]?.let { n.id to it } })
                    }
                },
                image = { runCatching { context.assets.open(BoardSeed.IMAGE_ASSET).use { it.readBytes() } }.getOrNull() },
            )
        }
    }
    // Vault-relative .md paths (the real files in a vault; the export layout otherwise).
    val notePaths = remember(ui.notes, ui.folders) { vault?.notePaths?.invoke() ?: vm.exportSnapshot()?.let(NotePaths::of).orEmpty() }
    LaunchedEffect(boardsUi.open, notePaths) {
        if (boardsUi.open != null && notePaths.isNotEmpty()) boards.syncNotePaths(notePaths)
    }
    // A renamed/moved note: point note cards in every other board at the new file too.
    LaunchedEffect(notePaths) {
        if (vault != null && notePaths.isNotEmpty()) boards.syncAllNotePaths(notePaths)
    }
    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ext = when (val type = context.contentResolver.getType(uri).orEmpty()) {
            "image/jpeg" -> "jpg"
            else -> type.substringAfter('/', "jpg")
        }
        // Read and written on the vault's IO queue, in order with every other vault write.
        boards.importImage({ context.contentResolver.openInputStream(uri) }, ext)
    }
    val onTab: (MainTab) -> Unit = { next ->
        if (ui.screen == NotesScreen.Settings) vm.closeSettings()
        tab = next
    }
    val tabs: @Composable () -> Unit = {
        MainTabs(tab, settings = ui.screen == NotesScreen.Settings, onTab = onTab, onSettings = vm::openSettings)
    }
    val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val document = vm.exportSnapshot()
        if (document == null) {
            vm.exportFailed()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
                    stream.use { NoteExport.writeZip(document, it) }
                    true
                }.getOrDefault(false)
            }
            if (!ok) vm.exportFailed()
        }
    }
    val txtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val draft = ui.draft
        val note = when {
            draft?.id != null -> com.oni3xe.cybrnotes.data.Note(
                draft.id,
                draft.title,
                draft.body,
                draft.createdAt ?: 0L,
                0L,
                draft.folderId,
                draft.pinned,
            )
            else -> null
        }
        if (note == null) {
            vm.exportFailed()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = context.contentResolver.openOutputStream(uri) ?: return@runCatching false
                    stream.use { NoteExport.writeTxt(note, it) }
                    true
                }.getOrDefault(false)
            }
            if (!ok) vm.exportFailed()
        }
    }
    // Back guards live here so one BackHandler decides: an open window closes first, then the page's Back.
    var rowMenuId by remember { mutableStateOf<String?>(null) }
    var folderMenuId by remember { mutableStateOf<String?>(null) }
    val editBack = rememberHudBackGuard(dirty = ui.draft?.dirty == true, onBack = vm::discardEditor, systemBack = false)
    val boardBack = rememberHudBackGuard(dirty = false, onBack = boards::close, systemBack = false)
    val viewBack = rememberHudBackGuard(dirty = false, onBack = vm::closeView, systemBack = false)
    // A .canvas file in Boards/ opens as the board; anywhere else it is shown as JSON text.
    val openFile: (String) -> Unit = { id ->
        val note = ui.notes.find { it.id == id }
        val p = notePaths[id]
        val board = if (note?.ext == "canvas" && p != null) BoardPaths.boardName(p) else null
        if (board != null) {
            tab = MainTab.Boards
            boards.open(board)
        } else {
            vm.openNote(id)
        }
    }
    val onBoards = tab == MainTab.Boards && ui.screen == NotesScreen.List
    val dialogOpen = ui.pendingDeleteId != null ||
        ui.pendingDeleteFolderId != null ||
        ui.namePrompt != null ||
        ui.movePicker ||
        ui.moveNoteId != null ||
        ui.moveFolderId != null ||
        rowMenuId != null ||
        folderMenuId != null ||
        (onBoards && boardsUi.dialogOpen)
    BackHandler(enabled = dialogOpen || ui.screen != NotesScreen.List || tab != MainTab.Notes) {
        when {
            ui.pendingDeleteId != null -> vm.cancelDelete()
            ui.pendingDeleteFolderId != null -> vm.cancelDeleteFolder()
            ui.namePrompt != null -> vm.cancelPrompt()
            ui.movePicker -> vm.closeMovePicker()
            ui.moveNoteId != null || ui.moveFolderId != null -> vm.closeMove()
            rowMenuId != null -> rowMenuId = null
            folderMenuId != null -> folderMenuId = null
            ui.screen == NotesScreen.Edit -> editBack.request()
            ui.screen == NotesScreen.View -> viewBack.request()
            // Settings and Boards are tabs: back returns to the NOTES tab.
            ui.screen == NotesScreen.Settings -> { vm.closeSettings(); tab = MainTab.Notes }
            boardsUi.error != null -> boards.dismissError()
            boardsUi.pendingDeleteBoard != null -> boards.cancelDelete()
            boardsUi.prompt != null -> boards.cancelPrompt()
            boardsUi.colorPicker -> boards.closeColorPicker()
            boardsUi.boardSettings -> boards.closeBoardSettings()
            boardsUi.notePicker || boardsUi.addMenu -> boards.closeAdd()
            boardsUi.menuBoard != null -> boards.closeMenu()
            boardsUi.open != null -> boardBack.request()
            else -> tab = MainTab.Notes
        }
    }
    Box(Modifier.fillMaxSize()) {
        when (ui.screen) {
            NotesScreen.Settings -> NotesSettingsScreen(state = rememberNotesTheme(), tabs = tabs, vault = vault)
            NotesScreen.View -> {
                val viewed = ui.notes.find { it.id == ui.viewId }
                if (viewed != null) ViewerScreen(vm, ui, viewed, notePaths, viewBack)
            }
            NotesScreen.Edit -> EditorScreen(vm, ui, editBack) {
                val draft = ui.draft
                if (draft?.id != null) txtLauncher.launch(NoteExport.suggestedTxtName(draft.title))
            }
            NotesScreen.List -> when {
                tab == MainTab.Notes -> ListScreen(
                    vm,
                    ui,
                    tabs,
                    vault = vault,
                    onRowMenu = { rowMenuId = it },
                    onFolderMenu = { folderMenuId = it },
                    onOpen = openFile,
                    onExportAll = { zipLauncher.launch(NoteExport.suggestedZipName()) },
                )
                boardsUi.open != null -> BoardScreen(
                    boards,
                    boardsUi,
                    notes = ui.notes,
                    notePaths = notePaths,
                    back = boardBack,
                    onOpenNote = vm::openNote,
                    onPickImage = {
                        boards.closeAdd()
                        imageLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                )
                else -> {
                    BoardsListScreen(boards, boardsUi, tabs)
                    BoardListWindows(boards, boardsUi)
                }
            }
        }
        val menuNote = rowMenuId?.let { id -> ui.notes.find { it.id == id } }
        if (menuNote != null && ui.screen == NotesScreen.List) {
            NotesWindow(
                title = "// NOTE",
                onDismiss = { rowMenuId = null },
                buttons = listOfNotNull(
                    // Pins live in markdown frontmatter; other files have nowhere to keep one.
                    if (menuNote.isMarkdown) {
                        HudRowButton(if (menuNote.pinned) "Unpin" else "Pin", contentDescription = if (menuNote.pinned) "Unpin note" else "Pin note") {
                            vm.togglePinned(menuNote.id)
                            rowMenuId = null
                        }
                    } else {
                        null
                    },
                    HudRowButton("Move", contentDescription = "Move note") {
                        rowMenuId = null
                        vm.openMoveNote(menuNote.id)
                    },
                    HudRowButton("Delete", contentDescription = "Delete note") {
                        rowMenuId = null
                        vm.requestDelete(menuNote.id)
                    },
                    HudRowButton("Close") { rowMenuId = null },
                ),
            ) {
                Text(noteRowTitle(menuNote), style = CybrTheme.tokens.type.body, color = CybrTheme.tokens.colors.text, maxLines = 2)
            }
        }
        val menuFolder = folderMenuId?.let { id -> ui.folders.find { it.id == id } }
        if (menuFolder != null && ui.screen == NotesScreen.List) {
            val close = { folderMenuId = null }
            NotesWindow(title = "// FOLDER", onDismiss = close) {
                Text(menuFolder.name.uppercase(), style = CybrTheme.tokens.type.body, color = CybrTheme.tokens.colors.text, maxLines = 2)
                HudWindowButtonRow(
                    listOf(
                        HudRowButton("New note", contentDescription = "New note in folder") { close(); vm.beginCreateIn(menuFolder.id) },
                        HudRowButton("New folder", contentDescription = "New folder inside") { close(); vm.beginCreateFolder(menuFolder.id) },
                    ),
                    Modifier.fillMaxWidth(),
                )
                HudWindowButtonRow(
                    listOf(
                        HudRowButton("Rename", contentDescription = "Rename folder") { close(); vm.beginRenameFolder(menuFolder.id) },
                        HudRowButton("Move", contentDescription = "Move folder") { close(); vm.openMoveFolder(menuFolder.id) },
                        HudRowButton("Delete", contentDescription = "Delete folder") { close(); vm.requestDeleteFolder(menuFolder.id) },
                    ),
                    Modifier.fillMaxWidth(),
                )
                HudWindowButtonRow(listOf(HudRowButton("Close", onClick = close)))
            }
        }
        val pending = ui.pendingDeleteId
        if (pending != null) {
            val title = ui.notes.find { it.id == pending }?.title.orEmpty()
            ConfirmDialog(
                title = "// DELETE",
                message = if (title.isBlank()) "UNTITLED" else title,
                detail = if (vault != null) "THE FILE MOVES TO THE VAULT'S .TRASH FOLDER" else "THIS CANNOT BE UNDONE",
                confirmLabel = "Delete",
                onConfirm = vm::confirmDelete,
                onKeep = vm::cancelDelete,
            )
        }
        val pendingFolder = ui.pendingDeleteFolderId
        if (pendingFolder != null) {
            val folder = ui.folders.find { it.id == pendingFolder }
            val moved = ui.notes.count { it.folderId == pendingFolder }
            val subfolders = ui.folders.count { it.parentId == pendingFolder }
            val up = folder?.parentId?.let { NoteTree.path(ui.folders, it)?.uppercase() } ?: "THE VAULT ROOT"
            ConfirmDialog(
                title = "// DELETE FOLDER",
                message = folder?.name?.uppercase() ?: "FOLDER",
                detail = if (moved == 0 && subfolders == 0) {
                    "THE FOLDER IS EMPTY"
                } else {
                    "ITS ${plural(moved, "NOTE")} AND ${plural(subfolders, "FOLDER")} MOVE UP TO $up. THEY ARE NOT DELETED."
                },
                confirmLabel = "Delete",
                onConfirm = vm::confirmDeleteFolder,
                onKeep = vm::cancelDeleteFolder,
            )
        }
        when (ui.namePrompt) {
            is NamePrompt.CreateFolder -> NamePromptDialog(
                title = "// NEW FOLDER",
                value = ui.promptText,
                onValueChange = vm::editPrompt,
                onConfirm = vm::confirmPrompt,
                onClose = vm::cancelPrompt,
            )
            is NamePrompt.RenameFolder -> NamePromptDialog(
                title = "// RENAME FOLDER",
                value = ui.promptText,
                onValueChange = vm::editPrompt,
                onConfirm = vm::confirmPrompt,
                onClose = vm::cancelPrompt,
            )
            null -> Unit
        }
        if (ui.movePicker) {
            MovePickerDialog(
                folders = ui.folders,
                selectedId = ui.draft?.folderId,
                onPick = vm::moveDraft,
                onClose = vm::closeMovePicker,
            )
        }
        val moveNote = ui.moveNoteId?.let { id -> ui.notes.find { it.id == id } }
        if (moveNote != null) {
            MovePickerDialog(
                folders = ui.folders,
                selectedId = moveNote.folderId,
                onPick = { vm.moveNote(moveNote.id, it) },
                onClose = vm::closeMove,
            )
        }
        val moveFolder = ui.moveFolderId?.let { id -> ui.folders.find { it.id == id } }
        if (moveFolder != null) {
            val allowed = vm.moveTargets(moveFolder.id).map { it.id }.toSet()
            MovePickerDialog(
                folders = ui.folders,
                selectedId = moveFolder.parentId,
                onPick = { vm.moveFolder(moveFolder.id, it) },
                onClose = vm::closeMove,
                exclude = ui.folders.map { it.id }.filter { it !in allowed }.toSet(),
            )
        }
    }
}

private const val BODY_MIN_LINES = 14

private fun sortLabel(sort: NoteSort): String = when (sort) {
    NoteSort.EDITED -> "Edited"
    NoteSort.CREATED -> "Created"
    NoteSort.TITLE -> "Title"
}

/**
 * NOTES tab (layout v2): tabs `NOTES BOARDS SETTINGS`, dock `[ CREATE ] [ MORE ]`. Search is an
 * input at the top of the page; under it the vault as a collapsible tree (folders first, then
 * notes; tap a folder to open it, long-press for its window). While searching, matches are a flat
 * list with their folder. Pull down to rescan the vault. New folder, sort, export-all and rescan
 * are the kit More menu.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListScreen(
    vm: NotesViewModel,
    ui: NotesUi,
    tabs: @Composable () -> Unit,
    vault: VaultUi?,
    onRowMenu: (String) -> Unit,
    onFolderMenu: (String) -> Unit,
    onOpen: (String) -> Unit,
    onExportAll: () -> Unit,
) {
    val t = CybrTheme.tokens
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(listOf<String>()) }
    var refreshing by remember { mutableStateOf(false) }
    val searching = ui.query.isNotBlank()
    val matches = remember(ui.notes, ui.query) { ui.notes.filter { NoteSearch.matches(it, ui.query) } }
    val rows = remember(ui.notes, ui.folders, expanded, searching, matches) {
        if (searching) matches.map { TreeRow.NoteLine(it, 0) } else NoteTree.rows(ui.folders, ui.notes, expanded.toSet())
    }
    val status = if (searching) "MATCH ${matches.size}" else "NOTES ${ui.notes.size}"
    val zone = remember { ZoneId.systemDefault() }
    val rescan: () -> Unit = {
        if (vault != null && !refreshing) {
            scope.launch {
                refreshing = true
                try { vault.onRescan() } finally { refreshing = false }
            }
        }
    }
    NotesFrame(
        title = "// CYBR NOTES",
        status = status,
        tabs = tabs,
        dock = {
            HudMainDock(
                primary = HudDockAction("Create", t.colors.green, { vm.beginCreateIn(null) }, contentDescription = "Create note"),
                moreItems = buildList {
                    add(HudMoreItem("New folder", { vm.beginCreateFolder(null) }, contentDescription = "New folder"))
                    add(HudMoreItem("Sort: ${sortLabel(ui.sort)}", vm::cycleSort, contentDescription = "Cycle sort order"))
                    add(HudMoreItem("Export all", onExportAll, contentDescription = "Export all notes as zip"))
                    if (vault != null) add(HudMoreItem("Rescan", rescan, contentDescription = "Rescan vault"))
                },
                windowInsets = NoDockInsets,
            )
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            val error = ui.error
            if (error != null) NotesError(error, vm::dismissError)
            HudTextField(
                value = ui.query,
                onValueChange = vm::setQuery,
                label = "Search",
                placeholder = "TITLE OR BODY",
                modifier = Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.m),
            )
            HudSeparator()
            if (rows.isEmpty()) {
                HudEmptyState(
                    if (searching) "// NO MATCH" else "// NO NOTES",
                    Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.l),
                )
            }
            val pull = rememberPullToRefreshState()
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = rescan,
                state = pull,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                indicator = {
                    val f = pull.distanceFraction
                    if (vault != null && (refreshing || f > 0f)) {
                        Text(
                            when {
                                refreshing -> "// RESCANNING VAULT"
                                f >= 1f -> "// RELEASE TO RESCAN"
                                else -> "// PULL TO RESCAN"
                            },
                            style = t.type.caption,
                            color = t.colors.cyan,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = t.spacing.s),
                        )
                    }
                },
            ) {
                HudList(
                    items = rows,
                    modifier = Modifier.fillMaxSize(),
                    key = { it.key },
                    scrollbar = true,
                ) { row ->
                    val indent = Modifier.padding(start = (row.depth * TREE_INDENT).dp)
                    when (row) {
                        is TreeRow.FolderLine -> FolderTreeRow(
                            row,
                            modifier = indent,
                            onToggle = {
                                val id = row.folder.id
                                expanded = if (id in expanded) expanded - id else expanded + id
                            },
                            onLongPress = { onFolderMenu(row.folder.id) },
                        )
                        is TreeRow.NoteLine -> NoteRow(
                            row.note,
                            subtitle = noteSubtitle(
                                row.note,
                                zone,
                                folderName = if (searching) NoteTree.path(ui.folders, row.note.folderId) else null,
                            ),
                            modifier = indent,
                            onOpen = { onOpen(row.note.id) },
                            onLongPress = { onRowMenu(row.note.id) },
                        )
                    }
                }
            }
        }
    }
}

private const val TREE_INDENT = 16

/** A folder line in the tree: `[+]`/`[-]`, the name, and the notes inside (all levels). */
@Composable
private fun FolderTreeRow(row: TreeRow.FolderLine, modifier: Modifier, onToggle: () -> Unit, onLongPress: () -> Unit) {
    val t = CybrTheme.tokens
    HudListRow(
        title = row.folder.name.uppercase(),
        modifier = modifier.semantics { contentDescription = (if (row.expanded) "Collapse folder " else "Expand folder ") + row.folder.name },
        leading = {
            Text(if (row.expanded) "[-]" else "[+]", style = t.type.data, color = t.colors.cyan, maxLines = 1, softWrap = false, modifier = Modifier.padding(end = t.spacing.m))
        },
        trailing = { Text(row.count.toString(), style = t.type.data, color = t.colors.cyan, maxLines = 1, softWrap = false) },
        onLongClick = onLongPress,
        onClick = onToggle,
    )
}

/** One line: edit time, folder (when browsing all), then the body snippet. The kit row ends it with an ellipsis. */
internal fun noteSubtitle(note: Note, zone: ZoneId, folderName: String?): String = buildString {
    append(NoteWhen.format(note.updatedAt, zone))
    if (!folderName.isNullOrBlank()) append("  ").append(folderName.uppercase())
    val snippet = if (note.binary) note.reason.orEmpty() else NoteText.snippet(note.body)
    if (snippet.isNotEmpty()) append("  ").append(snippet)
}

/** Untitled notes read UNTITLED (dimmed); pinned notes carry a PIN leading mark. */
internal fun noteRowTitle(note: Note): String = if (note.isMarkdown) note.title.ifBlank { "UNTITLED" } else note.displayName.ifBlank { "UNTITLED" }

@Composable
private fun NoteRow(
    note: Note,
    subtitle: String,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
) {
    val t = CybrTheme.tokens
    HudListRow(
        title = noteRowTitle(note),
        modifier = modifier,
        subtitle = subtitle,
        subtitleEllipsis = true,
        dimmed = note.title.isBlank(),
        leading = if (note.pinned) {
            { Text("PIN", style = t.type.data, color = t.colors.gold, maxLines = 1, softWrap = false, modifier = Modifier.padding(end = t.spacing.m)) }
        } else {
            null
        },
        onLongClick = onLongPress,
        onClick = onOpen,
    )
}

/**
 * Editor (layout v2): `[ DELETE ] [ SAVE ] [ BACK ]` (`[ SAVE ] [ BACK ]` for a note never saved).
 * Back asks before dropping unsaved edits. Pin, move and export are in-window buttons in the editor.
 */
@Composable
private fun EditorScreen(vm: NotesViewModel, ui: NotesUi, back: HudBackGuard, onExport: () -> Unit) {
    val draft = ui.draft ?: return
    val t = CybrTheme.tokens
    val words = NoteText.wordCount(draft.body)
    val chars = NoteText.charCount(draft.body)
    val status = when {
        draft.id == null && !draft.dirty -> "NEW"
        draft.dirty -> "DIRTY"
        else -> "SAVED"
    } + "  ${words}W ${chars}C"
    val folderName = NoteTree.path(ui.folders, draft.folderId) ?: "VAULT ROOT"
    val ext = draft.id?.let { id -> ui.notes.find { it.id == id }?.ext } ?: "md"
    val md = ext == "md"
    NotesFrame(
        title = "// NOTE",
        status = status,
        dock = {
            HudEditDock(
                onSave = vm::saveAndView,
                back = back,
                onDelete = draft.id?.let { id -> { vm.requestDelete(id) } },
                saveEnabled = draft.dirty,
                windowInsets = NoDockInsets,
            )
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = t.spacing.gutter, vertical = t.spacing.m),
        ) {
            val error = ui.error
            if (error != null) NotesError(error, vm::dismissError)
            HudForm {
                HudFormRow("Folder") {
                    Text(folderName.uppercase(), style = t.type.label, color = t.colors.cyan, maxLines = 1, softWrap = false)
                }
                HudFormRow(if (md) "Title" else "Name") {
                    HudTextField(
                        value = draft.title,
                        onValueChange = vm::editTitle,
                        placeholder = if (md) "UNTITLED" else "FILE NAME",
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Title" },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words,
                        ),
                    )
                }
                HudFormRow("Note") {
                    HudWindowButtonRow(
                        listOfNotNull(
                            if (md) {
                                HudRowButton("Pin", selected = draft.pinned, contentDescription = if (draft.pinned) "Unpin note" else "Pin note") {
                                    vm.setPinned(!draft.pinned)
                                }
                            } else {
                                null
                            },
                            HudRowButton("Move", contentDescription = "Move to folder", onClick = vm::openMovePicker),
                            HudRowButton("Export", enabled = draft.id != null, contentDescription = "Export as text", onClick = onExport),
                        ),
                    )
                }
            }
            // BODY: label on its own line, the text directly under it, full width of the panel.
            // Borderless inline text on the panel (no box, outline or fill).
            Column(
                Modifier.fillMaxWidth().padding(top = HudFormDefaults.rowGap),
                verticalArrangement = Arrangement.spacedBy(Tokens.Space.S8.dp),
            ) {
                HudFormLabelColumn(if (md) "Body" else "Text (${ext.uppercase()})")
                NotesInlineBody(
                    value = draft.body,
                    onValueChange = vm::editBody,
                    modifier = Modifier.fillMaxWidth(),
                    minLines = BODY_MIN_LINES,
                )
            }
        }
    }
}
