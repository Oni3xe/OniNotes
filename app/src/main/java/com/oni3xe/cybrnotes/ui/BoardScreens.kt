package com.oni3xe.cybrnotes.ui

import androidx.core.graphics.scale
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import com.oni3xe.cybrnotes.boards.BoardCull
import com.oni3xe.cybrnotes.boards.CostLru
import com.oni3xe.cybrnotes.boards.EdgeCache
import com.oni3xe.cybrnotes.boards.ImageSizing
import com.oni3xe.cybrnotes.boards.WorldRect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.core.net.toUri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.core.content.FileProvider
import com.oni3xe.chromekit.HudDatePickerButton
import com.oni3xe.chromekit.HudWindowButton
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.cybrnotes.boards.BoardExport
import com.oni3xe.cybrnotes.boards.BoardMinimapMath
import com.oni3xe.cybrnotes.boards.TaskStatus
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.HudBackGuard
import com.oni3xe.chromekit.HudDock
import com.oni3xe.chromekit.HudDockAction
import com.oni3xe.chromekit.HudDockEnd
import com.oni3xe.chromekit.HudEmptyState
import com.oni3xe.chromekit.HudForm
import com.oni3xe.chromekit.HudFormRow
import com.oni3xe.chromekit.HudList
import com.oni3xe.chromekit.HudListRow
import com.oni3xe.chromekit.HudMainDock
import com.oni3xe.chromekit.HudMoreItem
import com.oni3xe.chromekit.HudNavTabs
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudRowTab
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.hudFrameColor
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.cybrnotes.boards.BoardGeometry
import com.oni3xe.cybrnotes.boards.BoardPrompt
import com.oni3xe.cybrnotes.boards.BoardsUi
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.boards.CanvasNode
import com.oni3xe.cybrnotes.boards.CardKind
import com.oni3xe.cybrnotes.boards.NoteRefs
import com.oni3xe.cybrnotes.boards.Pt
import com.oni3xe.cybrnotes.boards.Side
import com.oni3xe.cybrnotes.boards.Viewport
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteText
import java.io.File
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Page tabs of the main screens; Settings is the kit's own far-right tab. */
enum class MainTab(val label: String, val fullName: String) { Notes("NOTES", "Notes"), Boards("BOARDS", "Boards") }

@Composable
fun MainTabs(tab: MainTab, settings: Boolean, onTab: (MainTab) -> Unit, onSettings: () -> Unit) {
    val t = CybrTheme.tokens
    HudNavTabs(
        tabs = MainTab.entries.map { e -> HudRowTab(e.label, e.fullName, selected = !settings && e == tab) { onTab(e) } },
        settingsSelected = settings,
        onSettings = onSettings,
        modifier = Modifier.padding(horizontal = t.spacing.gutter, vertical = t.spacing.s),
    )
}

/** Boards tab: `[ CREATE ] [ MORE ]`. Hold a row for Rename / Delete. */
@Composable
fun BoardsListScreen(boards: BoardsViewModel, ui: BoardsUi, tabs: @Composable () -> Unit) {
    val t = CybrTheme.tokens
    NotesFrame(
        title = "// CYBR NOTES",
        status = "BOARDS ${ui.boards.size}",
        tabs = tabs,
        dock = {
            HudMainDock(
                primary = HudDockAction("Create", t.colors.green, boards::beginCreate, contentDescription = "Create board"),
                moreItems = listOf(
                    HudMoreItem("Hold a board to rename or delete", {}, enabled = false),
                ),
                windowInsets = NoDockInsets,
            )
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            val error = ui.error
            if (error != null) NotesError(error, boards::dismissError)
            if (ui.boards.isEmpty()) {
                HudEmptyState("// NO BOARDS", Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.l))
            }
            HudList(ui.boards, Modifier.weight(1f), key = { it.name }, scrollbar = true) { info ->
                HudListRow(
                    title = info.name,
                    subtitle = if (info.cards < 0) "UNREADABLE FILE" else "${info.cards} CARDS  ${info.arrows} ARROWS",
                    subtitleEllipsis = true,
                    onLongClick = { boards.openMenu(info.name) },
                    onClick = { boards.open(info.name) },
                )
            }
        }
    }
}

/** Board windows of the list: row menu, rename / create prompt, delete confirm. */
@Composable
fun BoardListWindows(boards: BoardsViewModel, ui: BoardsUi) {
    val t = CybrTheme.tokens
    val menu = ui.menuBoard
    if (menu != null) {
        NotesWindow(
            title = "// BOARD",
            onDismiss = boards::closeMenu,
            buttons = listOf(
                HudRowButton("Rename", contentDescription = "Rename board") { boards.beginRename(menu) },
                HudRowButton("Delete", contentDescription = "Delete board") { boards.requestDelete(menu) },
                HudRowButton("Close", onClick = boards::closeMenu),
            ),
        ) {
            Text(menu, style = t.type.body, color = t.colors.text, maxLines = 2)
        }
    }
    when (ui.prompt) {
        BoardPrompt.Create, is BoardPrompt.Rename -> NamePromptDialog(
            title = if (ui.prompt is BoardPrompt.Create) "// NEW BOARD" else "// RENAME BOARD",
            value = ui.promptText,
            onValueChange = boards::editPrompt,
            onConfirm = boards::confirmPrompt,
            onClose = boards::cancelPrompt,
            placeholder = "BOARD",
        )
        else -> Unit
    }
    val pending = ui.pendingDeleteBoard
    if (pending != null) {
        ConfirmDialog(
            title = "// DELETE BOARD",
            message = pending,
            detail = "THE BOARD FILE IS DELETED. NOTES ARE NOT.",
            confirmLabel = "Delete",
            onConfirm = boards::confirmDelete,
            onKeep = boards::cancelDelete,
        )
    }
}

