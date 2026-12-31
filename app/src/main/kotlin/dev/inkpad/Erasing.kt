package dev.inkpad

import kotlin.math.*

enum class EraseMode {
    PARTIAL,
    STROKE,
    SHAPE,
    MARKER,
}

private data class Interval(val from: Double, val to: Double)

/** A swept eraser is the capsule formed by a segment and a page-space radius. */
internal class Sweep(val start: Point, val end: Point, val radius: Float) {
    private val vx = end.x.toDouble() - start.x
    private val vy = end.y.toDouble() - start.y
    private val length = hypot(vx, vy)
    private val ux = if (length > 0) vx / length else 1.0
    private val uy = if (length > 0) vy / length else 0.0
    val box = span(start, end).expand(radius)

    fun covers(p: Point, halfWidth: Float): Boolean {
        val x = p.x.toDouble() - start.x
        val y = p.y.toDouble() - start.y
        val projection = (x * ux + y * uy).coerceIn(0.0, length)
        return hypot(x - projection * ux, y - projection * uy) <= radius + halfWidth
    }

    fun meets(rect: Box): Boolean {
        if (!box.meets(rect)) return false
        if (rect.includes(start) || rect.includes(end)) return true
        val ul = Point(rect.l, rect.t)
        val ur = Point(rect.r, rect.t)
        val lr = Point(rect.r, rect.b)
        val ll = Point(rect.l, rect.b)
        return hit(ul, ur, 0f, 0f) != null ||
            hit(ur, lr, 0f, 0f) != null ||
            hit(lr, ll, 0f, 0f) != null ||
            hit(ll, ul, 0f, 0f) != null ||
            listOf(ul, ur, lr, ll).any { covers(it, 0f) }
    }

    fun cut(mark: Mark, mode: EraseMode): List<Mark>? {
        if (!mark.box.meets(box)) return null
        if (mode == EraseMode.SHAPE && !mark.isShape) return null
        if (mode == EraseMode.MARKER && mark.tool != Tool.MARKER) return null
        if (mark.tool == Tool.TEXT || mark.tool == Tool.IMAGE)
            return if (meets(mark.box)) emptyList() else null
        val points = mark.path().withoutCoincidentPoints(mark::radius)
        if (points.size == 1)
            return if (covers(points.first(), mark.radius(points.first()))) emptyList() else null

        val whole = mode == EraseMode.STROKE || mode == EraseMode.SHAPE
        val remaining = mutableListOf<List<Point>>()
        var fragment = mutableListOf<Point>()
        var changed = false
        fun append(point: Point) {
            val last = fragment.lastOrNull()
            if (last == null || last.x != point.x || last.y != point.y) {
                fragment.add(point)
            } else if (mark.radius(point) > mark.radius(last)) {
                fragment[fragment.lastIndex] = point
            }
        }
        fun finish() {
            if (fragment.size >= 2) remaining.add(fragment)
            fragment = mutableListOf()
        }
        var a = points.first()
        for (i in 1 until points.size) {
            val b = points[i]
            val ar = mark.radius(a)
            val br = mark.radius(b)
            val hit =
                if (span(a, b).expand(max(ar, br)).meets(box)) {
                    hit(a, b, ar, br)?.takeUnless { interval ->
                        // A newly written Float endpoint can round to the inside of its
                        // own cut. Ignore only a few ULPs of endpoint overlap.
                        val atEndpoint =
                            interval.from <= PARAM_EPS || interval.to >= 1.0 - PARAM_EPS
                        val wholeSegment =
                            interval.from <= PARAM_EPS && interval.to >= 1.0 - PARAM_EPS
                        val tolerance =
                            4f * maxOf(Math.ulp(a.x), Math.ulp(a.y), Math.ulp(b.x), Math.ulp(b.y))
                        atEndpoint &&
                            !wholeSegment &&
                            (interval.to - interval.from) * a.dist(b) <= tolerance
                    }
                } else null
            if (hit == null) {
                append(a)
                append(b)
            } else {
                if (whole) return emptyList()
                changed = true
                if (hit.from > PARAM_EPS) {
                    append(a)
                    append(a.mix(b, hit.from.toFloat()))
                }
                finish()
                if (hit.to < 1.0 - PARAM_EPS) {
                    append(a.mix(b, hit.to.toFloat()))
                    append(b)
                }
            }
            a = b
        }
        if (!changed) return null
        finish()
        if (
            remaining.size > 1 &&
                points.first().dist(points.last()) <= .00001f &&
                remaining.first().first() == points.first() &&
                remaining.last().last() == points.last()
        ) {
            val endPiece = remaining.removeAt(remaining.lastIndex)
            remaining[0] = endPiece + remaining.first().drop(1)
        }
        return remaining.map { piece ->
            // Shape samples do not drive width. A fragment is an ordinary constant-width vector.
            if (mark.isShape)
                mark.copy(tool = Tool.PEN, pts = piece.map { it.copy(pressure = 1f) }, id = uid())
            else mark.copy(pts = piece, id = uid())
        }
    }

