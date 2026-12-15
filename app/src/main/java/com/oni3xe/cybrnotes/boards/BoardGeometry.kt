package com.oni3xe.cybrnotes.boards

import kotlin.math.abs
import kotlin.math.hypot

/** A point in board (world) units. One unit is one dp at zoom 1. */
data class Pt(val x: Float, val y: Float)

/** Pure board math: edge anchors, side choice, hit tests, viewport fit. JVM-testable. */
object BoardGeometry {
    const val MIN_W = 120
    const val MIN_H = 64
    const val MIN_ZOOM = 0.15f
    const val MAX_ZOOM = 3f

    fun anchor(node: CanvasNode, side: Side): Pt {
        val x = node.x.toFloat(); val y = node.y.toFloat()
        val w = node.width.toFloat(); val h = node.height.toFloat()
        return when (side) {
            Side.TOP -> Pt(x + w / 2, y)
            Side.RIGHT -> Pt(x + w, y + h / 2)
            Side.BOTTOM -> Pt(x + w / 2, y + h)
            Side.LEFT -> Pt(x, y + h / 2)
        }
    }

    fun center(node: CanvasNode) = Pt(node.x + node.width / 2f, node.y + node.height / 2f)

    /** The side of [node] that faces [p] (used when an edge has no side, or for the drop target). */
    fun facingSide(node: CanvasNode, p: Pt): Side {
        val c = center(node)
        val dx = (p.x - c.x) / (node.width.coerceAtLeast(1) / 2f)
        val dy = (p.y - c.y) / (node.height.coerceAtLeast(1) / 2f)
        return if (abs(dx) >= abs(dy)) (if (dx >= 0) Side.RIGHT else Side.LEFT) else (if (dy >= 0) Side.BOTTOM else Side.TOP)
    }

    /** Both ends of [edge] from the current node positions, so arrows follow moved cards. */
    fun edgeEnds(doc: CanvasDoc, edge: CanvasEdge): Pair<Pt, Pt>? {
        val from = doc.node(edge.fromNode) ?: return null
        val to = doc.node(edge.toNode) ?: return null
        val fs = edge.fromSide ?: facingSide(from, center(to))
        val ts = edge.toSide ?: facingSide(to, center(from))
        return anchor(from, fs) to anchor(to, ts)
    }

    fun contains(node: CanvasNode, p: Pt): Boolean =
        p.x >= node.x && p.x <= node.x + node.width && p.y >= node.y && p.y <= node.y + node.height

    /** Topmost drawn card under [p] (cards above groups, later nodes on top), skipping [except]. */
    fun nodeAt(doc: CanvasDoc, p: Pt, except: String? = null): CanvasNode? =
        doc.nodes.lastOrNull { it.rendered && !it.isGroup && it.id != except && contains(it, p) }
            ?: doc.nodes.lastOrNull { it.isGroup && it.id != except && contains(it, p) }

    /** Nodes fully inside [group] (cards and nested groups): they move with it. */
    fun members(doc: CanvasDoc, group: CanvasNode): List<CanvasNode> =
        doc.nodes.filter { n ->
            n.id != group.id && n.rendered &&
                n.x >= group.x && n.y >= group.y &&
                n.x + n.width <= group.x + group.width && n.y + n.height <= group.y + group.height
        }

    const val GRID = 24

    fun snap(v: Int): Int = Math.floorDiv(v + GRID / 2, GRID) * GRID

    fun distanceToSegment(p: Pt, a: Pt, b: Pt): Float {
        val dx = b.x - a.x; val dy = b.y - a.y
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0f, 1f)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    fun normal(side: Side): Pt = when (side) {
        Side.TOP -> Pt(0f, -1f)
        Side.RIGHT -> Pt(1f, 0f)
        Side.BOTTOM -> Pt(0f, 1f)
        Side.LEFT -> Pt(-1f, 0f)
    }

    /** Cubic curve [start, c1, c2, end] leaving and entering along the side normals (like Obsidian). */
    fun curve(a: Pt, aSide: Side, b: Pt, bSide: Side): List<Pt> {
        val k = (hypot(b.x - a.x, b.y - a.y) * 0.4f).coerceIn(40f, 220f)
        val na = normal(aSide); val nb = normal(bSide)
        return listOf(a, Pt(a.x + na.x * k, a.y + na.y * k), Pt(b.x + nb.x * k, b.y + nb.y * k), b)
    }

