package com.oni3xe.cybrnotes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import com.oni3xe.cybrnotes.boards.BoardStore
import com.oni3xe.cybrnotes.boards.BoardsViewModel
import com.oni3xe.cybrnotes.boards.Viewport
import com.oni3xe.cybrnotes.ui.BoardPerf
import com.oni3xe.cybrnotes.ui.NotesRoot
import com.oni3xe.cybrnotes.ui.NotesViewModel
import com.oni3xe.cybrnotes.ui.VaultUi
import com.oni3xe.cybrnotes.vault.JavaVaultFs
import com.oni3xe.cybrnotes.vault.VaultNoteStore
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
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
 * JVM proxy benchmark for the board (no emulator on the build box): the 150-node / 100-edge
 * [BoardFixture] board, driven frame by frame through the view model the way the gestures do.
 * Per phase it records card recompositions, card-body recompositions and card measure passes per
 * frame (counted by [BoardPerf]) and wall-clock ms per frame for composition + layout, and for a
 * shorter run that also draws each frame into a bitmap (software draw under Robolectric).
 * Results go to build/reports/perf/board-perf.txt. Absolute ms are JVM/Robolectric numbers, not
 * phone frame times; the counts are exact.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h860dp-xhdpi")
class BoardPerfTest {
    private val rule = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain.outerRule(object : TestRule {
        override fun apply(base: Statement, description: Description) = object : Statement() {
            override fun evaluate() {
                registerRoborazziActivityToRobolectricIfNeeded()
                base.evaluate()
            }
        }
    }).around(rule)

    @After
    fun off() {
        BoardPerf.enabled = false
    }

    private class Phase(val name: String, val frames: Int, val cards: Int, val bodies: Int, val measures: Int, val ms: List<Double>) {
        fun avg() = ms.average()
        fun p95() = ms.sorted()[(ms.size * 0.95).toInt().coerceAtMost(ms.size - 1)]
        override fun toString() = "%-14s frames=%3d  card recompositions/frame=%7.2f  body recompositions/frame=%7.2f  card measures/frame=%7.2f  ms/frame avg=%7.2f p95=%7.2f".format(
            name, frames, cards.toDouble() / frames, bodies.toDouble() / frames, measures.toDouble() / frames, avg(), p95(),
        )
    }

    private lateinit var boards: BoardsViewModel

    private fun phase(name: String, frames: Int, draw: Boolean = false, step: (Int) -> Unit): Phase {
        repeat(8) { i -> rule.runOnIdle { step(i) }; rule.waitForIdle() } // warm-up
        BoardPerf.reset()
        val ms = ArrayList<Double>()
        repeat(frames) { i ->
            val t0 = System.nanoTime()
            rule.runOnIdle { step(i + 8) }
            rule.waitForIdle()
            if (draw) rule.onNodeWithTag("perf-root").captureToImage()
            ms += (System.nanoTime() - t0) / 1e6
        }
        return Phase(name, frames, BoardPerf.cardCompositions, BoardPerf.bodyCompositions, BoardPerf.cardMeasures, ms)
    }

    private fun pan(i: Int) {
        val v = boards.state.viewport!!
        val dir = if ((i / 30) % 2 == 0) 1f else -1f
        boards.setViewport(v.copy(panX = v.panX - 7f * dir, panY = v.panY - 3f * dir))
    }

    private fun zoom(i: Int) {
        val v = boards.state.viewport!!
        val f = if ((i / 20) % 2 == 0) 1.015f else 1f / 1.015f
        boards.setViewport(v.transformed(205f, 400f, f, 0f, 0f))
    }

    @Test
    fun board150PanZoomDrag() {
        BoardPerf.enabled = true
        val root = java.nio.file.Files.createTempDirectory("perf").toFile()
        BoardFixture.writeVault(root)
        val store = VaultNoteStore(JavaVaultFs(root))
        val vm = NotesViewModel(store)
        boards = BoardsViewModel(BoardStore(JavaVaultFs(root), File(root.parentFile, root.name + "-meta")))
        val ui = VaultUi("Documents/OniNotes", {}, { store.preload(); vm.refresh() }, store::notePaths)
        rule.setContent { Box(Modifier.size(411.dp, 860.dp).testTag("perf-root")) { NotesRoot(vm, boards, ui) } }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Boards").performClick()
        rule.waitForIdle()
        rule.runOnIdle { boards.open(BoardFixture.BOARD) }
        rule.waitForIdle()
        assertEquals(150, boards.state.doc.nodes.size)
        assertEquals(100, boards.state.doc.edges.size)
        // A mid-board view at zoom 1 (about 6 cards across, like a phone), images given time to decode.
        rule.runOnIdle { boards.setViewport(Viewport(-600f, -500f, 1f)) }
        repeat(30) { Thread.sleep(40); rule.waitForIdle() }

        val results = ArrayList<Phase>()
        results += phase("pan", 120, step = ::pan)
        results += phase("zoom", 120, step = ::zoom)
        rule.runOnIdle { boards.setViewport(Viewport(-600f, -500f, 1f)) }
        rule.waitForIdle()
        val dragged = boards.state.doc.node("n14")!!
        rule.runOnIdle { boards.select("n14") } // a real drag selects the card first
        rule.waitForIdle()
        results += phase("drag card", 60) { i -> boards.moveTo("n14", dragged.x + i * 24, dragged.y + i * 8) }
        rule.runOnIdle { boards.endDrag(); boards.clearSelection() }
        // Fit-all (every card on screen) is the worst case for a pan.
        rule.runOnIdle { boards.fit() }
        rule.waitForIdle()
        results += phase("pan fit-all", 60, step = ::pan)
        rule.runOnIdle { boards.setViewport(Viewport(-600f, -500f, 1f)) }
        rule.waitForIdle()
        // Same frame drawn with nothing changed: the fixed cost of the software capture itself.
        results += phase("still+draw", 30, draw = true) { }
        results += phase("pan+draw", 30, draw = true, step = ::pan)
        results += phase("zoom+draw", 30, draw = true, step = ::zoom)

        val report = buildString {
            appendLine("Board perf (JVM/Robolectric proxy, 411dp xhdpi, ${BoardFixture.BOARD}: 150 nodes, 100 edges)")
            results.forEach { appendLine(it.toString()) }
        }
        println(report)
        val out = File("build/reports/perf/board-perf.txt")
        out.parentFile.mkdirs()
        out.writeText(report)
        // Regression guards on the exact counts (not on the machine-dependent ms): a pan or zoom
        // frame must not recompose the cards (only cards entering the screen or a zoom-step
        // change do), and a drag recomposes only the dragged card.
        val by = results.associateBy { it.name }
        fun perFrame(name: String) = by.getValue(name).let { it.cards.toDouble() / it.frames }
        assertTrue("pan: ${perFrame("pan")}", perFrame("pan") < 2.0)
        assertTrue("pan fit-all: ${perFrame("pan fit-all")}", perFrame("pan fit-all") < 2.0)
        assertTrue("zoom: ${perFrame("zoom")}", perFrame("zoom") < 6.0)
        assertTrue("drag: ${perFrame("drag card")}", perFrame("drag card") <= 1.5)
    }
}
