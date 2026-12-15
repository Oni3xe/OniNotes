package com.oni3xe.cybrnotes.boards

/** The world rectangle a minimap shows, mapped to 0..1 on both axes. */
data class MapFrame(val x: Float, val y: Float, val w: Float, val h: Float) {
    fun toUnit(p: Pt) = Pt((p.x - x) / w, (p.y - y) / h)
    fun toWorld(ux: Float, uy: Float) = Pt(x + ux * w, y + uy * h)
}

object BoardMinimapMath {
    /**
     * Bounds of every card plus the visible area ([visTop]..[visBottom]), with a margin, widened to
     * the minimap's [aspect] (width / height) so nothing is stretched.
     */
    fun bounds(nodes: List<CanvasNode>, visTop: Pt, visBottom: Pt, aspect: Float = 132f / 96f, margin: Float = 0.06f): MapFrame {
        var minX = visTop.x; var minY = visTop.y; var maxX = visBottom.x; var maxY = visBottom.y
        for (n in nodes) {
            minX = minOf(minX, n.x.toFloat()); minY = minOf(minY, n.y.toFloat())
            maxX = maxOf(maxX, (n.x + n.width).toFloat()); maxY = maxOf(maxY, (n.y + n.height).toFloat())
        }
        var w = (maxX - minX).coerceAtLeast(1f); var h = (maxY - minY).coerceAtLeast(1f)
        val mx = w * margin; val my = h * margin
        minX -= mx; minY -= my; w += 2 * mx; h += 2 * my
        if (w / h > aspect) {
            val nh = w / aspect; minY -= (nh - h) / 2; h = nh
        } else {
            val nw = h * aspect; minX -= (nw - w) / 2; w = nw
        }
        return MapFrame(minX, minY, w, h)
    }
}