    /** The curve of [edge] between [from] and [to] (already looked up). */
    fun edgeCurve(from: CanvasNode, to: CanvasNode, edge: CanvasEdge): List<Pt> {
        val fs = edge.fromSide ?: facingSide(from, center(to))
        val ts = edge.toSide ?: facingSide(to, center(from))
        return curve(anchor(from, fs), fs, anchor(to, ts), ts)
    }

    /** The curve of [edge] from the current node positions, so arrows follow moved cards. */
    fun edgeCurve(doc: CanvasDoc, edge: CanvasEdge): List<Pt>? {
        val from = doc.node(edge.fromNode) ?: return null
        val to = doc.node(edge.toNode) ?: return null
        val fs = edge.fromSide ?: facingSide(from, center(to))
        val ts = edge.toSide ?: facingSide(to, center(from))
        return curve(anchor(from, fs), fs, anchor(to, ts), ts)
    }

    fun bezier(c: List<Pt>, t: Float): Pt {
        val u = 1 - t
        val a = u * u * u; val b = 3 * u * u * t; val cc = 3 * u * t * t; val d = t * t * t
        return Pt(a * c[0].x + b * c[1].x + cc * c[2].x + d * c[3].x, a * c[0].y + b * c[1].y + cc * c[2].y + d * c[3].y)
    }

    fun distanceToCurve(p: Pt, c: List<Pt>, steps: Int = 24): Float {
        var best = Float.MAX_VALUE
        var prev = c[0]
        for (i in 1..steps) {
            val next = bezier(c, i / steps.toFloat())
            best = minOf(best, distanceToSegment(p, prev, next))
            prev = next
        }
        return best
    }

    /** Nearest drawn edge within [slop] world units of [p]. */
    fun edgeAt(doc: CanvasDoc, p: Pt, slop: Float): CanvasEdge? =
        doc.drawnEdges()
            .mapNotNull { e -> edgeCurve(doc, e)?.let { c -> e to distanceToCurve(p, c) } }
            .filter { it.second <= slop }
            .minByOrNull { it.second }?.first

    /** Zoom and pan (screen dp) that fit every drawn card into a [w] x [h] dp viewport. */
    fun fit(doc: CanvasDoc, w: Float, h: Float, margin: Float = 24f): Viewport {
        val drawn = doc.nodes.filter { it.rendered }
        if (drawn.isEmpty() || w <= 0f || h <= 0f) return Viewport(w / 2f, h / 2f, 1f)
        val minX = drawn.minOf { it.x }.toFloat(); val minY = drawn.minOf { it.y }.toFloat()
        val maxX = drawn.maxOf { it.x + it.width }.toFloat(); val maxY = drawn.maxOf { it.y + it.height }.toFloat()
        val bw = (maxX - minX).coerceAtLeast(1f); val bh = (maxY - minY).coerceAtLeast(1f)
        val zoom = minOf((w - 2 * margin) / bw, (h - 2 * margin) / bh, 1f).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val panX = w / 2f - (minX + bw / 2f) * zoom
        val panY = h / 2f - (minY + bh / 2f) * zoom
        return Viewport(panX, panY, zoom)
    }
}

/** Screen = world * zoom + pan (all in dp). */
data class Viewport(val panX: Float = 0f, val panY: Float = 0f, val zoom: Float = 1f) {
    fun toWorld(sx: Float, sy: Float) = Pt((sx - panX) / zoom, (sy - panY) / zoom)
    fun toScreen(p: Pt) = Pt(p.x * zoom + panX, p.y * zoom + panY)

    /** Pinch about [cx],[cy] (screen dp) by [factor], then pan by [dx],[dy]. */
    fun transformed(cx: Float, cy: Float, factor: Float, dx: Float, dy: Float): Viewport {
        val z = (zoom * factor).coerceIn(BoardGeometry.MIN_ZOOM, BoardGeometry.MAX_ZOOM)
        val k = z / zoom
        return Viewport(cx - (cx - panX) * k + dx, cy - (cy - panY) * k + dy, z)
    }
}
