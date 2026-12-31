package dev.inkpad

import kotlin.math.*

internal data class FittedShape(val tool: Tool, val a: Point, val b: Point)

/** Accept only strokes close to a supported outline. Ambiguous traces stay as ink. */
internal fun fitShape(points: List<Point>): FittedShape? {
    if (points.size < 6) return null
    val a = points.first()
    val b = points.last()
    val bounds = bounds(points)
    val w = bounds.r - bounds.l
    val h = bounds.b - bounds.t
    val span = hypot(w, h)
    if (span < 38f) return null
    val chord = a.dist(b)
    if (chord >= span * .86f && points.all { distanceToLine(it, a, b, chord) < span * .054f }) {
        val traveled = points.indices.drop(1).sumOf { points[it].dist(points[it - 1]).toDouble() }
        if (traveled <= chord * 1.24) return FittedShape(Tool.LINE, a, b)
    }
    if (max(w, h) > min(w, h) * 5 || chord > span * .17f) return null
    val cx = (bounds.l + bounds.r) / 2
    val cy = (bounds.t + bounds.b) / 2
    // Check that samples cover the full perimeter before classifying a closed curve.
    var quadrants = 0
    for (p in points) {
        val x = (p.x - cx) * 2 / w
        val y = (p.y - cy) * 2 / h
        if (abs(x) >= .5f && abs(y) >= .5f)
            quadrants = quadrants or (1 shl ((if (x >= 0) 1 else 0) + (if (y >= 0) 2 else 0)))
    }
    if (quadrants != 15) return null
    fun rms(ellipse: Boolean): Double =
        sqrt(
            points.sumOf {
                val x = (it.x - cx) * 2 / w
                val y = (it.y - cy) * 2 / h
                val err = if (ellipse) hypot(x, y) - 1 else max(abs(x), abs(y)) - 1
                (err * err).toDouble()
            } / points.size
        )
    val rectError = rms(false)
    val ovalError = rms(true)
    val tool =
        when {
            rectError < .15 && rectError < ovalError * .86 -> Tool.RECT
            ovalError < .16 && ovalError < rectError * .86 -> Tool.OVAL
            else -> return null
        }
    val square = abs(w - h) / max(w, h) <= .09f
    val halfW = if (square) (w + h) / 4 else w / 2
    val halfH = if (square) halfW else h / 2
    return FittedShape(
        tool,
        a.copy(x = cx - halfW, y = cy - halfH),
        b.copy(x = cx + halfW, y = cy + halfH),
    )
}

private fun distanceToLine(p: Point, a: Point, b: Point, chord: Float) =
    abs((b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)) / chord
