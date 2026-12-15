package com.oni3xe.cybrnotes.boards

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.oni3xe.cybrnotes.data.IoQueue
import java.util.UUID

sealed class BoardPrompt {
    data object Create : BoardPrompt()
    data class Rename(val name: String) : BoardPrompt()
    /** [nodeId] null adds a new card. */
    data class Text(val nodeId: String?) : BoardPrompt()
    data class Url(val nodeId: String?) : BoardPrompt()
    /** Task editor; the draft lives in [BoardsUi.taskDraft]. */
    data class Task(val nodeId: String?) : BoardPrompt()
    /** Group label; [nodeId] null adds a new group. */
    data class Group(val nodeId: String?) : BoardPrompt()
}

data class BoardsUi(
    val boards: List<BoardInfo> = emptyList(),
    val open: String? = null,
    val doc: CanvasDoc = CanvasDoc(),
    /** Null until the board view knows its size and fits the cards. */
    val viewport: Viewport? = null,
    val selectedNode: String? = null,
    val selectedEdge: String? = null,
    val menuBoard: String? = null,
    val pendingDeleteBoard: String? = null,
    val prompt: BoardPrompt? = null,
    val promptText: String = "",
    val addMenu: Boolean = false,
    val notePicker: Boolean = false,
    val taskDraft: TaskLine = TaskLine(""),
    val colorPicker: Boolean = false,
    val boardSettings: Boolean = false,
    val settings: BoardSettings = BoardSettings(),
    /** The board view is rendering a fit-all PNG; selection and overlays are hidden. */
    val exporting: Boolean = false,
    val error: String? = null,
) {
    val hasSelection: Boolean get() = selectedNode != null || selectedEdge != null
    val dialogOpen: Boolean
        get() = menuBoard != null || pendingDeleteBoard != null || prompt != null || addMenu || notePicker ||
            colorPicker || boardSettings || error != null

    /** The colour of the selected node or edge (null = none or nothing selected). */
    val selectedColor: String?
        get() = selectedNode?.let { doc.node(it)?.color } ?: selectedEdge?.let { doc.edge(it)?.color }
}

/**
 * Boards list and one open board. Every card edit autosaves the board file; drags save once on
 * release. A board that failed to load is not overwritten.
 */
