package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.boards.BoardGeometry
import com.oni3xe.cybrnotes.boards.BoardMinimapMath
import com.oni3xe.cybrnotes.boards.BoardPrompt
import com.oni3xe.cybrnotes.boards.BoardSeed
import com.oni3xe.cybrnotes.boards.BoardSettings
import com.oni3xe.cybrnotes.boards.BoardStore
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.boards.CanvasDoc
import com.oni3xe.cybrnotes.boards.CanvasEdge
import com.oni3xe.cybrnotes.boards.CanvasNode
import com.oni3xe.cybrnotes.boards.CardKind
import com.oni3xe.cybrnotes.boards.Json
import com.oni3xe.cybrnotes.boards.Pt
import com.oni3xe.cybrnotes.boards.Side
import com.oni3xe.cybrnotes.boards.TaskLine
import com.oni3xe.cybrnotes.boards.TaskStatus
import com.oni3xe.cybrnotes.boards.Viewport
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Boards v2: tasks, groups, colours, snap, minimap, seed (pure JVM). */
class BoardsV2Test {
    private fun vault(): File = Files.createTempDirectory("vault").toFile()
    private val due = LocalDate.of(2026, 12, 12)

    @Test
    fun taskLineSyntaxRoundTrips() {
        val cases = listOf(
            TaskLine("Buy milk") to "- [ ] Buy milk",
            TaskLine("Buy milk", TaskStatus.DOING) to "- [/] Buy milk",
            TaskLine("Buy milk", TaskStatus.DONE) to "- [x] Buy milk",
            TaskLine("Ship v2", TaskStatus.TODO, due) to "- [ ] Ship v2 \uD83D\uDCC5 2026-12-12",
            TaskLine("Ship v2", TaskStatus.DOING, due) to "- [/] Ship v2 \uD83D\uDCC5 2026-12-12",
        )
        for ((task, line) in cases) {
            assertEquals(line, task.format())
            assertEquals(task, TaskLine.parse(line))
        }
        assertEquals(TaskStatus.DONE, TaskLine.parse("- [X] Caps")!!.status)
        assertEquals(TaskLine("Spaces kept  inside"), TaskLine.parse("- [ ] Spaces kept  inside  "))
        for (notTask in listOf("Buy milk", "- [ ] a\n- [ ] b", "- [ ]", "* [ ] star", "- [?] odd", null)) {
            assertNull(notTask, TaskLine.parse(notTask))
        }
        // a bad date stays part of the title, so nothing is lost
        val odd = "- [ ] Odd \uD83D\uDCC5 2026-13-40"
        assertEquals(odd, TaskLine.parse(odd)!!.format())
    }

    @Test
    fun taskCardsAreTextNodesAndRoundTripThroughTheFile() {
        val store = BoardStore(vault())
        val vm = BoardsViewModel(store, today = { due })
        vm.beginCreate(); vm.editPrompt("T"); vm.confirmPrompt()
        vm.chooseTask(); vm.editPrompt("Write tests"); vm.setTaskStatus(TaskStatus.DOING); vm.setTaskDue(due); vm.confirmPrompt()
        val id = vm.state.doc.nodes.single().id
        val raw = Json.parse(File(store.boardsDir, "T.canvas").readText()) as Json.Obj
        val node = (raw["nodes"] as Json.Arr).items.single() as Json.Obj
        assertEquals("text", node.str("type"))
        assertEquals("- [/] Write tests \uD83D\uDCC5 2026-12-12", node.str("text"))
        val loaded = store.load("T").node(id)!!
        assertEquals(CardKind.TASK, loaded.kind)
        assertEquals(TaskLine("Write tests", TaskStatus.DOING, due), loaded.task)
        // the check box: doing -> done -> todo
        vm.toggleTask(id)
        assertEquals("- [x] Write tests \uD83D\uDCC5 2026-12-12", store.load("T").node(id)!!.text)
        vm.toggleTask(id)
        assertEquals(TaskStatus.TODO, store.load("T").node(id)!!.task!!.status)
        // edit keeps the other fields of the node
        vm.select(id); vm.setColor("4")
        vm.editCard(id)
        assertTrue(vm.state.prompt is BoardPrompt.Task)
        assertEquals("Write tests", vm.state.promptText)
        vm.editPrompt("Write more tests"); vm.setTaskDue(null); vm.confirmPrompt()
        val after = store.load("T").node(id)!!
        assertEquals("- [ ] Write more tests", after.text)
        assertEquals("4", after.color)
        // Obsidian-written task text loads as a task and is written back byte for byte
        val obsidian = """{"nodes":[{"id":"o","type":"text","text":"- [X] From Obsidian","x":0,"y":0,"width":200,"height":60}],"edges":[]}"""
        val doc = CanvasDoc.decode(obsidian)
        assertEquals(CardKind.TASK, doc.nodes.single().kind)
        assertEquals("- [X] From Obsidian", CanvasDoc.decode(doc.encode()).nodes.single().text)
    }

