package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.boards.BoardGeometry
import com.oni3xe.cybrnotes.boards.BoardPrompt
import com.oni3xe.cybrnotes.boards.BoardSeed
import com.oni3xe.cybrnotes.boards.BoardStore
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.boards.CanvasDoc
import com.oni3xe.cybrnotes.boards.CanvasEdge
import com.oni3xe.cybrnotes.boards.CanvasNode
import com.oni3xe.cybrnotes.boards.CardKind
import com.oni3xe.cybrnotes.boards.Json
import com.oni3xe.cybrnotes.boards.JsonException
import com.oni3xe.cybrnotes.boards.NotePaths
import com.oni3xe.cybrnotes.boards.Pt
import com.oni3xe.cybrnotes.boards.Side
import com.oni3xe.cybrnotes.boards.Viewport
import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NotesDocument
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** JSON Canvas 1.0 storage, geometry, seeding and persistence for Boards (pure JVM). */
class BoardsTest {
    private fun vault(): File = Files.createTempDirectory("vault").toFile()

    /** An Obsidian-written canvas with things OniNotes does not draw: a group, colours, labels, extra keys. */
    private val obsidian = """
        {
        	"nodes":[
        		{"id":"g1","type":"group","x":-400,"y":-300,"width":900,"height":700,"label":"Ideas","color":"4","background":"bg.png","backgroundStyle":"cover"},
        		{"id":"t1","type":"text","text":"Hello \"world\"\nline two ✓","x":-120,"y":-60,"width":250,"height":60,"color":"#ff646d"},
        		{"id":"f1","type":"file","file":"Work/Plan.md","subpath":"#Goals","x":200,"y":20,"width":400,"height":400},
        		{"id":"l1","type":"link","url":"https://jsoncanvas.org","x":-120,"y":100,"width":250,"height":100,"future":{"a":[1,2.5,true,null]}},
        		{"id":"z1","type":"widget","x":0,"y":0,"width":10,"height":10}
        	],
        	"edges":[
        		{"id":"e1","fromNode":"t1","fromSide":"right","toNode":"f1","toSide":"left","color":"2","label":"next"},
        		{"id":"e2","fromNode":"t1","toNode":"l1","fromEnd":"arrow","toEnd":"none"},
        		{"id":"e3","fromNode":"g1","toNode":"t1"}
        	],
        	"x-app":{"zoom":0.5}
        }
    """.trimIndent()

    @Test
    fun roundTripPreservesUnknownFieldsTypesAndOrder() {
        val doc = CanvasDoc.decode(obsidian)
        val written = doc.encode()
        val again = CanvasDoc.decode(written)
        assertEquals(doc, again)
        assertEquals(written, again.encode())
        // the parsed trees are equal: nothing dropped, nothing changed
        assertEquals(Json.parse(obsidian), Json.parse(written))
        val group = again.node("g1")!!
        assertEquals("group", group.type)
        assertEquals(CardKind.GROUP, group.kind)
        assertTrue(group.rendered)
        assertEquals("Ideas", group.raw.str("label"))
        assertEquals("#ff646d", again.node("t1")!!.raw.str("color"))
        assertEquals("#Goals", again.node("f1")!!.raw.str("subpath"))
        assertEquals(CardKind.OTHER, again.node("z1")!!.kind)
        assertEquals("next", again.edges.first().raw.str("label"))
        assertTrue(written.contains("\"x-app\""))
        // key order of a node is kept
        assertEquals(listOf("id", "type", "text", "x", "y", "width", "height", "color"), again.node("t1")!!.raw.fields.keys.toList())
        assertEquals("Hello \"world\"\nline two ✓", again.node("t1")!!.text)
    }

    @Test
    fun editsKeepUnknownFields() {
        val doc = CanvasDoc.decode(obsidian)
        val moved = doc.replace(doc.node("t1")!!.moved(5, 6).resized(300, 90))
        val t1 = CanvasDoc.decode(moved.encode()).node("t1")!!
        assertEquals(5, t1.x); assertEquals(6, t1.y); assertEquals(300, t1.width); assertEquals(90, t1.height)
        assertEquals("#ff646d", t1.raw.str("color"))
        // deleting a card drops its edges, keeps the group and others
        val removed = moved.removeNode("t1")
        assertTrue(removed.edges.none { it.fromNode == "t1" || it.toNode == "t1" })
        assertTrue(removed.node("g1") != null)
    }