/**
 * One open board (detail screen): `[ DELETE ] [ ADD ] [ BACK ]`. Delete removes the selected card
 * or arrow. Drag the grid to pan, pinch to zoom, double-tap the grid to fit all cards. Over the
 * canvas: COLOUR / EDIT for the selection and VIEW (snap, minimap, fit, PNG export); the minimap
 * sits bottom right.
 */
@Composable
fun BoardScreen(
    boards: BoardsViewModel,
    ui: BoardsUi,
    notes: List<Note>,
    notePaths: Map<String, String>,
    back: HudBackGuard,
    onOpenNote: (String) -> Unit,
    onPickImage: () -> Unit,
) {
    val t = CybrTheme.tokens
    val cards = remember(ui.doc.nodes) { ui.doc.nodes.count { it.rendered } }
    val arrows = remember(ui.doc) { ui.doc.drawnEdges().size }
    // Changes only when the rounded zoom % does (a pan never recomposes the screen).
    val zoom by remember(boards) { derivedStateOf { ((boards.viewport.value?.zoom ?: 1f) * 100).roundToInt() } }
    NotesFrame(
        title = "// " + (ui.open ?: "BOARD").uppercase(),
        status = "${cards}C ${arrows}A $zoom%",
        dock = {
            HudDock(
                end = HudDockEnd.Back(back),
                primary = HudDockAction("Add", t.colors.green, boards::openAdd, contentDescription = "Add card"),
                secondary = HudDockAction(
                    "Delete",
                    t.colors.red,
                    boards::deleteSelected,
                    enabled = ui.hasSelection,
                    contentDescription = if (ui.selectedEdge != null) "Delete arrow" else "Delete card",
                ),
                windowInsets = NoDockInsets,
            )
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            val error = ui.error
            if (error != null) NotesError(error, boards::dismissError)
            BoardCanvas(boards, ui, notes, notePaths, onOpenNote, Modifier.weight(1f).fillMaxWidth())
        }
    }
    BoardWindows(boards, ui, notes, notePaths, onPickImage)
}

