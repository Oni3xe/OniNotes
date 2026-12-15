package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.boards.BoardCull
import com.oni3xe.cybrnotes.boards.CostLru
import com.oni3xe.cybrnotes.boards.EdgeCache
import com.oni3xe.cybrnotes.boards.ImageSizing
import com.oni3xe.cybrnotes.boards.Viewport
import com.oni3xe.cybrnotes.boards.WorldRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Culling, edge cache, image LRU and decode sizing used by the board renderer. */
class BoardRenderTest {
    private val doc = BoardFixture.doc()

    @Test
    fun cullKeepsOnlyNodesNearTheView() {
        // 411x860 dp view at zoom 1 looking at world (600,500).
        val v = Viewport(-600f, -500f, 1f)
        val tight = BoardCull.visibleIds(doc.nodes, BoardCull.area(v, 411f, 860f, margin = 0f))
        val area = WorldRect(600f, 500f, 1011f, 1360f)
        for (n in doc.nodes.filter { it.rendered }) {
            val on = area.intersects(n.x.toFloat(), n.y.toFloat(), (n.x + n.width).toFloat(), (n.y + n.height).toFloat())
            assertEquals(n.id, on, n.id in tight)
        }
        assertTrue(tight.isNotEmpty())
        assertTrue("culls most of 150", tight.size < 40)
        // The margin only adds cards; fit-all shows everything.
        val loose = BoardCull.visibleIds(doc.nodes, BoardCull.area(v, 411f, 860f))
        assertTrue(loose.containsAll(tight))
        val all = BoardCull.visibleIds(doc.nodes, BoardCull.area(Viewport(0f, 0f, 0.01f), 411f, 860f, margin = 0f))
        assertEquals(doc.nodes.count { it.rendered }, all.size)
    }

    @Test
    fun cullAreaFollowsZoom() {
        fun same(e: WorldRect, a: WorldRect) {
            assertEquals(e.left, a.left, 1e-4f)
            assertEquals(e.top, a.top, 1e-4f)
            assertEquals(e.right, a.right, 1e-4f)
            assertEquals(e.bottom, a.bottom, 1e-4f)
        }
        same(WorldRect(0f, 0f, 200f, 400f), BoardCull.area(Viewport(0f, 0f, 2f), 400f, 800f, margin = 0f))
        same(WorldRect(-200f, -100f, 600f, 1500f), BoardCull.area(Viewport(100f, 50f, 0.5f), 400f, 800f, margin = 0f))
        // Half a view of margin on each side.
        same(WorldRect(-100f, -200f, 300f, 600f), BoardCull.area(Viewport(0f, 0f, 2f), 400f, 800f))
    }

    @Test
    fun zoomStepIsQuarterOctaves() {
        assertEquals(1f, BoardCull.zoomStep(1f), 1e-6f)
        assertEquals(1f, BoardCull.zoomStep(1.08f), 1e-6f)
        assertEquals(2f, BoardCull.zoomStep(1.95f), 1e-6f)
        assertEquals(0.5f, BoardCull.zoomStep(0.52f), 1e-6f)
        // A slow pinch from 1 to 2 crosses only 4 steps.
        val steps = (0..100).map { BoardCull.zoomStep(1f + it / 100f) }.toSet()
        assertEquals(5, steps.size)
    }

    @Test
    fun edgeCacheRebuildsOnlyMovedCardEdges() {
        val cache = EdgeCache { it.size }
        val first = cache.entries(doc)
        assertEquals(100, first.size)
        assertEquals(100, cache.built)
        // Same doc: nothing rebuilt, same list.
        assertSame(first, cache.entries(doc))
        assertEquals(100, cache.built)
        // Move one card: only edges touching it are recomputed.
        val id = "n14"
        val touching = doc.edges.count { it.fromNode == id || it.toNode == id }
        val moved = doc.replace(doc.node(id)!!.let { it.moved(it.x + 500, it.y + 40) })
        val next = cache.entries(moved)
        assertEquals(100 + touching, cache.built)
        for ((a, b) in first.zip(next)) {
            val hit = a.edge.fromNode == id || a.edge.toNode == id
            if (hit) assertFalse(a === b) else assertSame(a, b)
        }
        // A removed edge drops out without rebuilding the rest.
        val gone = moved.removeEdge(moved.edges.first().id)
        assertEquals(99, cache.entries(gone).size)
        assertEquals(100 + touching, cache.built)
    }

    @Test
    fun edgeBoundsCoverTheCurve() {
        for (e in EdgeCache { it }.entries(doc)) {
            for (p in e.curve) {
                assertTrue(p.x >= e.bounds.left && p.x <= e.bounds.right && p.y >= e.bounds.top && p.y <= e.bounds.bottom)
            }
        }
    }

    @Test
    fun lruEvictsLeastRecentlyUsedByCost() {
        val lru = CostLru<String, ByteArray>(maxCost = 300) { it.size.toLong() }
        lru.put("a", ByteArray(100))
        lru.put("b", ByteArray(100))
        lru.put("c", ByteArray(100))
        assertEquals(300, lru.totalCost())
        lru["a"] // a is now most recent
        lru.put("d", ByteArray(100))
        assertNull(lru["b"])
        assertTrue(lru["a"] != null && lru["c"] != null && lru["d"] != null)
        assertEquals(300, lru.totalCost())
        // Replacing a key counts its new cost only.
        lru.put("a", ByteArray(50))
        assertEquals(250, lru.totalCost())
        // One item over the budget is kept alone (rather than thrashing).
        lru.put("big", ByteArray(1000))
        assertEquals(1, lru.size())
        assertEquals(1000, lru.totalCost())
    }

    @Test
    fun imageDecodeSizeFollowsTheCard() {
        // 1600x1200 photo into a 300x225 dp card at xhdpi (600x450 px): sample 2, then scale to cover.
        assertEquals(2, ImageSizing.sampleSize(1600, 1200, 600, 450))
        assertEquals(600 to 450, ImageSizing.coverSize(800, 600, 600, 450))
        // Small card: sample 8 (200x150), then 160x120 covers 160x100.
        assertEquals(8, ImageSizing.sampleSize(1600, 1200, 160, 100))
        assertEquals(160 to 120, ImageSizing.coverSize(200, 150, 160, 100))
        // Never upscales or over-samples.
        assertEquals(1, ImageSizing.sampleSize(300, 200, 600, 450))
        assertEquals(300 to 200, ImageSizing.coverSize(300, 200, 600, 450))
        assertEquals(1, ImageSizing.sampleSize(0, 0, 10, 10))
    }

    @Test
    fun imageZoomBucketsArePowersOfTwo() {
        val b = com.oni3xe.cybrnotes.ui.BoardImages::zoomBucket
        assertEquals(0.25f, b(0.1f))
        assertEquals(0.5f, b(0.3f))
        assertEquals(1f, b(1f))
        assertEquals(2f, b(1.2f))
        assertEquals(2f, b(6f))
    }
}
