package com.oni3xe.cybrnotes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import kotlin.math.abs
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import com.oni3xe.chromekit.HUD_BACK_CONFIRM_TITLE
import com.oni3xe.cybrnotes.boards.BoardStore
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.boards.TaskStatus
import com.oni3xe.cybrnotes.boards.Viewport
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.click
import com.oni3xe.cybrnotes.data.Folder
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteRepository
import com.oni3xe.cybrnotes.data.NotesDocument
import com.oni3xe.cybrnotes.ui.NotesRoot
import com.oni3xe.cybrnotes.ui.NotesApp
import com.oni3xe.cybrnotes.ui.VaultUi
import com.oni3xe.cybrnotes.vault.JavaVaultFs
import com.oni3xe.cybrnotes.vault.VaultNoteStore
import com.oni3xe.cybrnotes.vault.VaultState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performScrollTo
import com.oni3xe.cybrnotes.ui.NotesScreen
import com.oni3xe.cybrnotes.ui.NotesViewModel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layout v2 on the real screens: tabs (NOTES BOARDS SETTINGS), dock slots ([CREATE][MORE], [DELETE][SAVE][BACK]), Back
 * that asks before dropping edits, Settings holding the theme, and one PNG per screen. PNGs go to
 * -Doninotes.shots=DIR (default build/reports/layout-v2).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h860dp-xhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class LayoutV2ScreensTest : LayoutV2ScreensBase(411, 860)