@Composable
private fun BoardWindows(boards: BoardsViewModel, ui: BoardsUi, notes: List<Note>, notePaths: Map<String, String>, onPickImage: () -> Unit) {
    val t = CybrTheme.tokens
    val context = LocalContext.current
    if (ui.addMenu) {
        val rows = listOf(
            Triple("NOTE", "Link a note") { boards.chooseNote() },
            Triple("TEXT", "Plain text card") { boards.chooseText() },
            Triple("IMAGE", "Pick from photos") { onPickImage() },
            Triple("LINK", "Web address") { boards.chooseUrl() },
            Triple("TASK", "Checkbox, status, due date") { boards.chooseTask() },
            Triple("GROUP", "Labelled frame; moves its cards") { boards.chooseGroup() },
        )
        NotesWindow(
            title = "// ADD CARD",
            onDismiss = boards::closeAdd,
            list = {
                HudList(rows, key = { it.first }) { (kind, hint, go) ->
                    HudListRow(title = kind, subtitle = hint, onClick = go)
                }
            },
            buttons = listOf(HudRowButton("Close", onClick = boards::closeAdd)),
        )
    }
    if (ui.notePicker) {
        NotesWindow(
            title = "// LINK NOTE",
            onDismiss = boards::closeAdd,
            list = {
                // Only markdown notes become note cards (other vault files are not notes).
                HudList(notes.filter { it.isMarkdown }, key = { it.id }, empty = "// NO NOTES") { note ->
                    HudListRow(
                        title = noteRowTitle(note),
                        subtitle = NoteText.snippet(note.body),
                        subtitleEllipsis = true,
                        dimmed = note.title.isBlank(),
                        onClick = { boards.addNote(note.id, notePaths[note.id] ?: "${note.id}.md") },
                    )
                }
            },
            buttons = listOf(HudRowButton("Close", onClick = boards::closeAdd)),
        )
    }
    when (val p = ui.prompt) {
        is BoardPrompt.Text -> NotesWindow(
            title = if (p.nodeId == null) "// TEXT CARD" else "// EDIT TEXT",
            onDismiss = boards::cancelPrompt,
            buttons = listOf(HudRowButton("Save", onClick = boards::confirmPrompt), HudRowButton("Close", onClick = boards::cancelPrompt)),
        ) {
            HudTextField(
                value = ui.promptText,
                onValueChange = boards::editPrompt,
                placeholder = "TEXT",
                minLines = 4,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Card text" },
            )
        }
        is BoardPrompt.Url -> NotesWindow(
            title = if (p.nodeId == null) "// LINK CARD" else "// EDIT LINK",
            onDismiss = boards::cancelPrompt,
            buttons = buildList {
                add(HudRowButton("Save", onClick = boards::confirmPrompt))
                if (p.nodeId != null) {
                    add(
                        HudRowButton("Open", enabled = ui.promptText.isNotBlank(), contentDescription = "Open link in browser") {
                            openLink(context, ui.promptText)
                        },
                    )
                }
                add(HudRowButton("Close", onClick = boards::cancelPrompt))
            },
        ) {
            HudForm {
                HudFormRow("URL") {
                    HudTextField(
                        value = ui.promptText,
                        onValueChange = boards::editPrompt,
                        placeholder = "EXAMPLE.COM",
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Link address" },
                    )
                }
            }
            Text("OPENS IN YOUR BROWSER; ONI NOTES HAS NO NETWORK ACCESS", style = t.type.caption, color = t.colors.textMuted)
        }
        is BoardPrompt.Task -> NotesWindow(
            title = if (p.nodeId == null) "// TASK CARD" else "// EDIT TASK",
            onDismiss = boards::cancelPrompt,
            buttons = listOf(HudRowButton("Save", onClick = boards::confirmPrompt), HudRowButton("Close", onClick = boards::cancelPrompt)),
        ) {
            val draft = ui.taskDraft
            HudForm {
                HudFormRow("Task") {
                    HudTextField(
                        value = ui.promptText,
                        onValueChange = boards::editPrompt,
                        placeholder = "TITLE",
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Task title" },
                    )
                }
                HudFormRow("Status") {
                    HudWindowButtonRow(
                        TaskStatus.entries.map { st ->
                            HudRowButton(st.name.lowercase().replaceFirstChar { it.uppercase() }, selected = draft.status == st, contentDescription = "Status ${st.name}") {
                                boards.setTaskStatus(st)
                            }
                        },
                    )
                }
                HudFormRow("Due") {
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(t.spacing.m)) {
                        HudDatePickerButton(draft.due, onPick = { boards.setTaskDue(it) }, label = "Pick date")
                        if (draft.due != null) HudWindowButton("Clear", contentDescription = "Clear due date") { boards.setTaskDue(null) }
                    }
                }
            }
            Text("SAVED AS ${draft.copy(title = ui.promptText.ifBlank { "TITLE" }).format()}", style = t.type.caption, color = t.colors.textMuted, maxLines = 2)
        }
        is BoardPrompt.Group -> NamePromptDialog(
            title = if (p.nodeId == null) "// NEW GROUP" else "// GROUP LABEL",
            value = ui.promptText,
            onValueChange = boards::editPrompt,
            onConfirm = boards::confirmPrompt,
            onClose = boards::cancelPrompt,
            placeholder = "GROUP",
        )
        else -> Unit
    }
    if (ui.colorPicker) {
        val current = ui.selectedColor
        NotesWindow(
            title = if (ui.selectedEdge != null) "// ARROW COLOUR" else "// CARD COLOUR",
            onDismiss = boards::closeColorPicker,
            buttons = listOf(
                HudRowButton("None", selected = current == null, contentDescription = "No colour") { boards.setColor(null) },
                HudRowButton("Close", onClick = boards::closeColorPicker),
            ),
        ) {
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(t.spacing.s)) {
                for ((preset, name) in BOARD_COLOR_NAMES) {
                    val c = boardColor(preset) ?: t.colors.text
                    val on = current == preset
                    Box(
                        Modifier
                            .size(36.dp)
                            .border(if (on) 2.dp else 1.dp, if (on) t.colors.text else c)
                            .padding(if (on) 5.dp else 3.dp)
                            .background(c)
                            .semantics {
                                contentDescription = "Colour $name"
                                selected = on
                            }
                            .pointerInput(preset) { detectTapGestures { boards.setColor(preset) } },
                    )
                }
            }
            val custom = current != null && BOARD_COLOR_NAMES.none { it.first == current }
            Text(
                if (custom) "CUSTOM $current (KEPT UNTIL YOU PICK ANOTHER)" else "JSON CANVAS PRESETS 1-6",
                style = t.type.caption,
                color = t.colors.textMuted,
            )
        }
    }
    if (ui.boardSettings) {
        NotesWindow(
            title = "// BOARD VIEW",
            onDismiss = boards::closeBoardSettings,
            buttons = listOf(
                HudRowButton("Fit", contentDescription = "Fit all cards") { boards.fit(); boards.closeBoardSettings() },
                HudRowButton("Export", contentDescription = "Export board as PNG", onClick = boards::requestExport),
                HudRowButton("Close", onClick = boards::closeBoardSettings),
            ),
        ) {
            HudForm {
                HudFormRow("Snap") {
                    HudWindowButtonRow(
                        listOf(
                            HudRowButton("On", selected = ui.settings.snap, contentDescription = "Snap to grid on") { boards.setSnap(true) },
                            HudRowButton("Off", selected = !ui.settings.snap, contentDescription = "Snap to grid off") { boards.setSnap(false) },
                        ),
                    )
                }
                HudFormRow("Minimap") {
                    HudWindowButtonRow(
                        listOf(
                            HudRowButton("On", selected = ui.settings.minimap, contentDescription = "Minimap on") { boards.setMinimap(true) },
                            HudRowButton("Off", selected = !ui.settings.minimap, contentDescription = "Minimap off") { boards.setMinimap(false) },
                        ),
                    )
                }
            }
            Text("EXPORT SHARES A PNG OF THE WHOLE BOARD", style = t.type.caption, color = t.colors.textMuted)
        }
    }
}

/** Hands the address to the browser (ACTION_VIEW, no permission); a bare host gets a secure scheme. */
private fun openLink(context: android.content.Context, raw: String) {
    val url = raw.trim().let { if ("://" in it) it else "https" + "://" + it }
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    } catch (_: SecurityException) {
    }
}

private data class PendingEdge(val from: String, val side: Side, val start: Offset, val current: Offset)

/** Touch area of a card's edge and resize handles (half of it hangs outside the card). */
private val HandleTouch = 32.dp
private val HandleDot = 12.dp

/** A note card's text, resolved and cut once per note (not on every recomposition). */
@Immutable
internal data class CardNote(val id: String, val title: String, val snippet: String)

/**
 * Note lookups for the cards of one board: by id, then by vault path, with each note's snippet
 * computed the first time a card shows it. Rebuilt only when the notes or paths change.
 */
internal class BoardNoteIndex(notes: List<Note>, paths: Map<String, String>) {
    private val byId = notes.associateBy { it.id }
    private val idByPath = paths.entries.associate { (id, path) -> path to id }
    private val cards = HashMap<String, CardNote>()

    fun resolve(node: CanvasNode): Note? =
        node.noteId?.let(byId::get) ?: node.file?.let(idByPath::get)?.let(byId::get)

    fun card(node: CanvasNode): CardNote? {
        val n = resolve(node) ?: return null
        return cards.getOrPut(n.id) { CardNote(n.id, noteRowTitle(n), NoteText.snippet(n.body)) }
    }
}

/**
 * The infinite canvas. Cards are laid out once at their world position (one world unit = 1 dp) in
 * one container, and pan + zoom is a single graphicsLayer transform on that container, read from
 * [BoardsViewModel.viewport] in the draw phase: a gesture frame neither recomposes nor re-measures
 * cards. Only cards near the screen are composed; edges are cached curves drawn in one pass under
 * the cards. Selection handles sit above in screen space, so they keep a fixed touch size.
 */