    @Test
    fun kindsAndDefaults() {
        val doc = CanvasDoc.decode(obsidian)
        assertEquals(CardKind.TEXT, doc.node("t1")!!.kind)
        assertEquals(CardKind.NOTE, doc.node("f1")!!.kind)
        assertEquals(CardKind.LINK, doc.node("l1")!!.kind)
        assertEquals(CardKind.IMAGE, CanvasNode.file("i", 0, 0, 10, 10, "attachments/x.PNG").kind)
        assertEquals(CardKind.FILE, CanvasNode.file("p", 0, 0, 10, 10, "docs/x.pdf").kind)
        val e2 = doc.edges.first { it.id == "e2" }
        assertTrue(e2.fromArrow); assertFalse(e2.toArrow)
        val e3 = doc.edges.first { it.id == "e3" }
        assertFalse(e3.fromArrow); assertTrue("toEnd defaults to arrow", e3.toArrow)
        // groups are drawn (v2), so edges to them are too; unknown node types are not
        assertEquals(listOf("e1", "e2", "e3"), doc.drawnEdges().map { it.id })
    }

    @Test
    fun writtenFilesFollowTheSpec() {
        val store = BoardStore(vault())
        val vm = BoardsViewModel(store)
        vm.ensureSeeded({ listOf("n1" to "Work/Plan.md", "n2" to "Home.md", "n3" to "Ideas.md") }, { byteArrayOf(1, 2, 3) })
        val text = File(store.boardsDir, "Test Board.canvas").readText()
        assertSpecValid(text)
        val root = Json.parse(text) as Json.Obj
        val node = (root["nodes"] as Json.Arr).items.map { it as Json.Obj }.first { it.str("type") == "file" }
        assertTrue(node["x"] is Json.Num && node["width"] is Json.Num && node["id"] is Json.Str)
        assertEquals("file", node.str("type"))
        assertEquals("Work/Plan.md", node.str("file"))
        val edge = ((root["edges"] as Json.Arr).items.first() as Json.Obj)
        assertEquals(listOf("id", "fromNode", "fromSide", "toNode", "toSide", "toEnd", "color"), edge.fields.keys.toList())
        assertEquals("arrow", edge.str("toEnd"))
    }

    @Test
    fun parserRejectsBrokenJson() {
        for (bad in listOf("{", "{\"nodes\":[}", "[1,]", "{\"a\":tru}", "{\"a\":1}x", "\"\\q\"")) {
            try {
                Json.parse(bad)
                fail("accepted $bad")
            } catch (_: JsonException) {
            }
        }
        assertEquals(CanvasDoc(), CanvasDoc.decode(""))
        assertEquals(CanvasDoc(), CanvasDoc.decode("{}"))
    }

    @Test
    fun edgesFollowCardsWhenTheyMove() {
        val a = CanvasNode.text("a", 0, 0, 100, 50, "A")
        val b = CanvasNode.text("b", 300, 0, 100, 50, "B")
        val e = CanvasEdge.create("e", "a", Side.RIGHT, "b", Side.LEFT)
        var doc = CanvasDoc(listOf(a, b), listOf(e))
        val before = BoardGeometry.edgeCurve(doc, e)!!
        assertEquals(Pt(100f, 25f), before.first())
        assertEquals(Pt(300f, 25f), before.last())
        doc = doc.replace(b.moved(500, 200))
        val after = BoardGeometry.edgeCurve(doc, e)!!
        assertEquals(Pt(100f, 25f), after.first())
        assertEquals(Pt(500f, 225f), after.last())
        // the view model moves a card and the edge end follows the saved position
        val store = BoardStore(vault())
        val vm = BoardsViewModel(store)
        vm.setSnap(false)
        store.create("M", CanvasDoc(listOf(a, b), listOf(e)))
        vm.open("M")
        vm.moveTo("a", -40, 80)
        vm.endDrag()
        val saved = store.load("M")
        assertEquals(Pt(60f, 105f), BoardGeometry.edgeCurve(saved, e)!!.first())
        // sides missing in a file: ends face each other
        val bare = CanvasEdge(Json.Obj(linkedMapOf("id" to Json.Str("x"), "fromNode" to Json.Str("a"), "toNode" to Json.Str("b"))))
        val ends = BoardGeometry.edgeCurve(CanvasDoc(listOf(a, b), listOf(bare)), bare)!!
        assertEquals(Pt(100f, 25f), ends.first())
        assertEquals(Pt(300f, 25f), ends.last())
    }