class BoardsViewModel(
    val store: BoardStore,
    private val newId: () -> String = { UUID.randomUUID().toString().replace("-", "").take(16) },
    private val today: () -> java.time.LocalDate = { java.time.LocalDate.now() },
    private val io: IoQueue = IoQueue.Direct,
) : ViewModel() {
    var state: BoardsUi = BoardsUi()
        private set
    private var listener: ((BoardsUi) -> Unit)? = null
    private val viewportNow = mutableStateOf<Viewport?>(null)

    /**
     * The live viewport as Compose state. Pan/zoom frames ([setViewport]) update only this (and
     * [state]) without notifying the screen listener, so a gesture frame re-draws the board's one
     * transform layer instead of recomposing the screen. Read it in layout/draw lambdas.
     */
    val viewport: State<Viewport?> get() = viewportNow
    private var viewSize: Pair<Float, Float> = 360f to 600f
    private var added = 0

    /** Start positions of the node being dragged and, for a group, its members. */
    private var dragOrigin: Map<String, Pair<Int, Int>> = emptyMap()

    init {
        bg({ store.loadSettings() to store.list() }) { (settings, boards) -> publish(state.copy(settings = settings, boards = boards)) }
    }

    fun observe(onChange: ((BoardsUi) -> Unit)?) {
        listener = onChange
        if (onChange != null) onChange(state)
    }

    fun refresh() = bg({ store.list() }) { publish(state.copy(boards = it)) }

    /** Store work on [io]; a failure shows its message. */
    private fun <T> bg(work: () -> T, onError: (BoardStoreException) -> Unit = ::fail, ok: (T) -> Unit) {
        io.run(work) { r ->
            r.fold(ok) { e -> onError(e as? BoardStoreException ?: BoardStoreException(BoardStore.SAVE)) }
        }
    }

    /**
     * First Boards-tab visit: when no board exists and the seed never ran, write "Test Board".
     * [notes] supplies (note id, path) pairs (creating sample notes if needed); [image] the asset bytes.
     * The marker is written either way, so a deleted Test Board never comes back.
     */
    fun ensureSeeded(notes: () -> List<Pair<String, String>>, image: () -> ByteArray?): Boolean =
        ensureSeededWith({ done -> done(notes()) }, image)

    /** [ensureSeeded] with [notes] answering later (the sample notes are written on the IO queue first). */
    fun ensureSeededWith(notes: ((List<Pair<String, String>>) -> Unit) -> Unit, image: () -> ByteArray?): Boolean {
        var seeded = false
        bg({
            when {
                store.isSeeded() -> false
                store.list().isNotEmpty() -> false.also { store.markSeeded() }
                else -> true
            }
        }) { needed ->
            if (!needed) return@bg
            notes { picked ->
                bg({
                    val imagePath = runCatching { store.ensureAttachment(BoardSeed.IMAGE_PATH, image) }.getOrNull()
                    store.create(BoardSeed.NAME, BoardSeed.board(picked, imagePath, today()))
                    store.markSeeded()
                    store.list()
                }) { boards ->
                    seeded = true
                    publish(state.copy(boards = boards))
                }
            }
        }
        return seeded
    }

    // ---- list ----

    fun beginCreate() = publish(state.copy(prompt = BoardPrompt.Create, promptText = "", menuBoard = null))
    fun openMenu(name: String) = publish(state.copy(menuBoard = name))
    fun closeMenu() = publish(state.copy(menuBoard = null))
    fun beginRename(name: String) = publish(state.copy(menuBoard = null, prompt = BoardPrompt.Rename(name), promptText = name))
    fun requestDelete(name: String) = publish(state.copy(menuBoard = null, pendingDeleteBoard = name))
    fun cancelDelete() = publish(state.copy(pendingDeleteBoard = null))

    fun confirmDelete() {
        val name = state.pendingDeleteBoard ?: return
        bg({ store.delete(name); store.list() }, onError = { e -> publish(state.copy(pendingDeleteBoard = null)); fail(e) }) { boards ->
            val closing = state.open == name
            publish(
                state.copy(
                    pendingDeleteBoard = null,
                    boards = boards,
                    open = if (closing) null else state.open,
                    doc = if (closing) CanvasDoc() else state.doc,
                ),
            )
        }
    }

    fun editPrompt(value: String) = publish(state.copy(promptText = value))
    fun cancelPrompt() = publish(state.copy(prompt = null, promptText = ""))

    fun confirmPrompt() {
        val text = state.promptText
        try {
            when (val p = state.prompt) {
                BoardPrompt.Create -> {
                    if (text.isBlank()) return
                    bg({ store.create(text.trim()).let { it to store.list() } }) { (name, boards) ->
                        publish(state.copy(prompt = null, promptText = "", boards = boards))
                        open(name)
                    }
                }
                is BoardPrompt.Rename -> {
                    if (text.isBlank()) return
                    bg({ store.rename(p.name, text.trim()).let { it to store.list() } }) { (name, boards) ->
                        publish(
                            state.copy(
                                prompt = null,
                                promptText = "",
                                boards = boards,
                                open = if (state.open == p.name) name else state.open,
                            ),
                        )
                    }
                }
                is BoardPrompt.Text -> {
                    publish(state.copy(prompt = null, promptText = ""))
                    if (p.nodeId == null) {
                        if (text.isNotBlank()) addNode { x, y -> CanvasNode.text(newId(), x, y, 260, 120, text) }
                    } else {
                        state.doc.node(p.nodeId)?.let { change(state.doc.replace(it.withText(text))) }
                    }
                }
                is BoardPrompt.Url -> {
                    publish(state.copy(prompt = null, promptText = ""))
                    val url = text.trim()
                    if (url.isEmpty()) return
                    if (p.nodeId == null) {
                        addNode { x, y -> CanvasNode.link(newId(), x, y, 280, 100, url) }
                    } else {
                        state.doc.node(p.nodeId)?.let { change(state.doc.replace(it.withUrl(url))) }
                    }
                }
                is BoardPrompt.Task -> {
                    val draft = state.taskDraft.copy(title = text.replace('\n', ' ').trim())
                    if (draft.title.isEmpty()) return
                    publish(state.copy(prompt = null, promptText = ""))
                    if (p.nodeId == null) {
                        addNode { x, y -> CanvasNode.task(newId(), x, y, 260, 72, draft) }
                    } else {
                        state.doc.node(p.nodeId)?.let { change(state.doc.replace(it.withTask(draft))) }
                    }
                }
                is BoardPrompt.Group -> {
                    val label = text.trim().ifEmpty { "Group" }
                    publish(state.copy(prompt = null, promptText = ""))
                    if (p.nodeId == null) {
                        addNode(behind = true) { x, y -> CanvasNode.group(newId(), x, y, 480, 320, label) }
                    } else {
                        state.doc.node(p.nodeId)?.let { change(state.doc.replace(it.withLabel(label))) }
                    }
                }
                null -> Unit
            }
        } catch (e: BoardStoreException) {
            fail(e)
        }
    }

    // ---- tasks ----

    fun chooseTask() = publish(state.copy(addMenu = false, prompt = BoardPrompt.Task(null), promptText = "", taskDraft = TaskLine("")))
    fun setTaskStatus(status: TaskStatus) = publish(state.copy(taskDraft = state.taskDraft.copy(status = status)))
    fun setTaskDue(due: java.time.LocalDate?) = publish(state.copy(taskDraft = state.taskDraft.copy(due = due)))

    /** The card's checkbox: todo / doing -> done, done -> todo. */
    fun toggleTask(id: String) {
        val n = state.doc.node(id) ?: return
        val t = n.task ?: return
        change(state.doc.replace(n.withTask(t.copy(status = t.status.next()))))
    }

    // ---- groups ----

    fun chooseGroup() = publish(state.copy(addMenu = false, prompt = BoardPrompt.Group(null), promptText = ""))

    // ---- colours ----

    fun openColorPicker() { if (state.hasSelection) publish(state.copy(colorPicker = true)) }
    fun closeColorPicker() = publish(state.copy(colorPicker = false))

    /** Sets (or clears, with null) the colour of the selected node or edge. */
    fun setColor(color: String?) {
        val doc = state.doc
        val next = when {
            state.selectedNode != null -> doc.node(state.selectedNode!!)?.let { doc.replace(it.withColor(color)) }
            state.selectedEdge != null -> doc.edge(state.selectedEdge!!)?.let { doc.replaceEdge(it.withColor(color)) }
            else -> null
        } ?: return
        publish(state.copy(colorPicker = false))
        change(next)
    }

    // ---- board settings, minimap, export ----

    fun openBoardSettings() = publish(state.copy(boardSettings = true))
    fun closeBoardSettings() = publish(state.copy(boardSettings = false))

    fun setSnap(on: Boolean) = saveSettings(state.settings.copy(snap = on))
    fun setMinimap(on: Boolean) = saveSettings(state.settings.copy(minimap = on))

    private fun saveSettings(next: BoardSettings) {
        publish(state.copy(settings = next))
        bg({ store.saveSettings(next) }) {}
    }

    /** Centres the view on world point ([x], [y]) (minimap tap). */
    fun jumpTo(x: Float, y: Float) {
        val v = state.viewport ?: Viewport()
        publish(state.copy(viewport = Viewport(viewSize.first / 2f - x * v.zoom, viewSize.second / 2f - y * v.zoom, v.zoom)))
    }

    fun requestExport() = publish(state.copy(boardSettings = false, exporting = true))
    fun exportDone(failed: Boolean = false) = publish(state.copy(exporting = false, error = if (failed) EXPORT_FAILED else state.error))

    // ---- open board ----

    fun open(name: String) {
        bg({ store.load(name) }) { doc ->
            publish(state.copy(open = name, doc = doc, viewport = null, selectedNode = null, selectedEdge = null, menuBoard = null))
        }
    }

    fun close() {
        publish(state.copy(open = null, doc = CanvasDoc(), viewport = null, selectedNode = null, selectedEdge = null, addMenu = false, notePicker = false))
        refresh()
    }

    /** Rewrites note-card paths that went stale after a note was renamed or moved. */
    fun syncNotePaths(paths: Map<String, String>) {
        NoteRefs.retarget(state.doc, paths)?.let(::change)
    }

    /** The same for every board file that is not open (a renamed note keeps resolving in Obsidian). */
    fun syncAllNotePaths(paths: Map<String, String>): Int {
        val open = state.open
        var count = 0
        io.run({
            var n = 0
            for ((name, doc) in store.loadAll()) {
                if (name == open) continue
                val next = NoteRefs.retarget(doc, paths) ?: continue
                if (runCatching { store.save(name, next) }.isSuccess) n++
            }
            n
        }) { count = it.getOrDefault(0) }
        return count
    }

    /**
     * Rescan (app resume, pull to refresh): the board list, and the open board when its file changed
     * on disk. A board whose file is gone closes with a message instead of failing.
     */
    fun rescan() {
        val name = state.open ?: return refresh()
        bg({ Triple(store.exists(name), if (store.exists(name)) runCatching { store.load(name) }.getOrNull() else null, store.list()) }) { (exists, disk, boards) ->
            if (state.open != name) return@bg publish(state.copy(boards = boards))
            when {
                !exists -> publish(
                    state.copy(
                        open = null, doc = CanvasDoc(), viewport = null, selectedNode = null, selectedEdge = null,
                        addMenu = false, notePicker = false, boards = boards, error = BOARD_GONE,
                    ),
                )
                disk == null || disk == state.doc -> publish(state.copy(boards = boards))
                else -> publish(
                    state.copy(
                        doc = disk,
                        boards = boards,
                        selectedNode = state.selectedNode?.takeIf { disk.node(it) != null },
                        selectedEdge = state.selectedEdge?.takeIf { id -> disk.edges.any { it.id == id } },
                    ),
                )
            }
        }
    }

    fun setViewSize(w: Float, h: Float) {
        viewSize = w to h
        if (state.viewport == null && state.open != null) publish(state.copy(viewport = BoardGeometry.fit(state.doc, w, h)))
    }

    fun viewSize(): Pair<Float, Float> = viewSize

    fun setViewport(v: Viewport) {
        if (state.viewport == null || state.open == null) return publish(state.copy(viewport = v))
        state = state.copy(viewport = v)
        viewportNow.value = v
    }
    fun fit() = publish(state.copy(viewport = BoardGeometry.fit(state.doc, viewSize.first, viewSize.second)))

    fun select(nodeId: String?) = publish(state.copy(selectedNode = nodeId, selectedEdge = null))
    fun selectEdge(edgeId: String?) = publish(state.copy(selectedEdge = edgeId, selectedNode = null))
    fun clearSelection() = publish(state.copy(selectedNode = null, selectedEdge = null))

    /** Live drag; nothing is written until [endDrag]. */
    fun moveBy(id: String, dx: Float, dy: Float) {
        val n = state.doc.node(id) ?: return
        val nx = n.x + dx.toInt(); val ny = n.y + dy.toInt()
        if (nx == n.x && ny == n.y) return
        publish(state.copy(doc = state.doc.replace(n.moved(nx, ny))))
    }

    /**
     * Live move to ([x], [y]) (snapped to the grid when snap is on). A group carries the nodes that
     * were fully inside it when the drag started. Nothing is written until [endDrag].
     */
    fun moveTo(id: String, x: Int, y: Int) {
        val doc = state.doc
        val n = doc.node(id) ?: return
        if (id !in dragOrigin) {
            val carried = if (n.isGroup) BoardGeometry.members(doc, n) else emptyList()
            dragOrigin = (listOf(n) + carried).associate { it.id to (it.x to it.y) }
        }
        val (ox, oy) = dragOrigin.getValue(id)
        val tx = if (state.settings.snap) BoardGeometry.snap(x) else x
        val ty = if (state.settings.snap) BoardGeometry.snap(y) else y
        val dx = tx - ox; val dy = ty - oy
        val moved = doc.nodes.map { node ->
            val o = dragOrigin[node.id]
            if (o == null) node else node.moved(o.first + dx, o.second + dy)
        }
        publish(state.copy(doc = doc.copy(nodes = moved)))
    }

    fun resizeTo(id: String, w: Int, h: Int) {
        val n = state.doc.node(id) ?: return
        val sw = if (state.settings.snap) BoardGeometry.snap(w) else w
        val sh = if (state.settings.snap) BoardGeometry.snap(h) else h
        val nw = sw.coerceAtLeast(BoardGeometry.MIN_W); val nh = sh.coerceAtLeast(BoardGeometry.MIN_H)
        if (nw == n.width && nh == n.height) return
        publish(state.copy(doc = state.doc.replace(n.resized(nw, nh))))
    }

    fun endDrag() {
        dragOrigin = emptyMap()
        persist(state.doc)
    }

    fun connect(from: String, fromSide: Side, to: String, toSide: Side) {
        if (from == to) return
        val doc = state.doc
        if (doc.node(from) == null || doc.node(to) == null) return
        val edge = CanvasEdge.create(newId(), from, fromSide, to, toSide)
        change(doc.copy(edges = doc.edges + edge))
        publish(state.copy(selectedNode = null, selectedEdge = edge.id))
    }

    fun deleteSelected() {
        val doc = state.doc
        val next = when {
            state.selectedNode != null -> doc.removeNode(state.selectedNode!!)
            state.selectedEdge != null -> doc.removeEdge(state.selectedEdge!!)
            else -> return
        }
        publish(state.copy(selectedNode = null, selectedEdge = null))
        change(next)
    }

    fun openAdd() = publish(state.copy(addMenu = true))
    fun closeAdd() = publish(state.copy(addMenu = false, notePicker = false))
    fun chooseNote() = publish(state.copy(addMenu = false, notePicker = true))
    fun chooseText() = publish(state.copy(addMenu = false, prompt = BoardPrompt.Text(null), promptText = ""))
    fun chooseUrl() = publish(state.copy(addMenu = false, prompt = BoardPrompt.Url(null), promptText = ""))

    fun addNote(noteId: String, path: String) {
        publish(state.copy(notePicker = false))
        addNode { x, y -> CanvasNode.note(newId(), x, y, 260, 130, path, noteId) }
    }

    fun addImage(path: String) {
        publish(state.copy(addMenu = false))
        addNode { x, y -> CanvasNode.file(newId(), x, y, 260, 180, path) }
    }

    fun imageFailed() = publish(state.copy(error = BoardStore.SAVE))

    /** Copies a picked image into the vault's attachments (on the IO queue), then adds its card. */
    fun importImage(open: () -> java.io.InputStream?, ext: String) {
        bg({ open()?.let { store.importImage(it, ext) } }, onError = { imageFailed() }) { rel ->
            if (rel != null) addImage(rel) else imageFailed()
        }
    }

    /** Text and link cards open their editor; other kinds have nothing to edit here. */
    fun editCard(id: String) {
        val n = state.doc.node(id) ?: return
        when (n.kind) {
            CardKind.TEXT -> publish(state.copy(prompt = BoardPrompt.Text(id), promptText = n.text.orEmpty()))
            CardKind.LINK -> publish(state.copy(prompt = BoardPrompt.Url(id), promptText = n.url.orEmpty()))
            CardKind.TASK -> n.task?.let { t -> publish(state.copy(prompt = BoardPrompt.Task(id), promptText = t.title, taskDraft = t)) }
            CardKind.GROUP -> publish(state.copy(prompt = BoardPrompt.Group(id), promptText = n.label.orEmpty()))
            else -> Unit
        }
    }

    fun dismissError() = publish(state.copy(error = null))

    /** Adds at the view centre (cascading); groups go [behind] the cards. */
    private fun addNode(behind: Boolean = false, make: (Int, Int) -> CanvasNode) {
        val v = state.viewport ?: Viewport()
        val c = v.toWorld(viewSize.first / 2f, viewSize.second / 2f)
        val step = (added++ % 5) * 24
        val probe = make(0, 0)
        var x = (c.x - probe.width / 2f).toInt() + step
        var y = (c.y - probe.height / 2f).toInt() + step
        if (state.settings.snap) { x = BoardGeometry.snap(x); y = BoardGeometry.snap(y) }
        val node = probe.moved(x, y)
        val nodes = if (behind) listOf(node) + state.doc.nodes else state.doc.nodes + node
        change(state.doc.copy(nodes = nodes))
        publish(state.copy(selectedNode = node.id, selectedEdge = null))
    }

    private fun change(doc: CanvasDoc) {
        publish(state.copy(doc = doc))
        persist(doc)
    }

    private fun persist(doc: CanvasDoc) {
        val name = state.open ?: return
        bg({ store.save(name, doc) }) {}
    }

    private fun fail(e: BoardStoreException) = publish(state.copy(error = e.message ?: BoardStore.SAVE))

    private fun publish(next: BoardsUi) {
        state = next
        viewportNow.value = next.viewport
        listener?.invoke(next)
    }

    override fun onCleared() {
        listener = null
    }

    companion object {
        const val EXPORT_FAILED = "COULD NOT EXPORT BOARD"
        const val BOARD_GONE = "BOARD FILE WAS MOVED OR DELETED OUTSIDE THE APP"

        fun factory(store: BoardStore): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                if (modelClass.isAssignableFrom(BoardsViewModel::class.java)) {
                    @Suppress("UNCHECKED_CAST")
                    return BoardsViewModel(store) as T
                }
                throw IllegalArgumentException("unknown model")
            }
        }
    }
}