@Composable
private fun BoardCanvas(boards: BoardsViewModel, ui: BoardsUi, notes: List<Note>, notePaths: Map<String, String>, onOpenNote: (String) -> Unit, modifier: Modifier) {
    val latestPaths by rememberUpdatedState(notePaths)
    val t = CybrTheme.tokens
    val density = LocalDensity.current.density
    val vp = boards.viewport
    val latestUi by rememberUpdatedState(ui)
    val latestNotes by rememberUpdatedState(notes)
    val openNote by rememberUpdatedState(onOpenNote)
    var pending by remember { mutableStateOf<PendingEdge?>(null) }
    var viewPx by remember { mutableStateOf(IntSize.Zero) }
    val gridMinor = t.colors.redDeep.copy(alpha = 0.35f)
    val gridMajor = hudFrameColor(t).copy(alpha = 0.35f)
    val edgeColor = t.colors.red
    val edgeSelected = t.colors.cyan
    val edgeColors = HashMap<String, Color>().apply { for (e in ui.doc.edges) boardColor(e.color)?.let { put(e.id, it) } }
    val edgeCache = remember { EdgeCache(::worldPath) }
    val arrowPath = remember { Path() }
    val context = LocalContext.current
    val layer = rememberGraphicsLayer()
    val exportBg = t.colors.bg.toArgb()
    val drawn = remember(ui.doc.nodes) { ui.doc.nodes.filter { it.rendered }.sortedBy { if (it.isGroup) 0 else 1 } }
    // Recomputed per frame (cheap), but only a change in the set recomposes the canvas.
    val visible by remember(drawn) {
        derivedStateOf {
            val v = vp.value
            if (v == null || viewPx == IntSize.Zero) drawn.mapTo(HashSet()) { it.id }
            else BoardCull.visibleIds(drawn, BoardCull.area(v, viewPx.width / density, viewPx.height / density))
        }
    }
    val zoomStep by remember { derivedStateOf { BoardCull.zoomStep(vp.value?.zoom ?: 1f) } }
    val index = remember(notes, notePaths) { BoardNoteIndex(notes, notePaths) }
    val baseConfig = LocalViewConfiguration.current
    val worldConfig = remember(baseConfig) { WorldViewConfiguration(baseConfig) { vp.value?.zoom ?: 1f } }
    val storeKey = System.identityHashCode(boards.store)
    // Export: hide selection and overlays, fit every card, wait two frames, grab the layer, restore.
    LaunchedEffect(ui.exporting) {
        if (!ui.exporting) return@LaunchedEffect
        val saved = boards.state.viewport
        boards.clearSelection()
        boards.fit()
        withFrameNanos { }
        withFrameNanos { }
        val name = latestUi.open ?: "board"
        val ok = runCatching {
            val bitmap = layer.toImageBitmap().asAndroidBitmap()
            val file = withContext(Dispatchers.IO) { BoardExport.writePng(bitmap, File(context.cacheDir, BoardExport.DIR), name, exportBg) }
            shareBoardPng(context, file)
        }.isSuccess
        saved?.let(boards::setViewport)
        boards.exportDone(failed = !ok)
    }
    Box(
        modifier
            .clipToBounds()
            .testTag("board-canvas")
            .drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
            }
            .onSizeChanged {
                viewPx = it
                boards.setViewSize(it.width / density, it.height / density)
            }
            .pointerInputTapAndTransform(
                onTap = { p ->
                    val u = latestUi
                    val v = boards.state.viewport ?: Viewport()
                    val world = v.toWorld(p.x / density, p.y / density)
                    val edge = BoardGeometry.edgeAt(u.doc, world, slop = 14f / v.zoom)
                    if (edge != null) boards.selectEdge(edge.id) else boards.clearSelection()
                },
                onDoubleTap = { boards.fit() },
                onTransform = { centroid, pan, zoom ->
                    val v = boards.state.viewport ?: Viewport()
                    boards.setViewport(v.transformed(centroid.x / density, centroid.y / density, zoom, pan.x / density, pan.y / density))
                },
            )
            .drawBehind {
                val v = vp.value ?: Viewport()
                drawGrid(v, gridMinor, gridMajor)
                val area = BoardCull.area(v, size.width / density, size.height / density, margin = 0.05f)
                drawEdges(edgeCache.entries(ui.doc), v, area, ui.selectedEdge, edgeColors, edgeColor, edgeSelected, arrowPath)
            },
    ) {
        // The world: one transform for every card.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val v = vp.value ?: Viewport()
                    translationX = v.panX * density
                    translationY = v.panY * density
                    scaleX = v.zoom
                    scaleY = v.zoom
                    transformOrigin = TransformOrigin(0f, 0f)
                },
        ) {
            // Card gestures run in world units inside the scaled layer; keep their touch slop
            // constant on screen (as before the layer) by scaling it with the live zoom.
            CompositionLocalProvider(LocalViewConfiguration provides worldConfig) {
                // Groups first, so they sit behind every card.
                for (node in drawn) {
                    if (node.id !in visible && node.id != ui.selectedNode) continue
                    key(node.id) {
                        BoardCard(
                            node = node,
                            zoom = zoomStep,
                            selected = node.id == ui.selectedNode,
                            note = if (node.kind == CardKind.NOTE) index.card(node) else null,
                            storeKey = storeKey,
                            readFile = boards.store::readFile,
                            onTap = {
                                val n = latestUi.doc.node(node.id) ?: return@BoardCard
                                val note = NoteRefs.resolve(n, latestNotes, latestPaths)
                                when {
                                    n.kind == CardKind.NOTE && note != null -> openNote(note.id)
                                    latestUi.selectedNode == n.id -> boards.editCard(n.id)
                                    else -> boards.select(n.id)
                                }
                            },
                            onSelect = { boards.select(node.id) },
                            onToggleTask = { boards.toggleTask(node.id) },
                            onMove = { x, y -> boards.moveTo(node.id, x, y) },
                            onDragEnd = boards::endDrag,
                        )
                    }
                }
            }
        }
        val selected = ui.selectedNode?.let { id -> ui.doc.node(id) }
        if (selected != null) {
            SelectionHandles(
                node = selected,
                viewport = vp,
                onResize = { w, h -> boards.resizeTo(selected.id, w, h) },
                onDragEnd = boards::endDrag,
                onEdgeStart = { side, start -> pending = PendingEdge(selected.id, side, start, start) },
                onEdgeDrag = { delta -> pending = pending?.let { it.copy(current = it.current + delta) } },
                onEdgeEnd = {
                    val p = pending
                    pending = null
                    if (p != null) {
                        val u = latestUi
                        val v = boards.state.viewport ?: Viewport()
                        val world = v.toWorld(p.current.x / density, p.current.y / density)
                        val target = BoardGeometry.nodeAt(u.doc, world, except = p.from)
                        if (target != null) boards.connect(p.from, p.side, target.id, BoardGeometry.facingSide(target, world))
                    }
                },
            )
        }
        val p = pending
        if (p != null) {
            Box(
                Modifier.fillMaxSize().drawBehind {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
                    drawLine(edgeSelected, p.start, p.current, strokeWidth = 2.dp.toPx(), pathEffect = dash)
                    drawArrowHead(p.current, p.current - p.start, edgeSelected, 1f, arrowPath)
                    drawCircle(edgeSelected, radius = 6.dp.toPx(), center = p.current, style = Stroke(2.dp.toPx()))
                },
            )
        }
        if (!ui.exporting) {
            BoardToolbar(boards, ui, Modifier.align(Alignment.TopEnd).padding(t.spacing.s))
            if (ui.settings.minimap) BoardMinimap(boards, ui, Modifier.align(Alignment.BottomEnd).padding(t.spacing.s))
        }
    }
}

