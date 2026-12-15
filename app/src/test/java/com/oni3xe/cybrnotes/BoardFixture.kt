package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.boards.CanvasDoc
import com.oni3xe.cybrnotes.boards.CanvasEdge
import com.oni3xe.cybrnotes.boards.CanvasNode
import com.oni3xe.cybrnotes.boards.Side
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.random.Random

/**
 * A heavy, deterministic board for performance work: 150 nodes (5 groups, 50 note cards, 40 text,
 * 25 image, 30 link) and 100 edges, plus the 50 notes and 12 photos (1600x1200 PNG) it points at.
 * [writeVault] lays it out like a real Obsidian vault: `Notes/`, `attachments/`, `Boards/Perf 150.canvas`.
 */
object BoardFixture {
    const val BOARD = "Perf 150"
    const val NOTES = 50
    const val PHOTOS = 12

    fun noteId(i: Int) = "perf-note-$i"
    fun notePath(i: Int) = "Notes/Field note $i.md"
    fun photoPath(i: Int) = "attachments/photo-$i.png"

    fun doc(): CanvasDoc {
        val rnd = Random(150)
        val nodes = ArrayList<CanvasNode>()
        val cols = 12
        fun pos(i: Int) = (i % cols) * 340 to (i / cols) * 260
        // Groups behind rows of cards.
        for (g in 0 until 5) nodes += CanvasNode.group("g$g", -20, g * 520 - 40, cols * 340 + 20, 500, "Cluster $g")
        var k = 0
        repeat(NOTES) { i -> val (x, y) = pos(k++); nodes += CanvasNode.note("n$i", x, y, 300, 200, notePath(i), noteId(i)) }
        repeat(40) { i ->
            val (x, y) = pos(k++)
            nodes += CanvasNode.text("t$i", x, y, 300, 200, "## Idea $i\nSome **markdown** text for card $i, long enough to wrap over a few lines on the card.")
        }
        repeat(25) { i -> val (x, y) = pos(k++); nodes += CanvasNode.file("i$i", x, y, 300, 220, photoPath(i % PHOTOS)) }
        repeat(30) { i -> val (x, y) = pos(k++); nodes += CanvasNode.link("l$i", x, y, 300, 160, "https://example.com/articles/$i/a-long-path-name") }
        val cards = nodes.filter { !it.isGroup }
        val sides = Side.entries
        val edges = (0 until 100).map { e ->
            val a = cards[rnd.nextInt(cards.size)]
            var b = cards[rnd.nextInt(cards.size)]
            while (b.id == a.id) b = cards[rnd.nextInt(cards.size)]
            CanvasEdge.create("e$e", a.id, sides[rnd.nextInt(4)], b.id, sides[rnd.nextInt(4)])
        }
        return CanvasDoc(nodes, edges)
    }

    fun writeVault(root: File) {
        File(root, "Notes").mkdirs()
        repeat(NOTES) { i ->
            File(root, notePath(i)).writeText(
                "---\nid: ${noteId(i)}\n---\n# Field note $i\n\nObserved the **dock** on device $i. " +
                    "Lorem ipsum dolor sit amet, consectetur adipiscing elit. ".repeat(8) + "\n\n- [ ] follow up $i\n",
            )
        }
        File(root, "attachments").mkdirs()
        repeat(PHOTOS) { i -> ImageIO.write(photo(i), "png", File(root, photoPath(i))) }
        File(root, "Boards").mkdirs()
        File(root, "Boards/$BOARD.canvas").writeText(doc().encode())
    }

    private fun photo(seed: Int): BufferedImage {
        val img = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        val rnd = Random(seed)
        repeat(60) {
            g.color = Color(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256))
            g.fillRect(rnd.nextInt(1600), rnd.nextInt(1200), rnd.nextInt(400) + 20, rnd.nextInt(300) + 20)
        }
        g.dispose()
        return img
    }
}