    private fun hit(a: Point, b: Point, ar: Float, br: Float): Interval? {
        val x = a.x.toDouble() - start.x
        val y = a.y.toDouble() - start.y
        val dx = b.x.toDouble() - a.x
        val dy = b.y.toDouble() - a.y
        val along = x * ux + y * uy
        val alongDelta = dx * ux + dy * uy
        val baseRadius = radius.toDouble() + ar
        val radiusDelta = br.toDouble() - ar
        if (length == 0.0) return intersection(x, y, dx, dy, baseRadius, radiusDelta, 0.0, 1.0)

        // Projection onto the eraser's axis partitions the distance equation into two
        // circular ends and a strip. On each interval distance² minus radius² is quadratic.
        val first = if (alongDelta == 0.0) 0.0 else (-along / alongDelta).coerceIn(0.0, 1.0)
        val second =
            if (alongDelta == 0.0) 1.0 else ((length - along) / alongDelta).coerceIn(0.0, 1.0)
        val cuts = doubleArrayOf(0.0, min(first, second), max(first, second), 1.0)
        var from = Double.POSITIVE_INFINITY
        var to = Double.NEGATIVE_INFINITY
        for (i in 1 until cuts.size) {
            val lo = cuts[i - 1]
            val hi = cuts[i]
            if (hi - lo <= PARAM_EPS) continue
            val projected = along + alongDelta * (lo + hi) * .5
            val part =
                when {
                    projected <= 0.0 -> intersection(x, y, dx, dy, baseRadius, radiusDelta, lo, hi)
                    projected >= length ->
                        intersection(x - vx, y - vy, dx, dy, baseRadius, radiusDelta, lo, hi)
                    else ->
                        intersection(
                            x * uy - y * ux,
                            0.0,
                            dx * uy - dy * ux,
                            0.0,
                            baseRadius,
                            radiusDelta,
                            lo,
                            hi,
                        )
                }
            if (part != null) {
                from = min(from, part.from)
                to = max(to, part.to)
            }
        }
        return if (from < to) Interval(from, to) else null
    }

    private fun intersection(
        x: Double,
        y: Double,
        dx: Double,
        dy: Double,
        r: Double,
        dr: Double,
        lo: Double,
        hi: Double,
    ): Interval? {
        val a = dx * dx + dy * dy - dr * dr
        val b = 2.0 * (x * dx + y * dy - r * dr)
        val c = x * x + y * y - r * r
        val d = b * b - 4.0 * a * c
        var rt1 = lo
        var rt2 = lo
        if (abs(a) < 1e-12) {
            if (abs(b) >= 1e-12) rt1 = (-c / b).coerceIn(lo, hi)
        } else if (d >= 0.0) {
            val sign = if (b >= 0.0) 1.0 else -1.0
            val q = -.5 * (b + sign * sqrt(d))
            val v1 = q / a
            val v2 = if (q == 0.0) v1 else c / q
            rt1 = min(v1, v2).coerceIn(lo, hi)
            rt2 = max(v1, v2).coerceIn(lo, hi)
        }
        // The capsule expanded by a linearly changing radius gives a convex hit
        // interval. Test the open pieces to handle tangent and degenerate quadratics.
        fun inside(l: Double, h: Double): Boolean {
            if (h - l <= PARAM_EPS) return false
            val mid = (l + h) * .5
            return (a * mid + b) * mid + c <= 0.0
        }
        val left = min(rt1, rt2)
        val right = max(rt1, rt2)
        val first = inside(lo, left)
        val middle = inside(left, right)
        val last = inside(right, hi)
        if (!first && !middle && !last) return null
        return Interval(
            if (first) lo else if (middle) left else right,
            if (last) hi else if (middle) right else left,
        )
    }
}

