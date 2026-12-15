package com.oni3xe.cybrnotes.boards

import kotlin.math.roundToInt

/**
 * JSON Canvas 1.0 (jsoncanvas.org/spec/1.0). Each node and edge wraps its raw JSON object, so every
 * field this app does not use (colors, labels, group nodes, subpaths, future keys) is written back
 * unchanged. Typed accessors read the spec fields; edits return copies of the raw object.
 */
enum class Side(val json: String) {
    TOP("top"), RIGHT("right"), BOTTOM("bottom"), LEFT("left");
    companion object { fun of(raw: String?): Side? = entries.firstOrNull { it.json == raw } }
}

/** What a node renders as in OniNotes. `file` nodes split by extension. */
enum class CardKind { NOTE, TEXT, TASK, IMAGE, LINK, FILE, GROUP, OTHER }

data class CanvasNode(val raw: Json.Obj) {
    // Parsed once per node (nodes are immutable; every change makes a new one). The board reads
    // these for every card and edge on every frame, so they are not re-read from the JSON each time.
    val id: String by lazy(LazyThreadSafetyMode.PUBLICATION) { raw.str("id").orEmpty() }
    val type: String by lazy(LazyThreadSafetyMode.PUBLICATION) { raw.str("type").orEmpty() }
    val x: Int by lazy(LazyThreadSafetyMode.PUBLICATION) { raw.num("x")?.roundToInt() ?: 0 }
    val y: Int by lazy(LazyThreadSafetyMode.PUBLICATION) { raw.num("y")?.roundToInt() ?: 0 }
    val width: Int by lazy(LazyThreadSafetyMode.PUBLICATION) { raw.num("width")?.roundToInt() ?: 0 }
    val height: Int by lazy(LazyThreadSafetyMode.PUBLICATION) { raw.num("height")?.roundToInt() ?: 0 }
    val text: String? get() = raw.str("text")
    val file: String? get() = raw.str("file")
    val url: String? get() = raw.str("url")
    /** App extension field: the note id behind a note-link `file` node (Obsidian ignores it). */
    val noteId: String? get() = raw.str(NOTE_ID_KEY)
    /** Spec colour: a preset "1".."6" or a hex "#RRGGBB"; kept as written. */
    val color: String? get() = raw.str("color")
    /** Group label (groups only). */
    val label: String? get() = raw.str("label")
    val task: TaskLine? get() = if (type == "text") TaskLine.parse(text) else null

    val kind: CardKind by lazy(LazyThreadSafetyMode.PUBLICATION) { kindOf() }

    private fun kindOf(): CardKind = when (type) {
        "text" -> if (task != null) CardKind.TASK else CardKind.TEXT
        "group" -> CardKind.GROUP
        "link" -> CardKind.LINK
        "file" -> {
            val f = file.orEmpty().lowercase()
            when {
                noteId != null || f.endsWith(".md") -> CardKind.NOTE
                IMAGE_EXT.any { f.endsWith(".$it") } -> CardKind.IMAGE
                else -> CardKind.FILE
            }
        }
        else -> CardKind.OTHER
    }

    /** Unknown node types are kept in the file but not drawn. */
    val rendered: Boolean get() = kind != CardKind.OTHER

    fun moved(nx: Int, ny: Int) = CanvasNode(raw.copyWith("x" to Json.Num.of(nx), "y" to Json.Num.of(ny)))
    fun resized(w: Int, h: Int) = CanvasNode(raw.copyWith("width" to Json.Num.of(w), "height" to Json.Num.of(h)))
    fun withText(t: String) = CanvasNode(raw.copyWith("text" to Json.Str(t)))
    fun withUrl(u: String) = CanvasNode(raw.copyWith("url" to Json.Str(u)))
    fun withFile(f: String) = CanvasNode(raw.copyWith("file" to Json.Str(f)))
    fun withColor(c: String?) = CanvasNode(raw.copyWith("color" to c?.let { Json.Str(it) }))
    fun withLabel(l: String) = CanvasNode(raw.copyWith("label" to Json.Str(l)))
    fun withTask(t: TaskLine) = withText(t.format())

    val isGroup: Boolean get() = kind == CardKind.GROUP

    companion object {
        const val NOTE_ID_KEY = "oninotes-note-id"
        val IMAGE_EXT = listOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "avif")

        fun create(id: String, type: String, x: Int, y: Int, width: Int, height: Int, vararg extra: Pair<String, Json>): CanvasNode {
            val m = LinkedHashMap<String, Json>()
            m["id"] = Json.Str(id)
            m["type"] = Json.Str(type)
            m["x"] = Json.Num.of(x)
            m["y"] = Json.Num.of(y)
            m["width"] = Json.Num.of(width)
            m["height"] = Json.Num.of(height)
            for ((k, v) in extra) m[k] = v
            return CanvasNode(Json.Obj(m))
        }