    @Test
    fun hitTestsAndViewport() {
        val a = CanvasNode.text("a", 0, 0, 100, 50, "A")
        val b = CanvasNode.text("b", 50, 20, 100, 50, "B")
        val doc = CanvasDoc(listOf(a, b), listOf(CanvasEdge.create("e", "a", Side.BOTTOM, "b", Side.BOTTOM)))
        assertEquals("b", BoardGeometry.nodeAt(doc, Pt(60f, 30f))!!.id)
        assertEquals("a", BoardGeometry.nodeAt(doc, Pt(60f, 30f), except = "b")!!.id)
        assertNull(BoardGeometry.nodeAt(doc, Pt(-5f, 30f)))
        assertEquals(Side.RIGHT, BoardGeometry.facingSide(a, Pt(500f, 30f)))
        assertEquals(Side.TOP, BoardGeometry.facingSide(a, Pt(50f, -300f)))
        val v = Viewport(10f, 20f, 2f)
        assertEquals(Pt(5f, 5f), v.toWorld(20f, 30f))
        assertEquals(Pt(20f, 30f), v.toScreen(Pt(5f, 5f)))
        // pinch keeps the point under the fingers fixed
        val z = v.transformed(100f, 100f, 1.5f, 0f, 0f)
        val w = v.toWorld(100f, 100f)
        assertEquals(100f, z.toScreen(w).x, 0.01f)
        assertEquals(BoardGeometry.MIN_ZOOM, v.transformed(0f, 0f, 0.0001f, 0f, 0f).zoom)
        val fit = BoardGeometry.fit(BoardSeed.board(listOf("1" to "a.md", "2" to "b.md", "3" to "c.md"), "i.png"), 360f, 600f)
        assertTrue(fit.zoom < 1f)
    }

    @Test
    fun seedRunsOnceAndNeverReturnsAfterDelete() {
        val root = vault()
        val store = BoardStore(root)
        val vm = BoardsViewModel(store)
        var asked = 0
        val notes = { asked++; listOf("n1" to "A.md", "n2" to "B.md", "n3" to "C.md") }
        assertTrue(vm.ensureSeeded(notes) { byteArrayOf(9) })
        assertEquals(listOf("Test Board"), vm.state.boards.map { it.name })
        assertTrue(File(root, BoardSeed.IMAGE_PATH).isFile)
        assertFalse(vm.ensureSeeded(notes) { null })
        vm.requestDelete("Test Board"); vm.confirmDelete()
        assertTrue(vm.state.boards.isEmpty())
        // a later launch (new view model, same vault) does not recreate it
        val next = BoardsViewModel(BoardStore(root))
        assertFalse(next.ensureSeeded(notes) { null })
        assertTrue(next.state.boards.isEmpty())
        assertEquals(1, asked)
        // an existing board means no seed, but the marker is still set
        val other = vault()
        BoardStore(other).create("Mine")
        val vm2 = BoardsViewModel(BoardStore(other))
        assertFalse(vm2.ensureSeeded(notes) { null })
        assertEquals(listOf("Mine"), vm2.state.boards.map { it.name })
        File(other, "Boards/Mine.canvas").delete()
        assertFalse(BoardsViewModel(BoardStore(other)).ensureSeeded(notes) { null })
    }

