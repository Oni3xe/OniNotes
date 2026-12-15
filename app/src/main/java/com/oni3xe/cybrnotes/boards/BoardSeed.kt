package com.oni3xe.cybrnotes.boards

import java.time.LocalDate

/**
 * The first-launch "Test Board": three note cards, a text card, an image card, a link card, two
 * task cards (one done), a group around the text and image cards, colours and arrows, spread out
 * so pan and zoom get exercised. Pure; the view model writes it once, on a fresh install only
 * (boards that already exist are never changed).
 */
object BoardSeed {
    const val NAME = "Test Board"
    const val IMAGE_ASSET = "boards/test-board-image.png"
    const val IMAGE_PATH = "attachments/oninotes-test-board.png"
    const val SAMPLE_URL = "https://jsoncanvas.org/spec/1.0/"

    /** Titles and bodies of the sample notes created when the vault has fewer than three notes. */
    val SAMPLE_NOTES = listOf(
        "Boards - start here" to "Drag a card to move it. Pinch to zoom, drag the grid to pan.\nTap a note card to open the note.",
        "Boards - arrows" to "Select a card, then drag one of its edge handles onto another card to draw an arrow.",
        "Boards - storage" to "Each board is a JSON Canvas 1.0 file in Boards/, next to your notes, so a copy of the vault opens in Obsidian.",
    )

    /** [notes] is (note id, vault-relative path) for up to three notes. */
    fun board(notes: List<Pair<String, String>>, imagePath: String?, today: LocalDate = LocalDate.of(2026, 12, 10)): CanvasDoc {
        val nodes = ArrayList<CanvasNode>()
        // Groups first so they draw behind the cards.
        nodes += CanvasNode.group("seed-group", -600, 100, 1060, 400, "MEDIA").withColor("5")
        val positions = listOf(Triple(-620, -320, "seed-note-1"), Triple(140, -420, "seed-note-2"), Triple(820, -120, "seed-note-3"))
        notes.take(3).forEachIndexed { i, (id, path) ->
            val (x, y, nid) = positions[i]
            nodes += CanvasNode.note(nid, x, y, 280, 140, path, id)
        }
        nodes += CanvasNode.text(
            "seed-text", -560, 160, 300, 150,
            "TEXT CARD\nPlain text lives right on the board. Tap a selected card to edit it.",
        ).withColor("3")
        nodes += CanvasNode.task("seed-task-1", 470, 40, 280, 72, TaskLine("Try the task cards", TaskStatus.DOING, today.plusDays(2)))
        nodes += CanvasNode.task("seed-task-2", 470, 136, 280, 72, TaskLine("Open the Test Board", TaskStatus.DONE))
        if (imagePath != null) nodes += CanvasNode.file("seed-image", 120, 260, 300, 200, imagePath)
        nodes += CanvasNode.link("seed-link", 760, 380, 300, 110, SAMPLE_URL).withColor("6")
        val ids = nodes.map { it.id }.toSet()
        val edges = listOf(
            CanvasEdge.create("seed-e1", "seed-note-1", Side.RIGHT, "seed-note-2", Side.LEFT).withColor("4"),
            CanvasEdge.create("seed-e2", "seed-note-2", Side.RIGHT, "seed-note-3", Side.TOP),
            CanvasEdge.create("seed-e3", "seed-note-1", Side.BOTTOM, "seed-text", Side.TOP),
            CanvasEdge.create("seed-e4", "seed-text", Side.RIGHT, "seed-image", Side.LEFT),
            CanvasEdge.create("seed-e5", "seed-image", Side.RIGHT, "seed-link", Side.LEFT),
            CanvasEdge.create("seed-e6", "seed-note-3", Side.BOTTOM, "seed-link", Side.TOP),
            CanvasEdge.create("seed-e7", "seed-task-1", Side.BOTTOM, "seed-task-2", Side.TOP).withColor("2"),
        ).filter { it.fromNode in ids && it.toNode in ids }
        return CanvasDoc(nodes, edges)
    }
}