    @Test
    fun movingAGroupMovesTheCardsInsideIt() {
        val store = BoardStore(vault())
        val g = CanvasNode.group("g", 0, 0, 500, 400, "Box")
        val inA = CanvasNode.text("a", 20, 60, 100, 60, "A")
        val inB = CanvasNode.text("b", 300, 300, 150, 80, "B")
        val half = CanvasNode.text("h", 450, 20, 120, 60, "half out")
        val out = CanvasNode.text("o", 800, 0, 100, 60, "O")
        store.create("G", CanvasDoc(listOf(g, inA, inB, half, out), listOf(CanvasEdge.create("e", "a", Side.RIGHT, "o", Side.LEFT))))
        val vm = BoardsViewModel(store)
        vm.setSnap(false)
        vm.open("G")
        assertEquals(setOf("a", "b"), BoardGeometry.members(vm.state.doc, g).map { it.id }.toSet())
        // a drag: several live moves from the same start, then release
        vm.moveTo("g", 50, 10)
        vm.moveTo("g", 110, -30)
        vm.endDrag()
        val doc = store.load("G")
        assertEquals(110 to -30, doc.node("g")!!.let { it.x to it.y })
        assertEquals(130 to 30, doc.node("a")!!.let { it.x to it.y })
        assertEquals(410 to 270, doc.node("b")!!.let { it.x to it.y })
        assertEquals(450 to 20, doc.node("h")!!.let { it.x to it.y })
        assertEquals(800 to 0, doc.node("o")!!.let { it.x to it.y })
        // the arrow from a card in the group follows it
        assertEquals(Pt(230f, 60f), BoardGeometry.edgeCurve(doc, doc.edges.single())!!.first())
        // a card dropped onto a group: groups never steal hits from cards, and cards come first
        assertEquals("a", BoardGeometry.nodeAt(doc, Pt(140f, 40f))!!.id)
        assertEquals("g", BoardGeometry.nodeAt(doc, Pt(300f, 100f))!!.id)
        // moving a card alone does not move the group
        vm.moveTo("a", 200, 200); vm.endDrag()
        assertEquals(110, store.load("G").node("g")!!.x)
        // create + label + resize
        vm.chooseGroup(); vm.editPrompt("Ideas"); vm.confirmPrompt()
        val created = vm.state.doc.nodes.first()
        assertEquals("group", created.type)
        assertEquals("Ideas", created.label)
        vm.resizeTo(created.id, 700, 520); vm.endDrag()
        assertEquals(700 to 520, store.load("G").node(created.id)!!.let { it.width to it.height })
        vm.editCard(created.id); vm.editPrompt("Renamed"); vm.confirmPrompt()
        assertEquals("Renamed", store.load("G").node(created.id)!!.label)
    }

    @Test
    fun coloursRoundTripPresetsAndHex() {
        val text = """{"nodes":[
            {"id":"a","type":"text","text":"A","x":0,"y":0,"width":100,"height":60,"color":"#12ab9F"},
            {"id":"b","type":"text","text":"B","x":200,"y":0,"width":100,"height":60}
          ],"edges":[{"id":"e","fromNode":"a","toNode":"b","color":"3","label":"go"}]}"""
        val store = BoardStore(vault())
        File(store.boardsDir.apply { mkdirs() }, "C.canvas").writeText(text)
        val vm = BoardsViewModel(store)
        vm.open("C")
        assertEquals("#12ab9F", vm.state.doc.node("a")!!.color)
        assertEquals("3", vm.state.doc.edges.single().color)
        // untouched hex survives a save caused by another edit
        vm.select("b"); vm.setColor("6")
        var doc = store.load("C")
        assertEquals("#12ab9F", doc.node("a")!!.color)
        assertEquals("6", doc.node("b")!!.color)
        vm.selectEdge("e"); vm.setColor("1")
        doc = store.load("C")
        assertEquals("1", doc.edges.single().color)
        assertEquals("go", doc.edges.single().raw.str("label"))
        vm.setColor(null)
        doc = store.load("C")
        assertFalse(doc.edges.single().raw.fields.containsKey("color"))
        assertEquals(listOf("id", "fromNode", "toNode", "label"), doc.edges.single().raw.fields.keys.toList())
        vm.select("a"); assertEquals("#12ab9F", vm.state.selectedColor)
        vm.openColorPicker(); assertTrue(vm.state.colorPicker)
        vm.closeColorPicker(); assertFalse(vm.state.colorPicker)
    }