/** Touch slop divided by the live zoom, for gestures inside the board's scaled world layer. */
private class WorldViewConfiguration(private val base: ViewConfiguration, private val zoom: () -> Float) : ViewConfiguration by base {
    override val touchSlop: Float get() = base.touchSlop / zoom().coerceAtLeast(0.01f)
}

/** An edge curve as a path in world units (scaled to the screen when drawn). */
private fun worldPath(c: List<Pt>): Path = Path().apply {
    moveTo(c[0].x, c[0].y)
    cubicTo(c[1].x, c[1].y, c[2].x, c[2].y, c[3].x, c[3].y)
}


/** Over the canvas, top right: COLOUR / EDIT for the selection, VIEW (board settings) always. */
@Composable
private fun BoardToolbar(boards: BoardsViewModel, ui: BoardsUi, modifier: Modifier) {
    val node = ui.selectedNode?.let { ui.doc.node(it) }
    val editable = node?.kind in setOf(CardKind.TEXT, CardKind.TASK, CardKind.LINK, CardKind.GROUP)
    val buttons = buildList {
        if (ui.hasSelection) add(HudRowButton("Colour", contentDescription = "Colour tag", onClick = boards::openColorPicker))
        if (node != null && editable) add(HudRowButton("Edit", contentDescription = "Edit card") { boards.editCard(node.id) })
        add(HudRowButton("View", contentDescription = "Board settings", onClick = boards::openBoardSettings))
    }
    HudWindowButtonRow(buttons, modifier)
}

/**
 * Minimap: every card as a block, the visible area as a cyan frame. Tap jumps there. It follows
 * the viewport at most ~15 times a second, so a pan does not redraw it every frame.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
@Composable
private fun BoardMinimap(boards: BoardsViewModel, ui: BoardsUi, modifier: Modifier) {
    val t = CybrTheme.tokens
    val frame = hudFrameColor(t)
    val view by produceState(boards.viewport.value ?: Viewport(), boards) {
        snapshotFlow { boards.viewport.value }.conflate().collect { v ->
            if (v != null) value = v
            delay(MINIMAP_FRAME_MS)
        }
    }
    val size = boards.viewSize()
    val drawn = remember(ui.doc.nodes) { ui.doc.nodes.filter { it.rendered } }
    val colors = drawn.map { boardColor(it.color) ?: if (it.isGroup) frame else t.colors.textMuted }
    val visTop = view.toWorld(0f, 0f)
    val visBottom = view.toWorld(size.first, size.second)
    val map = BoardMinimapMath.bounds(drawn, visTop, visBottom)
    val latest by rememberUpdatedState(map)
    Box(
        modifier
            .size(MinimapW, MinimapH)
            .testTag("minimap")
            .semantics { contentDescription = "Minimap" }
            .background(t.colors.surface1.copy(alpha = 0.9f))
            .border(1.dp, frame)
            .pointerInput(Unit) {
                detectTapGestures { p ->
                    val w = latest.toWorld(p.x / this.size.width, p.y / this.size.height)
                    boards.jumpTo(w.x, w.y)
                }
            }
            .drawBehind {
                for ((i, n) in drawn.withIndex()) {
                    val a = map.toUnit(Pt(n.x.toFloat(), n.y.toFloat()))
                    val b = map.toUnit(Pt((n.x + n.width).toFloat(), (n.y + n.height).toFloat()))
                    val tl = Offset(a.x * this.size.width, a.y * this.size.height)
                    val sz = androidx.compose.ui.geometry.Size((b.x - a.x) * this.size.width, (b.y - a.y) * this.size.height)
                    val c = colors[i]
                    if (n.isGroup) drawRect(c, tl, sz, style = Stroke(1f)) else drawRect(c.copy(alpha = 0.8f), tl, sz)
                }
                val a = map.toUnit(visTop)
                val b = map.toUnit(visBottom)
                drawRect(
                    t.colors.cyan,
                    Offset(a.x * this.size.width, a.y * this.size.height),
                    androidx.compose.ui.geometry.Size((b.x - a.x) * this.size.width, (b.y - a.y) * this.size.height),
                    style = Stroke(1.dp.toPx()),
                )
            },
    )
}

private const val MINIMAP_FRAME_MS = 66L


private val MinimapW = 132.dp
private val MinimapH = 96.dp

/** Shares an exported PNG through the system share sheet (FileProvider, read grant only). */
private fun shareBoardPng(context: android.content.Context, file: File) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".exports", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share board").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * One card at its world position and world size, inside the board's transform layer. It only
 * recomposes when its node, selection, zoom step or note text changes (not on pan/zoom frames).
 */