/** The same screens on a 360dp phone (PNGs are suffixed `-360dp`). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
@OptIn(ExperimentalRoborazziApi::class)
class LayoutV2Screens360Test : LayoutV2ScreensBase(360, 780)

@OptIn(ExperimentalRoborazziApi::class)
abstract class LayoutV2ScreensBase(private val width: Int, private val height: Int) {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(RegisterActivity()).around(rule)

    private class Memory(var doc: NotesDocument) : NoteRepository {
        var writes = 0
        override fun load(): NotesDocument = doc
        override fun save(document: NotesDocument) { writes++; doc = document }
    }

    private val day = 1_764_590_400_000L // 2025-12-01 12:00 UTC

    private fun sample() = NotesDocument(
        listOf(Folder("f-work", "Work", day, day), Folder("f-home", "Home", day, day)),
        listOf(
            Note("n1", "Grocery run", "Milk, eggs, rice, chili oil and a new kettle for the flat", day, day + 9_000_000, "f-home", true),
            Note("n2", "Netwatch review", "Check the dock slots on every Oni app before Friday", day, day + 7_000_000, "f-work", false),
            Note("n3", "", "Untitled scratch line", day, day + 5_000_000, null, false),
            Note("n4", "Book list", "Neuromancer, Snow Crash, Altered Carbon", day, day + 3_000_000, null, false),
        ),
    )

    private var counter = 0
    private var lastBoards: BoardsViewModel? = null

    private fun start(doc: NotesDocument = sample()): Pair<NotesViewModel, Memory> {
        val repo = Memory(doc)
        val vm = NotesViewModel(repo, clock = { day + 10_000_000 }, newId = { "new-${++counter}" })
        val vault = java.nio.file.Files.createTempDirectory("vault").toFile()
        val boards = BoardsViewModel(BoardStore(vault))
        lastBoards = boards
        rule.setContent { Box(Modifier.size(width.dp, height.dp).testTag("shot")) { NotesRoot(vm, boards) } }
        rule.waitForIdle()
        return vm to repo
    }

    /** A dock button by its word: `[ SAVE ]` at full size, bare `SAVE` when the kit drops the brackets to fit. */
    private fun dockWord(word: String): SemanticsMatcher {
        val re = Regex("""(\[ )?$word( \])?""", RegexOption.IGNORE_CASE)
        return SemanticsMatcher("dock $word") { n ->
            n.config.getOrNull(SemanticsProperties.Text)?.any { re.matches(it.text) } == true
        }
    }
    private fun dock(word: String) = rule.onNode(dockWord(word), useUnmergedTree = true)
    private fun left(word: String) = dock(word).getUnclippedBoundsInRoot().left.value
    private fun right(word: String) = dock(word).getUnclippedBoundsInRoot().right.value

    @Test
    fun mainHasTabsAndCreateMore() {
        start()
        shot("01-list.png")
        val create = left("CREATE"); val more = left("MORE")
        assertTrue("CREATE left of MORE", create < more)
        assertEquals(0, rule.onAllNodes(dockWord("SET")).fetchSemanticsNodes().size)
        val notes = rule.onNodeWithContentDescription("Notes").getUnclippedBoundsInRoot()
        val boards = rule.onNodeWithContentDescription("Boards").getUnclippedBoundsInRoot()
        val settings = rule.onNodeWithContentDescription("Settings").getUnclippedBoundsInRoot()
        assertTrue("NOTES, BOARDS, then SETTINGS far right", notes.left < boards.left && boards.left < settings.left)
        rule.onNodeWithText("SETTINGS", useUnmergedTree = true).assertExistsCompat()
        // the old bottom bar actions are gone from the dock
        assertEquals(0, rule.onAllNodes(dockWord("THEME")).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodes(dockWord("NEW")).fetchSemanticsNodes().size)
    }

    @Test
    fun rowsHaveNoButtonsLongPressPinsAndDeletes() {
        val (vm, _) = start()
        // no per-row Pin/Del buttons any more
        assertEquals(0, rule.onAllNodes(dockWord("DEL")).fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodes(dockWord("UNPIN")).fetchSemanticsNodes().size)
        rule.onNodeWithText("Book list", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        assertEquals(NotesScreen.List, vm.state.screen)
        shot("14-row-menu.png")
        rule.onNodeWithContentDescription("Pin note").performClick()
        rule.waitForIdle()
        assertTrue(vm.state.notes.first { it.id == "n4" }.pinned)
        rule.onNodeWithText("Book list", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Unpin note").assertExistsCompat()
        rule.onNodeWithContentDescription("Delete note").performClick()
        rule.waitForIdle()
        assertEquals("n4", vm.state.pendingDeleteId)
        shot("15-row-delete-confirm.png")
        assertTrue(vm.state.notes.any { it.id == "n4" })
    }

    @Test
    fun emptyList() {
        start(NotesDocument(emptyList<Folder>(), emptyList<Note>()))
        rule.onNodeWithText("// NO NOTES", substring = true).assertExistsCompat()
        shot("02-list-empty.png")
    }

    @Test
    fun moreIsTheKitMenu() {
        val (vm, _) = start()
        dock("MORE").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("NEW FOLDER", useUnmergedTree = true).assertExistsCompat()
        rule.onNodeWithText("SORT: EDITED", useUnmergedTree = true).assertExistsCompat()
        rule.onNodeWithText("EXPORT ALL", useUnmergedTree = true).assertExistsCompat()
        // the dock stays visible under the menu: it is a popup, not a page
        assertTrue(left("CREATE") < left("MORE"))
        shot("03-more.png")
        rule.onNodeWithText("SORT: EDITED", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(com.oni3xe.cybrnotes.data.NoteSort.CREATED, vm.state.sort)
    }

    @Test
    fun folderWindowAndMovePicker() {
        val (vm, _) = start()
        // The tree replaces the folder browser: long-press a folder for its window.
        rule.onNodeWithText("WORK", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("// FOLDER", useUnmergedTree = true).assertExistsCompat()
        shot("04-folders.png")
        rule.onNodeWithContentDescription("New folder inside").performClick()
        rule.waitForIdle()
        assertEquals(com.oni3xe.cybrnotes.ui.NamePrompt.CreateFolder("f-work"), vm.state.namePrompt)
        rule.waitForIdle()
        shot("05-new-folder.png")
        rule.runOnIdle { vm.cancelPrompt(); vm.beginEdit("n2"); vm.openMovePicker() }
        rule.waitForIdle()
        shot("06-move.png")
    }

    @Test
    fun settingsTabHoldsTheme() {
        val (vm, _) = start()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.Settings, vm.state.screen)
        rule.onNodeWithText("THEME", useUnmergedTree = true).assertExistsCompat()
        rule.onNodeWithText("BUTTONS", useUnmergedTree = true).assertExistsCompat()
        // a tab page: no dock
        assertEquals(0, rule.onAllNodes(dockWord("BACK")).fetchSemanticsNodes().size)
        shot("07-settings.png")
        rule.onNodeWithContentDescription("Notes").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.List, vm.state.screen)
    }

    // ---- Boards ----

    private fun openBoardsTab() {
        rule.onNodeWithContentDescription("Boards").performClick()
        rule.waitForIdle()
    }

    private fun openTestBoard(boards: BoardsViewModel) {
        openBoardsTab()
        rule.onNodeWithText("Test Board", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals("Test Board", boards.state.open)
    }

    /** Zoom 1 with world point ([wx],[wy]) at screen (24, 24) dp. */
    private fun look(boards: BoardsViewModel, wx: Int, wy: Int, zoom: Float = 1f) {
        rule.runOnIdle { boards.setViewport(Viewport(24f - wx * zoom, 24f - wy * zoom, zoom)) }
        rule.waitForIdle()
    }

    @Test
    fun boardsTabSeedsTestBoardOnce() {
        val (vm, _) = start()
        openBoardsTab()
        rule.onNodeWithText("Test Board", useUnmergedTree = true).assertExistsCompat()
        assertTrue(left("CREATE") < left("MORE"))
        shot("boards/01-boards-list.png")
        // seeding made the sample notes (the sample vault has 4 notes, so it links the 3 newest)
        assertEquals(4, vm.state.notes.size)
        rule.onNodeWithText("Test Board", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Delete board").performClick()
        rule.waitForIdle()
        shot("boards/05-delete-confirm.png")
        rule.onNode(dockWord("DELETE")).performClick()
        rule.waitForIdle()
        assertTrue(lastBoards!!.state.boards.isEmpty())
        rule.onNodeWithContentDescription("Notes").performClick()
        rule.waitForIdle()
        openBoardsTab()
        assertTrue("Test Board is not recreated", lastBoards!!.state.boards.isEmpty())
        rule.onNodeWithText("// NO BOARDS", substring = true).assertExistsCompat()
    }

    @Test
    fun testBoardZoomedOutShowsAllCards() {
        val (_, _) = start()
        val boards = lastBoards!!
        openTestBoard(boards)
        val v = boards.state.viewport!!
        assertTrue("fit zooms out", v.zoom < 1f)
        for (id in listOf("seed-note-1", "seed-note-2", "seed-note-3", "seed-text", "seed-image", "seed-link")) {
            rule.onNodeWithTag("card-$id").assertExistsCompat()
        }
        assertTrue(left("DELETE") < left("ADD") && left("ADD") < left("BACK"))
        shot("boards/02-test-board-zoomed-out.png")
        rule.runOnIdle { boards.setViewport(v.transformed(0f, 0f, 0.5f, 0f, 0f)) }
        shot("boards/02b-test-board-far-out.png")
    }

    @Test
    fun selectedCardHasHandlesAndScanline() {
        start()
        val boards = lastBoards!!
        openTestBoard(boards)
        look(boards, -600, 140)
        rule.onNodeWithTag("card-seed-text").performClick()
        rule.waitForIdle()
        assertEquals("seed-text", boards.state.selectedNode)
        rule.onNodeWithTag("handle-seed-text-right").assertExistsCompat()
        rule.onNodeWithTag("resize-seed-text").assertExistsCompat()
        shot("boards/03-selected-card.png")
        // tapping the selected text card edits it
        rule.onNodeWithTag("card-seed-text").performClick()
        rule.waitForIdle()
        assertTrue(boards.state.prompt is com.oni3xe.cybrnotes.boards.BoardPrompt.Text)
        shot("boards/06-edit-text.png")
    }

    @Test
    fun dragFromHandleDrawsArrowAndCardsMove() {
        start()
        val boards = lastBoards!!
        openTestBoard(boards)
        // text card at (-560,160) 300x150; image at (120,260) 300x200: zoom 0.32 shows both at 360dp
        look(boards, -580, 120, zoom = 0.32f)
        val before = boards.state.doc.edges.size
        rule.runOnIdle { boards.select("seed-text") }
        rule.waitForIdle()
        // Transformed bounds: cards sit in the board's scaled world layer (unclipped bounds report the
        // unscaled size).
        val image = rule.onNodeWithTag("card-seed-image").getBoundsInRoot()
        rule.onNodeWithTag("handle-seed-text-bottom").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(40f, 40f))
        }
        rule.waitForIdle()
        val handle = rule.onNodeWithTag("handle-seed-text-bottom").getUnclippedBoundsInRoot()
        val dx = ((image.left + image.right) / 2 - (handle.left + handle.right) / 2).value
        val dy = ((image.top + image.bottom) / 2 - (handle.top + handle.bottom) / 2).value
        val density = rule.density.density
        rule.onNodeWithTag("handle-seed-text-bottom").performTouchInput {
            moveBy(androidx.compose.ui.geometry.Offset(dx * density * 0.6f - 40f, dy * density * 0.6f - 40f))
        }
        rule.waitForIdle()
        shot("boards/04-arrow-drawing.png")
        rule.onNodeWithTag("handle-seed-text-bottom").performTouchInput {
            moveBy(androidx.compose.ui.geometry.Offset(dx * density * 0.4f, dy * density * 0.4f))
            up()
        }
        rule.waitForIdle()
        val edges = boards.state.doc.edges
        assertEquals(before + 1, edges.size)
        val e = edges.last()
        assertEquals("seed-text", e.fromNode)
        assertEquals("seed-image", e.toNode)
        // persisted
        assertEquals(before + 1, boards.store.load("Test Board").edges.size)
        // drag the image card: its arrows follow (ends computed from the moved card)
        val curveBefore = com.oni3xe.cybrnotes.boards.BoardGeometry.edgeCurve(boards.state.doc, e)!!.last()
        rule.onNodeWithTag("card-seed-image").performTouchInput { swipe(center, center + androidx.compose.ui.geometry.Offset(120f, 60f), 300) }
        rule.waitForIdle()
        val moved = boards.store.load("Test Board").node("seed-image")!!
        assertTrue(moved.x > 120)
        val curveAfter = com.oni3xe.cybrnotes.boards.BoardGeometry.edgeCurve(boards.state.doc, e)!!.last()
        assertTrue(curveAfter != curveBefore)
        shot("boards/07-after-move.png")
    }

    @Test
    fun createBoardAddCardsConnectPersists() {
        val (vm, _) = start()
        openBoardsTab()
        val boards = lastBoards!!
        dock("CREATE").performClick()
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("Plan")
        rule.onNode(dockWord("SAVE")).performClick()
        rule.waitForIdle()
        assertEquals("Plan", boards.state.open)
        for (title in listOf("Netwatch review", "Book list")) {
            dock("ADD").performClick()
            rule.waitForIdle()
            rule.onNodeWithText("Link a note", useUnmergedTree = true, ignoreCase = true).performClick()
            rule.waitForIdle()
            rule.onNodeWithText(title, useUnmergedTree = true, ignoreCase = true).performClick()
            rule.waitForIdle()
        }
        dock("ADD").performClick()
        rule.waitForIdle()
        shot("boards/08-add-menu.png")
        rule.onNodeWithText("Plain text card", useUnmergedTree = true, ignoreCase = true).performClick()
        rule.waitForIdle()
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("Hello board")
        rule.onNode(dockWord("SAVE")).performClick()
        rule.waitForIdle()
        val nodes = boards.state.doc.nodes
        assertEquals(3, nodes.size)
        rule.runOnIdle {
            boards.connect(nodes[0].id, com.oni3xe.cybrnotes.boards.Side.RIGHT, nodes[1].id, com.oni3xe.cybrnotes.boards.Side.LEFT)
            boards.connect(nodes[1].id, com.oni3xe.cybrnotes.boards.Side.BOTTOM, nodes[2].id, com.oni3xe.cybrnotes.boards.Side.TOP)
        }
        rule.waitForIdle()
        dock("BACK").performClick()
        rule.waitForIdle()
        assertEquals(null, boards.state.open)
        // "reopen the app": a fresh view model over the same vault
        val again = BoardsViewModel(BoardStore(boards.store.vaultRoot))
        again.open("Plan")
        assertEquals(boards.store.load("Plan"), again.state.doc)
        assertEquals(3, again.state.doc.nodes.size)
        assertEquals(2, again.state.doc.edges.size)
        assertEquals(setOf("n2", "n4"), again.state.doc.nodes.mapNotNull { it.noteId }.toSet())
        assertTrue(again.state.doc.nodes.any { it.text == "Hello board" })
        assertTrue(vm.state.notes.size >= 4)
    }

    // ---- Boards v2 ----

    @Test
    fun v2TaskCardsToggleAndEdit() {
        start()
        val boards = lastBoards!!
        openTestBoard(boards)
        look(boards, 440, 0)
        rule.onNodeWithTag("card-seed-task-1").assertExistsCompat()
        shot("boards-v2/01-task-cards.png")
        rule.onNodeWithContentDescription("Task doing, mark done").performClick()
        rule.waitForIdle()
        assertEquals(TaskStatus.DONE, boards.store.load("Test Board").node("seed-task-1")!!.task!!.status)
        shot("boards-v2/02-task-cards-done.png")
        rule.runOnIdle { boards.select("seed-task-1") }
        rule.onNodeWithContentDescription("Edit card").performClick()
        rule.waitForIdle()
        assertTrue(boards.state.prompt is com.oni3xe.cybrnotes.boards.BoardPrompt.Task)
        shot("boards-v2/03-task-editor.png", root = true)
        rule.onNodeWithContentDescription("Status TODO").performClick()
        rule.onNode(dockWord("SAVE")).performClick()
        rule.waitForIdle()
        assertEquals(TaskStatus.TODO, boards.store.load("Test Board").node("seed-task-1")!!.task!!.status)
    }

    @Test
    fun v2GroupDragsItsCardsAndColoursPick() {
        start()
        val boards = lastBoards!!
        openTestBoard(boards)
        look(boards, -620, 60, zoom = 0.3f)
        rule.onNodeWithTag("group-label-seed-group").assertExistsCompat()
        shot("boards-v2/04-group.png")
        rule.runOnIdle { boards.setSnap(false) }
        val textX = boards.state.doc.node("seed-text")!!.x
        rule.onNodeWithTag("group-label-seed-group").performTouchInput { swipe(center, center + androidx.compose.ui.geometry.Offset(90f, 0f), 300) }
        rule.waitForIdle()
        val saved = boards.store.load("Test Board")
        assertTrue("group moved", saved.node("seed-group")!!.x > -600)
        assertEquals(saved.node("seed-group")!!.x + 600, saved.node("seed-text")!!.x - textX)
        // colour picker on a card
        look(boards, -620, 60, zoom = 0.5f)
        rule.runOnIdle { boards.select("seed-text") }
        rule.onNodeWithContentDescription("Colour tag").performClick()
        rule.waitForIdle()
        shot("boards-v2/05-colour-picker.png", root = true)
        rule.onNodeWithContentDescription("Colour Green").performClick()
        rule.waitForIdle()
        assertEquals("4", boards.store.load("Test Board").node("seed-text")!!.color)
        // and on an arrow
        rule.runOnIdle { boards.selectEdge("seed-e4"); boards.openColorPicker() }
        rule.onNodeWithContentDescription("Colour Purple").performClick()
        rule.waitForIdle()
        assertEquals("6", boards.store.load("Test Board").edges.first { it.id == "seed-e4" }.color)
        rule.runOnIdle { boards.clearSelection() }
        shot("boards-v2/06-colours.png")
    }

    @Test
    fun v2MinimapSettingsAndExport() {
        start()
        val boards = lastBoards!!
        openTestBoard(boards)
        look(boards, -620, -320)
        rule.onNodeWithTag("minimap").assertExistsCompat()
        shot("boards-v2/07-minimap.png")
        val before = boards.state.viewport!!
        rule.onNodeWithTag("minimap").performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.8f, height * 0.8f)) }
        rule.waitForIdle()
        assertTrue("minimap tap moves the view", boards.state.viewport != before)
        rule.onNodeWithContentDescription("Board settings").performClick()
        rule.waitForIdle()
        shot("boards-v2/08-board-view-settings.png", root = true)
        rule.onNodeWithContentDescription("Snap to grid off").performClick()
        rule.onNodeWithContentDescription("Minimap off").performClick()
        rule.waitForIdle()
        assertFalse(boards.state.settings.snap)
        assertFalse(BoardStore(boards.store.vaultRoot).loadSettings().minimap)
        shot("boards-v2/09-board-view-settings-off.png", root = true)
        // FileProvider caches its roots statically; Robolectric gives every test a new data dir.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            .let { (it.get(null) as MutableMap<*, *>).clear() }
        rule.onNodeWithContentDescription("Export board as PNG").performClick()
        rule.waitUntil(5_000) { !boards.state.exporting }
        rule.waitForIdle()
        assertEquals(null, boards.state.error)
        val png = File(rule.activity.cacheDir, "exports/Test Board.png")
        assertTrue("exported $png", png.isFile && png.length() > 1000)
        val head = png.readBytes().take(4)
        assertEquals(listOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()), head)
        png.copyTo(File(File(System.getProperty("oninotes.shots") ?: "build/reports/layout-v2", "boards-v2"), "10-export-${width}dp.png"), overwrite = true)
        assertEquals(0, rule.onAllNodesWithTag("minimap").fetchSemanticsNodes().size)
    }

    @Test
    fun noteCardTapOpensReadModeAndBackReturnsToBoard() {
        val (vm, _) = start()
        val boards = lastBoards!!
        openTestBoard(boards)
        val noteNode = boards.state.doc.node("seed-note-1")!!
        look(boards, noteNode.x - 20, noteNode.y - 20)
        rule.onNodeWithTag("card-seed-note-1").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.View, vm.state.screen)
        assertEquals(noteNode.noteId, vm.state.viewId)
        dock("BACK").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.List, vm.state.screen)
        assertEquals("Test Board", boards.state.open)
    }

    @Test
    fun editorDockIsDeleteSaveBack() {
        val (vm, _) = start()
        // The note is in WORK: open the folder in the tree first.
        rule.onNodeWithText("WORK", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("NETWATCH REVIEW", substring = true, ignoreCase = true).performClick()
        rule.waitForIdle()
        // A tap opens read mode; EDIT switches to the raw editor.
        assertEquals(NotesScreen.View, vm.state.screen)
        dock("EDIT").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.Edit, vm.state.screen)
        rule.onNodeWithContentDescription("Body").assertExistsCompat()
        shot("08-editor.png")
        assertTrue(left("DELETE") < left("SAVE"))
        assertTrue(left("SAVE") < left("BACK"))
        assertTrue("BACK sits in the right third", left("BACK") > width * 0.6f)
    }

    @Test
    fun bodyIsInlineUnderItsLabelFullWidth() {
        val (vm, _) = start()
        rule.runOnIdle { vm.beginEdit("n2") }
        rule.waitForIdle()
        val label = rule.onNodeWithText("BODY", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val body = rule.onNodeWithContentDescription("Body").getUnclippedBoundsInRoot()
        assertTrue("body starts under its label", body.top.value >= label.bottom.value - 0.5f)
        assertTrue("body starts at the label's left edge (full width of the panel)", abs(body.left.value - label.left.value) <= 1f)
        val title = rule.onNodeWithContentDescription("Title").getUnclippedBoundsInRoot()
        assertTrue("title keeps its boxed field in the right column", title.left.value > label.left.value + 20f)
        val widthDp = width.toFloat()
        assertTrue("body reaches the right gutter", body.right.value >= widthDp - 40f)
    }

    @Test
    fun editorBodyShots() {
        val (vm, _) = start()
        rule.onNodeWithText("[ CREATE ]", useUnmergedTree = true).let { }
        rule.runOnIdle { vm.beginCreate() }
        rule.waitForIdle()
        assertEquals(NotesScreen.Edit, vm.state.screen)
        shot("16-editor-body-empty.png")
        rule.onNodeWithContentDescription("Body").performTextInput("Line one of the body\nLine two keeps going\nLine three")
        rule.waitForIdle()
        shot("17-editor-body-text.png")
        rule.onNodeWithContentDescription("Body").performSemanticsAction(SemanticsActions.SetSelection) { it(5, 23, false) }
        rule.waitForIdle()
        shot("18-editor-body-selection.png")
    }

    @Test
    fun newNoteDockIsSaveBack() {
        val (vm, _) = start()
        dock("CREATE").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.Edit, vm.state.screen)
        assertEquals(0, rule.onAllNodes(dockWord("DELETE")).fetchSemanticsNodes().size)
        assertTrue(left("SAVE") < left("BACK"))
        shot("09-editor-new.png")
        // clean Back leaves at once
        dock("BACK").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.List, vm.state.screen)
    }

    @Test
    fun dirtyBackAsksThenKeepOrDiscard() {
        val (vm, repo) = start()
        rule.runOnIdle { vm.beginEdit("n4"); vm.editBody("Neuromancer, Snow Crash, Altered Carbon, Count Zero") }
        rule.waitForIdle()
        val writes = repo.writes
        dock("BACK").performClick()
        rule.waitForIdle()
        rule.onNodeWithText(HUD_BACK_CONFIRM_TITLE.uppercase()).assertExistsCompat()
        shot("10-back-confirm.png", root = true)
        rule.onNodeWithText("KEEP EDITING", substring = true).performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.Edit, vm.state.screen)
        dock("BACK").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("DISCARD").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.List, vm.state.screen)
        assertEquals(writes, repo.writes)
        assertFalse(repo.doc.notes.first { it.id == "n4" }.body.contains("Count Zero"))
    }

    @Test
    fun saveWritesAndReturnsToReadMode() {
        val (vm, repo) = start()
        rule.runOnIdle { vm.beginEdit("n4"); vm.editTitle("Book list 2") }
        rule.waitForIdle()
        dock("SAVE").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.View, vm.state.screen)
        assertEquals("n4", vm.state.viewId)
        assertNull(vm.state.draft)
        assertEquals("Book list 2", repo.doc.notes.first { it.id == "n4" }.title)
        rule.onNodeWithText("Book list 2", useUnmergedTree = true).assertExistsCompat()
        dock("BACK").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.List, vm.state.screen)
    }

    @Test
    fun deleteConfirmHasNoCancel() {
        val (vm, _) = start()
        rule.runOnIdle { vm.requestDelete("n2") }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("CANCEL", substring = true).fetchSemanticsNodes().size)
        shot("11-delete-confirm.png")
    }

    @Test
    fun searchNoMatch() {
        start()
        rule.onNodeWithText("TITLE OR BODY").performTextInputCompat("zzz")
        rule.waitForIdle()
        rule.onNodeWithText("// NO MATCH", substring = true).assertExistsCompat()
        shot("12-search-no-match.png")
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertExistsCompat() { assertExists() }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performTextInputCompat(text: String) {
        // The placeholder sits inside the field's decoration; type into the editable node.
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput(text)
    }

    // ---- Vault (file-backed) ----

    private fun startVault(extra: (File) -> Unit = {}): Triple<NotesViewModel, File, IntArray> {
        val root = java.nio.file.Files.createTempDirectory("vault").toFile()
        val store = VaultNoteStore(JavaVaultFs(root)) { "gen-${++counter}" }
        store.save(
            NotesDocument(
                listOf(Folder("f-work", "Work", day, day), Folder("f-proj", "Projects", day, day, "f-work"), Folder("f-home", "Home", day, day)),
                listOf(
                    Note("n1", "Grocery run", "Milk, eggs, rice", day, day + 9_000_000, "f-home", true),
                    Note("n2", "Netwatch review", "Check the dock slots", day, day + 7_000_000, "f-work", false),
                    Note("n5", "Launch plan", "Ship the vault build", day, day + 6_000_000, "f-proj", false),
                    Note("n4", "Book list", "Neuromancer, Snow Crash", day, day + 3_000_000, null, false),
                ),
            ),
        )
        extra(root)
        val vm = NotesViewModel(store, clock = { day + 10_000_000 }, newId = { "new-${++counter}" })
        val boards = BoardsViewModel(BoardStore(JavaVaultFs(root), File(root.parentFile, root.name + "-meta")))
        lastBoards = boards
        val calls = IntArray(2) // [0] change folder, [1] rescans
        val ui = VaultUi("Documents/OniNotes", { calls[0]++ }, { calls[1]++; store.preload(); vm.refresh() }, store::notePaths)
        rule.setContent { Box(Modifier.size(width.dp, height.dp).testTag("shot")) { NotesRoot(vm, boards, ui) } }
        rule.waitForIdle()
        return Triple(vm, root, calls)
    }

    @Test
    fun vaultFirstLaunchPicksAFolder() {
        var picks = 0
        var state by androidx.compose.runtime.mutableStateOf<VaultState>(VaultState.NeedsPick(lost = null, legacyNotes = 12, legacyBoards = 1))
        rule.setContent { Box(Modifier.size(width.dp, height.dp).testTag("shot")) { NotesApp(state, onPick = { picks++ }, onRescan = {}) } }
        rule.waitForIdle()
        rule.onNodeWithText("// PICK A VAULT FOLDER", useUnmergedTree = true).assertExistsCompat()
        rule.onNodeWithText("YOUR 12 NOTES", substring = true, useUnmergedTree = true).assertExistsCompat()
        shot("vault/01-first-launch-picker.png")
        rule.onAllNodesWithContentDescription("Pick vault folder")[0].performClick()
        rule.waitForIdle()
        assertEquals(1, picks)
        rule.runOnIdle { state = VaultState.NeedsPick(lost = "Documents/OniNotes", legacyNotes = 0, legacyBoards = 0) }
        rule.waitForIdle()
        rule.onNodeWithText("// VAULT ACCESS LOST", useUnmergedTree = true).assertExistsCompat()
        shot("vault/01b-access-lost-repick.png")
    }

    @Test
    fun vaultTreeExpandsFoldersFirstAndPullRescans() {
        val (vm, root, calls) = startVault()
        val workTop = rule.onNodeWithText("WORK", useUnmergedTree = true).getUnclippedBoundsInRoot().top.value
        val bookTop = rule.onNodeWithText("Book list", useUnmergedTree = true).getUnclippedBoundsInRoot().top.value
        assertTrue("folders before notes", workTop < bookTop)
        rule.onNodeWithText("WORK", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("PROJECTS", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("HOME", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Launch plan", useUnmergedTree = true).assertExistsCompat()
        assertTrue(File(root, "Work/Projects/Launch plan.md").isFile)
        rule.mainClock.advanceTimeBy(2_000)
        shot("vault/02-folder-tree-expanded.png")
        // A file added by another app shows up after pull to refresh.
        File(root, "Work/From Obsidian.md").writeText("hello")
        rule.onNodeWithText("Book list", useUnmergedTree = true).performTouchInput { swipe(center, center.copy(y = center.y + 600f), 400) }
        rule.waitForIdle()
        assertTrue("pull to refresh rescans", calls[1] >= 1)
        rule.onNodeWithText("From Obsidian", useUnmergedTree = true).assertExistsCompat()
        assertEquals(5, vm.state.notes.size)
    }

    @Test
    fun vaultSettingsRowChangesFolder() {
        val (_, _, calls) = startVault()
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Change vault folder").performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithText("Documents/OniNotes", useUnmergedTree = true).assertExistsCompat()
        shot("vault/03-settings-vault-row.png")
        rule.onNodeWithContentDescription("Change vault folder").performClick()
        rule.waitForIdle()
        assertEquals(1, calls[0])
    }

    @Test
    fun vaultDeleteConfirmsAndTrashes() {
        val (vm, root, _) = startVault()
        rule.onNodeWithText("Book list", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Delete note").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("THE FILE MOVES TO THE VAULT'S .TRASH FOLDER", useUnmergedTree = true).assertExistsCompat()
        shot("vault/04-delete-confirm.png")
        rule.runOnIdle { vm.confirmDelete() }
        rule.waitForIdle()
        assertFalse(File(root, "Book list.md").exists())
        assertTrue(File(root, ".trash/Book list.md").isFile)
        rule.onNodeWithText("WORK", useUnmergedTree = true).performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Delete folder").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("MOVE UP TO THE VAULT ROOT", substring = true, useUnmergedTree = true).assertExistsCompat()
        shot("vault/05-folder-delete-confirm.png")
    }

    // ---- Note viewer (read mode) ----

    private val fieldNotes = """
        ---
        id: field-1
        tags: [netwatch]
        ---
        # Field notes

        Sweep the **dock slots** on every Oni app, *then* ship. Run `gradlew lint` first.

        ## Checklist
        - [x] Back sits far right
        - [ ] Max three buttons
        - Read mode first
          - Edit second

        > Files are the source of truth.

        See [[Book list]] and [the spec](https://example.com/layout-v2).

        ```kotlin
        fun main() {
            val slots = 3 // max
            println("dock: ${'$'}slots")
        }
        ```

        ---
        1. Fold into PR 7
        2. Upload the APK
    """.trimIndent()

    private val syncKt = """
        package com.oni3xe.sync

        import java.io.File

        /** Copies [src] into the vault, keeping CRLF. */
        class Sync(private val root: File) {
            private val limit = 1_048_576L

            fun copy(src: File, name: String): Boolean {
                if (src.length() > limit) return false // too big
                val out = File(root, "${'$'}name.tmp")
                out.writeBytes(src.readBytes())
                return out.renameTo(File(root, name))
            }

            /* Block comment:
               two lines */
            suspend fun rescan(dirs: List<String>) = dirs.map { File(root, it) }.filter { it.isDirectory }
        }
    """.trimIndent()

    private fun startViewer() = startVault { root ->
        File(root, "Work/Field notes.md").writeText(fieldNotes)
        File(root, "Work/Sync.kt").writeText(syncKt)
        File(root, "Work/config.json").writeText("{\n  \"name\": \"oni\",\n  \"slots\": 3,\n  \"dock\": true\n}\n")
        File(root, "Work/photo.png").writeBytes(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13))
        File(root, ".obsidian").mkdirs()
        File(root, ".obsidian/app.json").writeText("{}")
    }

    private fun openInTree(name: String) {
        rule.onNodeWithText("WORK", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(name, ignoreCase = true, useUnmergedTree = true).performClick()
        rule.waitForIdle()
    }

    @Test
    fun treeListsEveryFileWithItsExtension() {
        val (vm, _, _) = startViewer()
        rule.onNodeWithText("WORK", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        for (name in listOf("Sync.kt", "config.json", "photo.png")) {
            rule.onNodeWithText(name, useUnmergedTree = true).assertExistsCompat()
        }
        assertTrue("hidden folders stay out of the tree", vm.state.folders.none { it.name.startsWith(".") })
        rule.mainClock.advanceTimeBy(2_000)
        shot("viewer/00-tree-all-files.png")
    }

    @Test
    fun viewerMarkdownReadModeWithTitleRule() {
        val (vm, _, _) = startViewer()
        openInTree("Field notes")
        assertEquals(NotesScreen.View, vm.state.screen)
        rule.onNodeWithText("WORK", useUnmergedTree = true).assertExistsCompat()
        rule.onNodeWithText("Checklist", useUnmergedTree = true).assertExistsCompat()
        assertEquals(0, rule.onAllNodesWithText("id: field-1", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size)
        val title = rule.onNodeWithTag("viewer title", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bar = rule.onNodeWithTag("title rule", useUnmergedTree = true).getUnclippedBoundsInRoot()
        // From the panel's left edge (the title sits 12dp in, after the gutter) to the end of the title text.
        assertEquals(title.left.value - 12f, bar.left.value, 0.5f)
        assertEquals(title.right.value, bar.right.value, 1f)
        assertTrue("the rule stops at the text, not the screen edge", bar.right.value < width - 40f)
        assertTrue(left("DELETE") < left("EDIT"))
        assertTrue(left("EDIT") < left("BACK"))
        assertTrue("BACK sits in the right third", left("BACK") > width * 0.6f)
        shot("viewer/01-md-read-mode.png")
        dock("BACK").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.List, vm.state.screen)
    }

    @Test
    fun viewerWrappedTitleRuleUsesTheWidestLine() {
        val (vm, _, _) = startVault { root -> File(root, "Work/A much longer note title that wraps over lines.md").writeText("Body") }
        val id = vm.state.notes.first { it.title.startsWith("A much longer") }.id
        rule.runOnIdle { vm.openNote(id) }
        rule.waitForIdle()
        val title = rule.onNodeWithTag("viewer title", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val bar = rule.onNodeWithTag("title rule", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("wraps", title.bottom.value - title.top.value > 50f)
        assertTrue(bar.right.value <= title.right.value + 1f)
        assertTrue("widest line reaches most of the width", bar.right.value > title.left.value + (title.right.value - title.left.value) * 0.5f)
        shot("viewer/05-wrapped-title.png")
    }

    @Test
    fun viewerCodeFileIsHighlighted() {
        val (vm, _, _) = startViewer()
        openInTree("Sync.kt")
        assertEquals(NotesScreen.View, vm.state.screen)
        rule.onNodeWithTag("code text", useUnmergedTree = true).assertExistsCompat()
        rule.onNodeWithText("KT", substring = true, useUnmergedTree = true).assertExistsCompat()
        shot("viewer/02-code-highlighted.png")
        dock("BACK").performClick()
        rule.waitForIdle()
        openInTree("config.json")
        shot("viewer/02b-json-highlighted.png")
    }

    @Test
    fun viewerBinaryFileCannotBePreviewedOrEdited() {
        val (vm, _, _) = startViewer()
        openInTree("photo.png")
        assertEquals(NotesScreen.View, vm.state.screen)
        rule.onNodeWithText("!! CAN'T PREVIEW THIS FILE", useUnmergedTree = true).assertExistsCompat()
        dock("EDIT").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.View, vm.state.screen)
        shot("viewer/03-binary-fallback.png")
    }

    @Test
    fun viewerEditModeSavesAndReturnsToReadMode() {
        val (vm, root, _) = startViewer()
        openInTree("Sync.kt")
        dock("EDIT").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.Edit, vm.state.screen)
        rule.onNodeWithText("NAME", useUnmergedTree = true).assertExistsCompat()
        assertEquals("non-markdown files have no pin", 0, rule.onAllNodesWithContentDescription("Pin note").fetchSemanticsNodes().size)
        shot("viewer/04-edit-mode-code.png")
        rule.runOnIdle { vm.editBody(vm.state.draft!!.body.replace("1_048_576L", "2_097_152L")) }
        rule.waitForIdle()
        dock("SAVE").performClick()
        rule.waitForIdle()
        assertEquals(NotesScreen.View, vm.state.screen)
        assertEquals(syncKt.replace("1_048_576L", "2_097_152L"), File(root, "Work/Sync.kt").readText())
        dock("BACK").performClick()
        rule.waitForIdle()
        openInTree("Field notes")
        dock("EDIT").performClick()
        rule.waitForIdle()
        shot("viewer/04b-edit-mode-markdown.png")
        dock("BACK").performClick()
        rule.waitForIdle()
        assertEquals("a clean editor goes back to read mode", NotesScreen.View, vm.state.screen)
    }

    private fun shot(name: String, root: Boolean = false) {
        rule.waitForIdle()
        val dir = File(System.getProperty("oninotes.shots") ?: "build/reports/layout-v2")
        val f = File(dir, name.replace(".png", "-${width}dp.png"))
        f.parentFile?.mkdirs()
        val opts = RoborazziOptions(taskType = RoborazziTaskType.Record)
        if (root) captureScreenRoboImage(f, opts) else rule.onNodeWithTag("shot").captureRoboImage(f, opts)
        assertTrue("missing $f", f.isFile && f.length() > 0)
    }

    private class RegisterActivity : TestRule {
        override fun apply(base: Statement, description: Description): Statement = object : Statement() {
            override fun evaluate() {
                registerRoborazziActivityToRobolectricIfNeeded()
                base.evaluate()
            }
        }
    }
}