    @Test
    fun snapToGridIsOnByDefaultAndPersists() {
        val root = vault()
        val store = BoardStore(root)
        assertEquals(BoardSettings(snap = true, minimap = true), store.loadSettings())
        store.create("S", CanvasDoc(listOf(CanvasNode.text("a", 0, 0, 200, 100, "A"))))
        val vm = BoardsViewModel(store)
        vm.open("S")
        vm.moveTo("a", 37, -13); vm.endDrag()
        assertEquals(48 to -24, store.load("S").node("a")!!.let { it.x to it.y })
        vm.resizeTo("a", 205, 130); vm.endDrag()
        assertEquals(216 to 120, store.load("S").node("a")!!.let { it.width to it.height })
        vm.setSnap(false); vm.setMinimap(false)
        vm.moveTo("a", 37, -13); vm.endDrag()
        assertEquals(37 to -13, store.load("S").node("a")!!.let { it.x to it.y })
        val again = BoardsViewModel(BoardStore(root))
        assertEquals(BoardSettings(snap = false, minimap = false), again.state.settings)
        assertEquals(-24, BoardGeometry.snap(-13))
        assertEquals(0, BoardGeometry.snap(11))
        assertEquals(24, BoardGeometry.snap(12))
    }

    @Test
    fun minimapFitsEverythingAndTapJumps() {
        val nodes = listOf(CanvasNode.text("a", -500, -100, 200, 100, "A"), CanvasNode.text("b", 900, 600, 200, 100, "B"))
        val frame = BoardMinimapMath.bounds(nodes, Pt(0f, 0f), Pt(360f, 600f))
        assertEquals(132f / 96f, frame.w / frame.h, 0.001f)
        for (p in listOf(Pt(-500f, -100f), Pt(1100f, 700f), Pt(360f, 600f))) {
            val u = frame.toUnit(p)
            assertTrue("$p inside", u.x in 0f..1f && u.y in 0f..1f)
            val back = frame.toWorld(u.x, u.y)
            assertEquals(p.x, back.x, 0.01f); assertEquals(p.y, back.y, 0.01f)
        }
        val vm = BoardsViewModel(BoardStore(vault()))
        vm.setViewSize(400f, 600f)
        vm.setViewport(Viewport(0f, 0f, 0.5f))
        vm.jumpTo(1000f, 650f)
        val c = vm.state.viewport!!.toWorld(200f, 300f)
        assertEquals(1000f, c.x, 0.01f); assertEquals(650f, c.y, 0.01f)
    }

    @Test
    fun seedAddsTasksAndGroupOnlyOnFreshInstalls() {
        val fresh = BoardStore(vault())
        BoardsViewModel(fresh, today = { due }).ensureSeeded({ listOf("n1" to "A.md", "n2" to "B.md", "n3" to "C.md") }, { null })
        val seeded = fresh.load(BoardSeed.NAME)
        assertEquals(2, seeded.nodes.count { it.kind == CardKind.TASK })
        assertEquals(1, seeded.nodes.count { it.kind == CardKind.GROUP })
        assertEquals(due.plusDays(2), seeded.nodes.mapNotNull { it.task?.due }.single())
        // an existing install (v1 Test Board already there, marker set) is never touched
        val old = vault()
        val oldStore = BoardStore(old)
        val v1 = CanvasDoc(listOf(CanvasNode.text("seed-text", 0, 0, 300, 150, "v1")))
        oldStore.create(BoardSeed.NAME, v1)
        oldStore.markSeeded()
        val before = File(oldStore.boardsDir, "Test Board.canvas").readText()
        val vm = BoardsViewModel(BoardStore(old))
        assertFalse(vm.ensureSeeded({ error("no notes needed") }, { null }))
        vm.open(BoardSeed.NAME)
        vm.close()
        assertEquals(before, File(oldStore.boardsDir, "Test Board.canvas").readText())
    }
}