    @Test
    fun seededBoardHasEveryCardKindSpreadOut() {
        val doc = BoardSeed.board(listOf("n1" to "A.md", "n2" to "B.md", "n3" to "C.md"), BoardSeed.IMAGE_PATH)
        val kinds = doc.nodes.groupingBy { it.kind }.eachCount()
        assertEquals(3, kinds[CardKind.NOTE])
        assertEquals(1, kinds[CardKind.TEXT])
        assertEquals(2, kinds[CardKind.TASK])
        assertEquals(1, kinds[CardKind.GROUP])
        val group = doc.node("seed-group")!!
        assertEquals(setOf("seed-text", "seed-image"), BoardGeometry.members(doc, group).map { it.id }.toSet())
        assertTrue(doc.nodes.any { it.task?.status == com.oni3xe.cybrnotes.boards.TaskStatus.DONE })
        assertTrue(doc.nodes.any { it.color != null } && doc.edges.any { it.color != null })
        assertEquals(1, kinds[CardKind.IMAGE])
        assertEquals(1, kinds[CardKind.LINK])
        assertTrue(doc.edges.size >= 4)
        assertEquals(doc.edges.size, doc.drawnEdges().size)
        val width = doc.nodes.maxOf { it.x + it.width } - doc.nodes.minOf { it.x }
        val height = doc.nodes.maxOf { it.y + it.height } - doc.nodes.minOf { it.y }
        assertTrue("spread for pan/zoom: $width x $height", width > 1200 && height > 600)
        // nodes never overlap
        val cards = doc.nodes.filterNot { it.isGroup }
        for (i in cards.indices) for (j in i + 1 until cards.size) {
            val p = cards[i]; val q = cards[j]
            val overlap = p.x < q.x + q.width && q.x < p.x + p.width && p.y < q.y + q.height && q.y < p.y + p.height
            assertFalse("${p.id} overlaps ${q.id}", overlap)
        }
        // The sample file: the seed over the three sample notes, at their real vault paths.
        val samples = BoardSeed.SAMPLE_NOTES.mapIndexed { i, (title, body) -> Note("sample-${i + 1}", title, body, 0, 0) }
        val paths = NotePaths.of(NotesDocument(emptyList(), samples))
        val sample = BoardSeed.board(samples.map { it.id to paths.getValue(it.id) }, BoardSeed.IMAGE_PATH)
        val dir = File("build/reports/layout-v2/boards").apply { mkdirs() }
        File(dir, "boards-sample.canvas").writeText(sample.encode())
    }

    @Test
    fun createAddConnectReopenPersists() {
        val root = vault()
        val vm = BoardsViewModel(BoardStore(root))
        vm.beginCreate(); vm.editPrompt("Plan / Q1"); vm.confirmPrompt()
        val name = vm.state.open!!
        assertEquals("Plan _ Q1", name)
        vm.setViewSize(400f, 700f)
        vm.addNote("n1", "Work/Plan.md")
        vm.addNote("n2", "Home.md")
        vm.chooseText(); vm.editPrompt("Remember the milk"); vm.confirmPrompt()
        vm.chooseUrl(); vm.editPrompt("example.com"); vm.confirmPrompt()
        val ids = vm.state.doc.nodes.map { it.id }
        assertEquals(4, ids.size)
        vm.connect(ids[0], Side.RIGHT, ids[1], Side.LEFT)
        vm.connect(ids[1], Side.BOTTOM, ids[2], Side.TOP)
        vm.connect(ids[2], Side.RIGHT, ids[2], Side.LEFT) // self links are ignored
        vm.close()
        val reopened = BoardsViewModel(BoardStore(root))
        assertEquals(listOf(name), reopened.state.boards.map { it.name })
        assertEquals(4, reopened.state.boards.single().cards)
        assertEquals(2, reopened.state.boards.single().arrows)
        reopened.open(name)
        val doc = reopened.state.doc
        assertEquals(vm.state.boards.size, 1)
        assertEquals(listOf("n1", "n2"), doc.nodes.mapNotNull { it.noteId })
        assertEquals("Remember the milk", doc.nodes[2].text)
        assertEquals("example.com", doc.nodes[3].url)
        assertEquals(2, doc.edges.size)
        assertSpecValid(File(root, "Boards/$name.canvas").readText())
        // edit, delete selected, rename
        reopened.editCard(ids[2])
        assertTrue(reopened.state.prompt is BoardPrompt.Text)
        reopened.editPrompt("Milk and eggs"); reopened.confirmPrompt()
        reopened.select(ids[1]); reopened.deleteSelected()
        val after = BoardStore(root).load(name)
        assertEquals(3, after.nodes.size)
        assertTrue(after.edges.isEmpty())
        assertEquals("Milk and eggs", after.node(ids[2])!!.text)
        reopened.close()
        reopened.beginRename(name); reopened.editPrompt("Renamed"); reopened.confirmPrompt()
        assertEquals(listOf("Renamed"), reopened.state.boards.map { it.name })
        assertEquals(after, BoardStore(root).load("Renamed"))
    }