        fun text(id: String, x: Int, y: Int, w: Int, h: Int, text: String) =
            create(id, "text", x, y, w, h, "text" to Json.Str(text))
        fun link(id: String, x: Int, y: Int, w: Int, h: Int, url: String) =
            create(id, "link", x, y, w, h, "url" to Json.Str(url))
        fun file(id: String, x: Int, y: Int, w: Int, h: Int, path: String) =
            create(id, "file", x, y, w, h, "file" to Json.Str(path))
        fun task(id: String, x: Int, y: Int, w: Int, h: Int, task: TaskLine) = text(id, x, y, w, h, task.format())
        fun group(id: String, x: Int, y: Int, w: Int, h: Int, label: String) =
            create(id, "group", x, y, w, h, "label" to Json.Str(label))
        fun note(id: String, x: Int, y: Int, w: Int, h: Int, path: String, noteId: String) =
            create(id, "file", x, y, w, h, "file" to Json.Str(path), NOTE_ID_KEY to Json.Str(noteId))
    }
}

data class CanvasEdge(val raw: Json.Obj) {
    val id: String get() = raw.str("id").orEmpty()
    val fromNode: String get() = raw.str("fromNode").orEmpty()
    val toNode: String get() = raw.str("toNode").orEmpty()
    val fromSide: Side? get() = Side.of(raw.str("fromSide"))
    val toSide: Side? get() = Side.of(raw.str("toSide"))
    /** Spec defaults: fromEnd `none`, toEnd `arrow`. */
    val fromArrow: Boolean get() = raw.str("fromEnd") == "arrow"
    val toArrow: Boolean get() = (raw.str("toEnd") ?: "arrow") == "arrow"
    val color: String? get() = raw.str("color")
    fun withColor(c: String?) = CanvasEdge(raw.copyWith("color" to c?.let { Json.Str(it) }))

    companion object {
        fun create(id: String, from: String, fromSide: Side, to: String, toSide: Side): CanvasEdge {
            val m = LinkedHashMap<String, Json>()
            m["id"] = Json.Str(id)
            m["fromNode"] = Json.Str(from)
            m["fromSide"] = Json.Str(fromSide.json)
            m["toNode"] = Json.Str(to)
            m["toSide"] = Json.Str(toSide.json)
            m["toEnd"] = Json.Str("arrow")
            return CanvasEdge(Json.Obj(m))
        }
    }
}

/** A whole `.canvas` file. [rest] holds any top-level keys besides `nodes` and `edges`. */
data class CanvasDoc(
    val nodes: List<CanvasNode> = emptyList(),
    val edges: List<CanvasEdge> = emptyList(),
    val rest: LinkedHashMap<String, Json> = LinkedHashMap(),
) {
    fun node(id: String): CanvasNode? = nodes.firstOrNull { it.id == id }

    fun replace(node: CanvasNode) = copy(nodes = nodes.map { if (it.id == node.id) node else it })

    /** Removes a node and every edge touching it. */
    fun removeNode(id: String) = copy(
        nodes = nodes.filterNot { it.id == id },
        edges = edges.filterNot { it.fromNode == id || it.toNode == id },
    )

    fun removeEdge(id: String) = copy(edges = edges.filterNot { it.id == id })
    fun replaceEdge(edge: CanvasEdge) = copy(edges = edges.map { if (it.id == edge.id) edge else it })
    fun edge(id: String): CanvasEdge? = edges.firstOrNull { it.id == id }

    /** Edges whose ends are both drawn cards. */
    fun drawnEdges(): List<CanvasEdge> {
        val ids = nodes.filter { it.rendered }.map { it.id }.toSet()
        return edges.filter { it.fromNode in ids && it.toNode in ids }
    }

    fun encode(): String {
        val m = LinkedHashMap<String, Json>()
        m["nodes"] = Json.Arr(nodes.map { it.raw })
        m["edges"] = Json.Arr(edges.map { it.raw })
        for ((k, v) in rest) if (k != "nodes" && k != "edges") m[k] = v
        return Json.Obj(m).write() + "\n"
    }

    companion object {
        /** Parses a `.canvas`; nodes/edges without an id are dropped (the spec requires one). */
        fun decode(text: String): CanvasDoc {
            if (text.isBlank()) return CanvasDoc()
            val root = Json.parse(text) as? Json.Obj ?: throw JsonException()
            val nodes = (root["nodes"] as? Json.Arr)?.items.orEmpty()
                .mapNotNull { (it as? Json.Obj)?.let(::CanvasNode) }
                .filter { it.id.isNotEmpty() }
            val edges = (root["edges"] as? Json.Arr)?.items.orEmpty()
                .mapNotNull { (it as? Json.Obj)?.let(::CanvasEdge) }
                .filter { it.id.isNotEmpty() }
            val rest = LinkedHashMap<String, Json>()
            for ((k, v) in root.fields) if (k != "nodes" && k != "edges") rest[k] = v
            return CanvasDoc(nodes, edges, rest)
        }
    }
}
