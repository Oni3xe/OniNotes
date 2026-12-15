package com.oni3xe.cybrnotes.boards

import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/** World-space rectangle (dp at zoom 1). */
data class WorldRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun intersects(l: Float, t: Float, r: Float, b: Float) = r >= left && l <= right && b >= top && t <= bottom
}

/**
 * Rendering helpers for big boards, all pure (JVM-tested): which nodes are on screen, the zoom
 * step card borders are drawn for, and the cached edge curves.
 */
object BoardCull {
    /**
     * The world area a [viewW] x [viewH] dp view shows at [v], grown by [margin] views on every
     * side, so a short pan does not change the set of composed cards.
     */
    fun area(v: Viewport, viewW: Float, viewH: Float, margin: Float = 0.5f): WorldRect {
        val a = v.toWorld(-viewW * margin, -viewH * margin)
        val b = v.toWorld(viewW * (1 + margin), viewH * (1 + margin))
        return WorldRect(a.x, a.y, b.x, b.y)
    }

    /** Ids of drawn nodes that intersect [area]. */
    fun visibleIds(nodes: List<CanvasNode>, area: WorldRect): Set<String> {
        val out = HashSet<String>()
        for (n in nodes) {
            if (n.rendered && area.intersects(n.x.toFloat(), n.y.toFloat(), (n.x + n.width).toFloat(), (n.y + n.height).toFloat())) out += n.id
        }
        return out
    }

    /**
     * Zoom rounded to quarter octaves (x1.19 steps). Card borders are drawn for this value, so
     * cards recompose only when a pinch crosses a step, not on every frame.
     */
    fun zoomStep(zoom: Float): Float = 2f.pow((log2(zoom.coerceIn(0.05f, 8f)) * 4f).roundToInt() / 4f)
}

/**
 * Edge curves for the current doc, rebuilt only for edges whose end nodes changed (a dragged card
 * redoes its own edges, nothing else). [makePath] turns the 4 bezier points into the drawable
 * path once per change.
 */
class EdgeCache<P>(private val makePath: (List<Pt>) -> P) {
    class Entry<P>(val edge: CanvasEdge, val from: CanvasNode, val to: CanvasNode, val curve: List<Pt>, val path: P, val bounds: WorldRect)

    private var doc: CanvasDoc? = null
    private var entries: List<Entry<P>> = emptyList()
    private var byId: Map<String, Entry<P>> = emptyMap()

    /** Number of curves computed so far (tests). */
    var built = 0
        private set

    fun entries(doc: CanvasDoc): List<Entry<P>> {
        if (doc === this.doc) return entries
        val nodes = HashMap<String, CanvasNode>(doc.nodes.size * 2)
        for (n in doc.nodes) if (n.rendered) nodes[n.id] = n
        val next = ArrayList<Entry<P>>(doc.edges.size)
        for (e in doc.edges) {
            val from = nodes[e.fromNode] ?: continue
            val to = nodes[e.toNode] ?: continue
            val old = byId[e.id]
            next += if (old != null && old.edge === e && old.from === from && old.to === to) {
                old
            } else {
                built++
                val c = BoardGeometry.edgeCurve(from, to, e)
                Entry(e, from, to, c, makePath(c), WorldRect(c.minOf { it.x }, c.minOf { it.y }, c.maxOf { it.x }, c.maxOf { it.y }))
            }
        }
        this.doc = doc
        entries = next
        byId = next.associateBy { it.edge.id }
        return next
    }
}

/** A small LRU keyed cache bounded by total [maxCost] (e.g. bitmap bytes). Thread-safe. */
class CostLru<K : Any, V : Any>(private val maxCost: Long, private val cost: (V) -> Long) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)
    private var total = 0L

    @Synchronized
    operator fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V) {
        map.put(key, value)?.let { total -= cost(it) }
        total += cost(value)
        val it = map.entries.iterator()
        while (total > maxCost && it.hasNext()) {
            val e = it.next()
            if (e.key == key && map.size == 1) break
            total -= cost(e.value)
            it.remove()
        }
    }

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun totalCost(): Long = total
}

/** How big to decode a picture for a card: never much more than the card's size on screen. */
object ImageSizing {
    /** Largest power-of-two sample that keeps the image at least [tw] x [th] (cover, as cards crop). */
    fun sampleSize(iw: Int, ih: Int, tw: Int, th: Int): Int {
        if (iw <= 0 || ih <= 0 || tw <= 0 || th <= 0) return 1
        var s = 1
        while (iw / (s * 2) >= tw && ih / (s * 2) >= th) s *= 2
        return s
    }

    /** Final size covering [tw] x [th] with the image's aspect; the image itself when it is already small. */
    fun coverSize(iw: Int, ih: Int, tw: Int, th: Int): Pair<Int, Int> {
        if (iw <= 0 || ih <= 0 || tw <= 0 || th <= 0) return iw to ih
        val k = maxOf(tw.toFloat() / iw, th.toFloat() / ih)
        if (k >= 1f) return iw to ih
        return maxOf(1, (iw * k).roundToInt()) to maxOf(1, (ih * k).roundToInt())
    }
}