@Composable
private fun BoardCard(
    node: CanvasNode,
    zoom: Float,
    selected: Boolean,
    note: CardNote?,
    storeKey: Int,
    readFile: (String) -> ByteArray?,
    onTap: () -> Unit,
    onSelect: () -> Unit,
    onToggleTask: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onDragEnd: () -> Unit,
) {
    val density = LocalDensity.current.density
    val latestNode by rememberUpdatedState(node)
    val tap by rememberUpdatedState(onTap)
    val select by rememberUpdatedState(onSelect)
    val move by rememberUpdatedState(onMove)
    val dragEnd by rememberUpdatedState(onDragEnd)
    // Position at drag start; the drag adds the running total (in world units: the layer is scaled).
    val start = remember { IntArray(2) }
    BoardPerf.CountCard()
    // Card body: tap, long-press select, drag to move. A group only reacts on its label strip,
    // so the grid inside it still pans.
    val input = Modifier.pointerInputCard(
        key = node.id,
        onTap = { tap() },
        onLongPress = { select() },
        onDragStart = {
            start[0] = latestNode.x
            start[1] = latestNode.y
            select()
        },
        onDrag = { total -> move(start[0] + (total.x / density).roundToInt(), start[1] + (total.y / density).roundToInt()) },
        onDragEnd = { dragEnd() },
    )
    Box(
        Modifier
            .boardPerfMeasured()
            .offset { IntOffset((node.x * density).roundToInt(), (node.y * density).roundToInt()) }
            .wrapContentSize(Alignment.TopStart, unbounded = true)
            .requiredSize(node.width.dp, node.height.dp)
            .testTag("card-${node.id}")
            .then(if (node.isGroup) Modifier else input),
    ) {
        CardBody(node, selected, zoom, note, storeKey, readFile, onToggleTask)
        if (node.isGroup) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(GROUP_LABEL_HEIGHT)
                    .testTag("group-label-${node.id}")
                    .then(input),
            )
        }
    }
}

/**
 * Arrow and resize handles of the selected card, in screen space over the board so they keep a
 * fixed touch size at any zoom. Placed from the live viewport in the layout phase.
 */
@Composable
private fun SelectionHandles(
    node: CanvasNode,
    viewport: State<Viewport?>,
    onResize: (Int, Int) -> Unit,
    onDragEnd: () -> Unit,
    onEdgeStart: (Side, Offset) -> Unit,
    onEdgeDrag: (Offset) -> Unit,
    onEdgeEnd: () -> Unit,
) {
    val t = CybrTheme.tokens
    val density = LocalDensity.current.density
    val latestNode by rememberUpdatedState(node)
    val resize by rememberUpdatedState(onResize)
    val dragEnd by rememberUpdatedState(onDragEnd)
    val edgeStart by rememberUpdatedState(onEdgeStart)
    val edgeDrag by rememberUpdatedState(onEdgeDrag)
    val edgeEnd by rememberUpdatedState(onEdgeEnd)
    val start = remember { IntArray(2) }
    val touch = HandleTouch.value
    Box(
        Modifier.layout { m, _ ->
            val v = viewport.value ?: Viewport()
            val s = v.toScreen(Pt(node.x.toFloat(), node.y.toFloat()))
            val w = ((node.width * v.zoom + touch) * density).roundToInt().coerceAtLeast(1)
            val h = ((node.height * v.zoom + touch) * density).roundToInt().coerceAtLeast(1)
            val p = m.measure(Constraints.fixed(w, h))
            layout(p.width, p.height) { p.place(((s.x - touch / 2) * density).roundToInt(), ((s.y - touch / 2) * density).roundToInt()) }
        },
    ) {
        val sideAligns = listOf(
            Side.TOP to Alignment.TopCenter,
            Side.RIGHT to Alignment.CenterEnd,
            Side.BOTTOM to Alignment.BottomCenter,
            Side.LEFT to Alignment.CenterStart,
        )
        for ((side, align) in sideAligns) {
            Handle(
                Modifier
                    .align(align)
                    .testTag("handle-${node.id}-${side.json}")
                    .semantics { contentDescription = "Draw arrow from ${side.json}" }
                    .pointerInputDrag(
                        key = "${node.id}-${side.json}",
                        onStart = {
                            val s = (viewport.value ?: Viewport()).toScreen(BoardGeometry.anchor(latestNode, side))
                            edgeStart(side, Offset(s.x * density, s.y * density))
                        },
                        onDrag = { delta, _ -> edgeDrag(delta) },
                        onEnd = { edgeEnd() },
                    ),
                t.colors.cyan,
                square = false,
            )
        }
        Handle(
            Modifier
                .align(Alignment.BottomEnd)
                .testTag("resize-${node.id}")
                .semantics { contentDescription = "Resize card" }
                .pointerInputDrag(
                    key = "${node.id}-resize",
                    onStart = {
                        start[0] = latestNode.width
                        start[1] = latestNode.height
                    },
                    onDrag = { _, total ->
                        val z = viewport.value?.zoom ?: 1f
                        resize(start[0] + (total.x / density / z).roundToInt(), start[1] + (total.y / density / z).roundToInt())
                    },
                    onEnd = { dragEnd() },
                ),
            t.colors.gold,
            square = true,
        )
    }
}