    @Test
    fun resizeHasAMinimumAndBrokenFilesAreNotOverwritten() {
        val root = vault()
        val store = BoardStore(root)
        store.create("R", CanvasDoc(listOf(CanvasNode.text("a", 0, 0, 200, 100, "x"))))
        val vm = BoardsViewModel(store)
        vm.open("R")
        vm.resizeTo("a", 10, 10); vm.endDrag()
        val a = store.load("R").node("a")!!
        assertEquals(BoardGeometry.MIN_W, a.width)
        assertEquals(BoardGeometry.MIN_H, a.height)
        File(root, "Boards/Broken.canvas").writeText("{not json")
        val list = vm.also { it.refresh() }.state.boards
        assertEquals(-1, list.first { it.name == "Broken" }.cards)
        vm.open("Broken")
        assertEquals(BoardStore.READ, vm.state.error)
        assertEquals("R", vm.state.open)
        assertEquals("{not json", File(root, "Boards/Broken.canvas").readText())
    }

    @Test
    fun notePathsMirrorTheExportLayoutAsMarkdown() {
        val doc = NotesDocument(
            listOf(Folder("f", "Work: stuff", 0, 0)),
            listOf(
                Note("a", "Plan", "", 0, 0, "f"),
                Note("b", "Plan", "", 0, 0, "f"),
                Note("c", "", "", 0, 0),
                Note("d", "a/b", "", 0, 0),
            ),
        )
        val paths = NotePaths.of(doc)
        assertEquals("Work_ stuff/Plan.md", paths["a"])
        assertEquals("Work_ stuff/Plan-2.md", paths["b"])
        assertEquals("untitled.md", paths["c"])
        assertEquals("a_b.md", paths["d"])
        // a stale card path is refreshed on open
        val root = vault()
        val store = BoardStore(root)
        store.create("P", CanvasDoc(listOf(CanvasNode.note("x", 0, 0, 200, 100, "Old/Plan.md", "a"))))
        val vm = BoardsViewModel(store)
        vm.open("P")
        vm.syncNotePaths(paths)
        assertEquals("Work_ stuff/Plan.md", store.load("P").node("x")!!.file)
        assertNotEquals("Old/Plan.md", vm.state.doc.node("x")!!.file)
    }

    /** JSON Canvas 1.0 checks: required fields and their types, enums, ids unique, edge ends exist. */
    private fun assertSpecValid(text: String) {
        val root = Json.parse(text) as? Json.Obj ?: error("root is not an object")
        val nodes = (root["nodes"] as? Json.Arr)?.items.orEmpty()
        val edges = (root["edges"] as? Json.Arr)?.items.orEmpty()
        val ids = mutableSetOf<String>()
        val colors = Regex("^([1-6]|#[0-9a-fA-F]{6})$")
        for (n in nodes) {
            n as Json.Obj
            val id = n.str("id") ?: error("node without id")
            assertTrue("duplicate id $id", ids.add(id))
            for (k in listOf("x", "y", "width", "height")) {
                val v = n[k] as? Json.Num ?: error("$id.$k is not a number")
                assertTrue("$id.$k is not an integer", v.value == Math.floor(v.value))
            }
            n.str("color")?.let { assertTrue("$id color", colors.matches(it)) }
            when (n.str("type")) {
                "text" -> assertTrue("$id text", n["text"] is Json.Str)
                "file" -> assertTrue("$id file", n["file"] is Json.Str)
                "link" -> assertTrue("$id url", n["url"] is Json.Str)
                "group" -> Unit
                else -> error("$id unknown type ${n.str("type")}")
            }
        }
        val sides = setOf("top", "right", "bottom", "left")
        val ends = setOf("none", "arrow")
        for (e in edges) {
            e as Json.Obj
            val id = e.str("id") ?: error("edge without id")
            assertTrue("duplicate id $id", ids.add(id))
            assertTrue("$id fromNode", e.str("fromNode") in ids || nodes.any { (it as Json.Obj).str("id") == e.str("fromNode") })
            assertTrue("$id toNode", nodes.any { (it as Json.Obj).str("id") == e.str("toNode") })
            e["fromSide"]?.let { assertTrue("$id fromSide", (it as Json.Str).value in sides) }
            e["toSide"]?.let { assertTrue("$id toSide", (it as Json.Str).value in sides) }
            e["fromEnd"]?.let { assertTrue("$id fromEnd", (it as Json.Str).value in ends) }
            e["toEnd"]?.let { assertTrue("$id toEnd", (it as Json.Str).value in ends) }
            e.str("color")?.let { assertTrue("$id color", colors.matches(it)) }
        }
    }
}