private const val PARAM_EPS = 1e-10

private fun span(a: Point, b: Point) =
    Box(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))

private fun List<Point>.withoutCoincidentPoints(radius: (Point) -> Float): List<Point> {
    var repeated = false
    for (i in 1 until size) {
        if (this[i].dist(this[i - 1]) <= .00001f) {
            repeated = true
            break
        }
    }
    if (!repeated) return this
    val distinct = mutableListOf(first())
    for (i in 1 until size) {
        val p = this[i]
        if (distinct.last().dist(p) > .00001f) distinct.add(p)
        else if (radius(p) > radius(distinct.last())) distinct[distinct.lastIndex] = p
    }
    return distinct
}

/** A gesture's preview refers to original indices. SQLite and history change only on commit. */
internal class ErasePass(
    private val marks: List<Mark>,
    private val mode: EraseMode,
    private val selected: Set<String> = emptySet(),
    private val index: () -> MarkGrid? = { null },
) {
    private val replacements = mutableMapOf<Int, List<Mark>>()
    val size
        get() = marks.size

    fun preview(index: Int): List<Mark>? = replacements[index]

    fun original(index: Int): Mark = marks[index]

    fun advance(start: Point, end: Point, radius: Float, dirty: (Int) -> Unit) {
        val sweep = Sweep(start, end, radius)
        fun candidate(index: Int) {
            if (mode == EraseMode.MARKER && selected.isNotEmpty() && marks[index].id !in selected)
                return
            val pieces = replacements[index]
            if (pieces == null) {
                val cut = sweep.cut(marks[index], mode) ?: return
                replacements[index] = cut
            } else {
                var hit = false
                val kept =
                    pieces.flatMap { piece ->
                        sweep.cut(piece, mode)?.also { hit = true } ?: listOf(piece)
                    }
                if (!hit) return
                replacements[index] = kept
            }
            dirty(index)
        }
        val prepared = index()
        if (prepared != null) prepared.visit(sweep.box, ::candidate)
        else marks.indices.forEach(::candidate)
    }

    fun edit(): Edit {
        val indices = replacements.keys.sorted()
        return Edit(indices.map { marks[it] }, indices.flatMap { replacements.getValue(it) })
    }
}

/** Oversize marks and very long searches use a bounded linear fallback. */
internal class MarkGrid(private val marks: List<Mark>) {
    private val cells = mutableMapOf<Long, MutableList<Int>>()
    private val large = mutableListOf<Int>()
    private val seen = IntArray(marks.size)
    private var query = 0

    init {
        marks.forEachIndexed { i, mark ->
            if (!walk(mark.box) { cells.getOrPut(it) { mutableListOf() }.add(i) }) large.add(i)
        }
    }

    fun visit(box: Box, found: (Int) -> Unit) {
        if (query == Int.MAX_VALUE) {
            seen.fill(0)
            query = 0
        }
        query++
        fun candidate(i: Int) {
            if (seen[i] == query) return
            seen[i] = query
            if (box.meets(marks[i].box)) found(i)
        }
        if (walk(box) { key -> cells[key]?.forEach(::candidate) }) large.forEach(::candidate)
        else marks.indices.forEach(::candidate)
    }

    private inline fun walk(box: Box, cell: (Long) -> Unit): Boolean {
        val x0 = floor(box.l / 96).toInt()
        val y0 = floor(box.t / 96).toInt()
        val x1 = floor(box.r / 96).toInt()
        val y1 = floor(box.b / 96).toInt()
        val w = x1.toLong() - x0 + 1
        val h = y1.toLong() - y0 + 1
        if (w > 128 || h > 128 || w * h > 128) return false
        for (y in y0..y1) for (x in x0..x1) cell(
            (x.toLong() shl 32) or (y.toLong() and 0xffffffffL)
        )
        return true
    }
}