@Composable
private fun Handle(modifier: Modifier, color: Color, square: Boolean) {
    val t = CybrTheme.tokens
    Box(modifier.size(HandleTouch), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(HandleDot)
                .background(t.colors.bg)
                .border(2.dp, color)
                .then(if (square) Modifier else Modifier.padding(3.dp).background(color)),
        )
    }
}

@Composable
private fun CardBody(node: CanvasNode, selected: Boolean, zoom: Float, note: CardNote?, storeKey: Int, readFile: (String) -> ByteArray?, onToggleTask: () -> Unit) {
    val t = CybrTheme.tokens
    val color = boardColor(node.color)
    BoardPerf.CountBody()
    when (node.kind) {
        CardKind.GROUP -> BoardCardFrame(node.label.orEmpty().ifBlank { "GROUP" }, t.colors.text, selected, Modifier.fillMaxSize(), zoom, color, variant = BoardCardVariant.Group) {}
        CardKind.TASK -> {
            val task = node.task!!
            val done = task.status == TaskStatus.DONE
            BoardCardFrame("TASK", t.colors.cyan, selected, Modifier.fillMaxSize(), zoom, color, dimmed = done, style = BoardCardStyle(showTag = false, padding = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BoardTaskCheck(task.status, color, onToggleTask)
                    Column(Modifier.weight(1f)) {
                        Text(task.title, style = boardTaskTitleStyle(done), color = t.colors.text, maxLines = 2)
                        val meta = buildString {
                            append(task.status.name)
                            task.due?.let { append("  DUE ").append(it) }
                        }
                        Text(meta, style = t.type.caption, color = if (task.status == TaskStatus.DOING) t.colors.gold else t.colors.textMuted, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        CardKind.NOTE -> BoardCardFrame("NOTE", t.colors.red, selected, Modifier.fillMaxSize(), zoom, color) {
            if (note == null) {
                Text("MISSING NOTE", style = t.type.title, color = t.colors.error, maxLines = 1)
                Text(node.file.orEmpty(), style = t.type.caption, color = t.colors.textMuted, maxLines = 2)
            } else {
                Text(note.title, style = t.type.title, color = t.colors.text, maxLines = 2)
                Text(note.snippet, style = t.type.caption, color = t.colors.textMuted)
            }
        }
        CardKind.TEXT -> BoardCardFrame("TEXT", t.colors.gold, selected, Modifier.fillMaxSize(), zoom, color) {
            Text(node.text.orEmpty(), style = t.type.body, color = t.colors.text)
        }
        CardKind.LINK -> BoardCardFrame("LINK", t.colors.cyan, selected, Modifier.fillMaxSize(), zoom, color) {
            val url = node.url.orEmpty()
            Text(linkHost(url).uppercase(), style = t.type.title, color = t.colors.cyan, maxLines = 1)
            Text(url, style = t.type.caption, color = t.colors.textMuted, maxLines = 3)
        }
        CardKind.IMAGE -> BoardCardFrame("IMAGE", t.colors.green, selected, Modifier.fillMaxSize(), zoom, color, style = BoardCardStyle(bleed = true)) {
            val path = node.file.orEmpty()
            // Decode for the card's size on screen, in power-of-two zoom steps (so a zoom gesture
            // reloads at most once per doubling); the last picture stays up while the next loads.
            val density = LocalDensity.current.density
            val scale = density * BoardImages.zoomBucket(zoom)
            val tw = (node.width * scale).roundToInt().coerceIn(1, BoardImages.MAX_SIDE)
            val th = (node.height * scale).roundToInt().coerceIn(1, BoardImages.MAX_SIDE)
            val key = BoardImages.key(storeKey, path, tw, th)
            val shown = remember(path) { mutableStateOf<ImageBitmap?>(null) }
            BoardImages.cached(key)?.let { if (shown.value !== it) shown.value = it }
            LaunchedEffect(key) {
                BoardImages.load(key, path, tw, th, readFile)?.let { shown.value = it }
            }
            val bitmap = shown.value
            Box(Modifier.fillMaxSize().padding(top = 2.dp)) {
                val b = bitmap
                if (b != null) {
                    Image(b, contentDescription = "Image card", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Text(path, style = t.type.caption, color = t.colors.textMuted, modifier = Modifier.padding(8.dp), maxLines = 2)
                }
            }
        }
        else -> BoardCardFrame("FILE", t.colors.textMuted, selected, Modifier.fillMaxSize(), zoom, color) {
            Text(node.file.orEmpty(), style = t.type.caption, color = t.colors.text, maxLines = 3)
        }
    }
}


internal fun linkHost(url: String): String =
    url.substringAfter("://").substringBefore('/').substringBefore('?').ifBlank { url }

/**
 * Picture cards: decoded off the main thread (at most two at a time) at about the card's size on
 * screen, never the full photo, and kept in a memory LRU so panning back or a second card with
 * the same picture does not read or decode it again.
 */
internal object BoardImages {
    const val MAX_SIDE = 1024
    private val cache = CostLru<String, ImageBitmap>(
        maxCost = (Runtime.getRuntime().maxMemory() / 8).coerceIn(16L shl 20, 96L shl 20),
        cost = { it.width.toLong() * it.height * 4 },
    )
    private val gate = Semaphore(2)

    /** Zoom rounded up to a power of two in 0.25..2, for the decode size. */
    fun zoomBucket(zoom: Float): Float {
        var z = 0.25f
        while (z < zoom && z < 2f) z *= 2f
        return z
    }

    fun key(store: Int, path: String, w: Int, h: Int) = "$store|$path|${w}x$h"

    fun cached(key: String): ImageBitmap? = cache[key]

    suspend fun load(key: String, path: String, w: Int, h: Int, readFile: (String) -> ByteArray?): ImageBitmap? =
        withContext(Dispatchers.IO) {
            gate.withPermit {
                cache[key] ?: readFile(path)?.let { decodeFor(it, w, h) }?.also { cache.put(key, it) }
            }
        }

    /** Decodes [bytes] at a power-of-two sample, then scales to cover [w] x [h]; null on failure. */
    private fun decodeFor(bytes: ByteArray, w: Int, h: Int): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val sample = ImageSizing.sampleSize(bounds.outWidth, bounds.outHeight, w, h)
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return@runCatching null
        val (cw, ch) = ImageSizing.coverSize(raw.width, raw.height, w, h)
        val sized = if (cw < raw.width) raw.scale(cw, ch).also { if (it !== raw) raw.recycle() } else raw
        sized.prepareToDraw()
        sized.asImageBitmap()
    }.getOrNull()
}


/**
 * The board grid (app-side: the kit has no grid background). Minor lines every 24 world units and
 * major every 5 minor; when zoomed out the steps grow by 5x so minor lines stay at least 14dp apart.
 */
private fun DrawScope.drawGrid(v: Viewport, minor: Color, major: Color) {
    var world = 24f
    while (world * v.zoom < 14f) world *= 5f
    val stepMinor = world * v.zoom * density
    val stepMajor = stepMinor * 5f
    val px = v.panX * density
    val py = v.panY * density
    fun lines(step: Float, color: Color, width: Float) {
        var x = px - floor(px / step) * step
        while (x < size.width) { drawLine(color, Offset(x, 0f), Offset(x, size.height), width); x += step }
        var y = py - floor(py / step) * step
        while (y < size.height) { drawLine(color, Offset(0f, y), Offset(size.width, y), width); y += step }
    }
    lines(stepMinor, minor, 1f)
    lines(stepMajor, major, 1.dp.toPx())
}

/**
 * Every edge in one pass: cached world-space curves under one transform, skipping curves outside
 * [area]; arrow heads in screen space with one reused path.
 */
private fun DrawScope.drawEdges(
    entries: List<EdgeCache.Entry<Path>>,
    v: Viewport,
    area: WorldRect,
    selectedEdge: String?,
    colors: Map<String, Color>,
    normal: Color,
    selected: Color,
    arrow: Path,
) {
    val dens = density
    val s = v.zoom * dens
    val k = v.zoom.coerceIn(0.5f, 1.5f)
    val thin = Stroke(2.dp.toPx() * k / s)
    val thick = Stroke(3.dp.toPx() * k / s)
    withTransform({
        translate(v.panX * dens, v.panY * dens)
        scale(s, s, pivot = Offset.Zero)
    }) {
        for (e in entries) {
            val b = e.bounds
            if (!area.intersects(b.left, b.top, b.right, b.bottom)) continue
            val sel = e.edge.id == selectedEdge
            drawPath(e.path, if (sel) selected else colors[e.edge.id] ?: normal, style = if (sel) thick else thin)
        }
    }
    fun screen(p: Pt) = Offset((p.x * v.zoom + v.panX) * dens, (p.y * v.zoom + v.panY) * dens)
    for (e in entries) {
        val edge = e.edge
        if (!edge.toArrow && !edge.fromArrow) continue
        val b = e.bounds
        if (!area.intersects(b.left, b.top, b.right, b.bottom)) continue
        val color = if (edge.id == selectedEdge) selected else colors[edge.id] ?: normal
        val c = e.curve
        if (edge.toArrow) drawArrowHead(screen(c[3]), screen(c[3]) - screen(c[2]), color, v.zoom, arrow)
        if (edge.fromArrow) drawArrowHead(screen(c[0]), screen(c[0]) - screen(c[1]), color, v.zoom, arrow)
    }
}

private fun DrawScope.drawArrowHead(tip: Offset, direction: Offset, color: Color, zoom: Float, path: Path) {
    val len = direction.getDistance()
    if (len == 0f) return
    val d = direction / len
    val n = Offset(-d.y, d.x)
    val size = 12.dp.toPx() * zoom.coerceIn(0.5f, 1.5f)
    val base = tip - d * size
    path.rewind()
    path.moveTo(tip.x, tip.y)
    path.lineTo(base.x + n.x * size * 0.55f, base.y + n.y * size * 0.55f)
    path.lineTo(base.x - n.x * size * 0.55f, base.y - n.y * size * 0.55f)
    path.close()
    drawPath(path, color)
}


// ---- gestures ----

private fun Modifier.pointerInputTapAndTransform(
    onTap: (Offset) -> Unit,
    onDoubleTap: () -> Unit,
    onTransform: (centroid: Offset, pan: Offset, zoom: Float) -> Unit,
): Modifier = this
    .pointerInput(Unit) { detectTapGestures(onTap = onTap, onDoubleTap = { onDoubleTap() }) }
    .pointerInput(Unit) { detectTransformGestures { centroid, pan, zoom, _ -> onTransform(centroid, pan, zoom) } }

private fun Modifier.pointerInputCard(
    key: Any,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (total: Offset) -> Unit,
    onDragEnd: () -> Unit,
): Modifier = this
    .pointerInput(key) { detectTapGestures(onTap = { onTap() }, onLongPress = { onLongPress() }) }
    .pointerInput(key) {
        var total = Offset.Zero
        detectDragGestures(
            onDragStart = { total = Offset.Zero; onDragStart() },
            onDragEnd = { onDragEnd() },
            onDragCancel = { onDragEnd() },
        ) { change, delta ->
            change.consume()
            total += delta
            onDrag(total)
        }
    }

/** Drag on a handle. [onDrag] gets the step and the running total. */
private fun Modifier.pointerInputDrag(
    key: Any,
    onStart: () -> Unit,
    onDrag: (delta: Offset, total: Offset) -> Unit,
    onEnd: () -> Unit,
): Modifier = this.pointerInput(key) {
    var total = Offset.Zero
    detectDragGestures(
        onDragStart = { total = Offset.Zero; onStart() },
        onDragEnd = { onEnd() },
        onDragCancel = { onEnd() },
    ) { change, delta ->
        change.consume()
        total += delta
        onDrag(delta, total)
    }
}
