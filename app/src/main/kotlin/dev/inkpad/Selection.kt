package dev.inkpad

import kotlin.math.*

enum class MarkFilter {
    ALL,
    HANDWRITING,
    IMAGES,
    SHAPES,
    TEXT,
    HIGHLIGHTER;

    fun accepts(m: Mark) =
        when (this) {
            ALL -> true
            HANDWRITING -> m.tool in Tool.PEN..Tool.PENCIL
            IMAGES -> m.tool == Tool.IMAGE
            SHAPES -> m.isShape
            TEXT -> m.tool == Tool.TEXT
            HIGHLIGHTER -> m.tool == Tool.MARKER
        }
}

internal fun rectangle(a: Point, b: Point) = listOf(a, Point(b.x, a.y), b, Point(a.x, b.y))

internal fun Mark.intersectsSelection(polygon: List<Point>, region: Box): Boolean {
    if (polygon.size < 3 || !box.meets(region)) return false
    val points =
        if (tool in listOf(Tool.TEXT, Tool.IMAGE)) {
            if (polygon.any(box::includes)) return true
            val a = Point(box.l, box.t)
            rectangle(a, Point(box.r, box.b)) + a
        } else path()
    if (points.any { inside(it, polygon) }) return true
    val area = polygon
    for (i in 1 until points.size) {
        var last = area.last()
        for (current in area) {
            if (crosses(points[i - 1], points[i], last, current)) return true
            last = current
        }
    }
    return false
}

private fun crosses(a: Point, b: Point, c: Point, d: Point): Boolean {
    if (
        max(a.x, b.x) < min(c.x, d.x) ||
            max(c.x, d.x) < min(a.x, b.x) ||
            max(a.y, b.y) < min(c.y, d.y) ||
            max(c.y, d.y) < min(a.y, b.y)
    )
        return false
    fun turn(p: Point, q: Point, r: Point): Double =
        (q.x.toDouble() - p.x) * (r.y.toDouble() - p.y) -
            (q.y.toDouble() - p.y) * (r.x.toDouble() - p.x)
    return turn(a, b, c) * turn(a, b, d) <= 0 && turn(c, d, a) * turn(c, d, b) <= 0
}
