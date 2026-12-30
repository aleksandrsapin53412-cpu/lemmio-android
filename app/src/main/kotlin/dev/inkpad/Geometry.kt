package dev.inkpad

import java.io.*
import java.util.UUID
import kotlin.math.*

fun uid() = UUID.randomUUID().toString()

enum class Tool {
    PEN,
    PENCIL,
    MARKER,
    ERASER,
    LASSO,
    LINE,
    ARROW,
    RECT,
    OVAL,
    TEXT,
    IMAGE,
    MOVE,
}

enum class Layout {
    FLOW,
    PAGE,
    FREE,
}

enum class Paper {
    GRID,
    RULED,
    DOT,
    BLANK,
    AXES,
}

data class Point(
    val x: Float,
    val y: Float,
    val pressure: Float = 1f,
    val tilt: Float = 0f,
    val time: Int = 0,
) {
    fun dist(q: Point) = hypot(x - q.x, y - q.y)

    fun mix(q: Point, t: Float) =
        Point(
            x + (q.x - x) * t,
            y + (q.y - y) * t,
            pressure + (q.pressure - pressure) * t,
            tilt + (q.tilt - tilt) * t,
            (time + (q.time - time) * t).roundToInt(),
        )
}

data class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    fun expand(d: Float) = Box(l - d, t - d, r + d, b + d)

    fun includes(p: Point) = p.x in l..r && p.y in t..b

    fun meets(a: Box) = a.r >= l && a.l <= r && a.b >= t && a.t <= b

    fun union(a: Box) = Box(min(l, a.l), min(t, a.t), max(r, a.r), max(b, a.b))
}

fun bounds(ps: List<Point>) =
    Box(ps.minOf { it.x }, ps.minOf { it.y }, ps.maxOf { it.x }, ps.maxOf { it.y })

fun inside(p: Point, poly: List<Point>): Boolean {
    var odd = false
    var q = poly.lastOrNull() ?: return false
    for (v in poly) {
        if ((v.y > p.y) != (q.y > p.y) && p.x < (q.x - v.x) * (p.y - v.y) / (q.y - v.y) + v.x)
            odd = !odd
        q = v
    }
    return odd
}

data class Mark(
    val tool: Tool,
    val pts: List<Point>,
    val color: Int,
    val width: Float,
    val value: String = "",
    val font: String = "",
    val id: String = uid(),
) {
    val box by lazy { bounds(pts).expand(if (tool == Tool.TEXT) 1f else width / 2) }

    fun move(dx: Float, dy: Float, scale: Float = 1f, ox: Float = 0f, oy: Float = 0f) =
        copy(
            pts =
                pts.map {
                    it.copy(x = ox + (it.x - ox) * scale + dx, y = oy + (it.y - oy) * scale + dy)
                },
            width = width * scale,
        )

    fun path(): List<Point> {
        val a = pts.first()
        val z = pts.last()
        return when (tool) {
            Tool.RECT -> listOf(a, Point(z.x, a.y), z, Point(a.x, z.y), a)
            Tool.OVAL ->
                (0..96).map {
                    val t = it * PI / 48
                    Point(
                        ((a.x + z.x) + (z.x - a.x) * cos(t).toFloat()) / 2,
                        ((a.y + z.y) + (z.y - a.y) * sin(t).toFloat()) / 2,
                    )
                }
            Tool.ARROW -> {
                val angle = atan2(z.y - a.y, z.x - a.x)
                val len = min(a.dist(z) * .4f, max(14f, width * 5))
                fun wing(d: Float) = Point(z.x - len * cos(angle + d), z.y - len * sin(angle + d))
                listOf(a, z, wing(.48f), z, wing(-.48f))
            }
            else -> pts
        }
    }

    fun inLasso(poly: List<Point>): Boolean =
        pts.any { inside(it, poly) } ||
            inside(Point((box.l + box.r) / 2, (box.t + box.b) / 2), poly)

    // Split each segment exactly where it crosses the circular eraser.
    fun cut(c: Point, radius: Float, whole: Boolean): List<Mark> {
        if (!box.expand(radius).includes(c)) return listOf(this)
        if (tool == Tool.IMAGE || tool == Tool.TEXT) return emptyList()
        val path = path()
        val rad = radius + width / 2
        if (path.size == 1) return if (c.dist(path.first()) <= rad) emptyList() else listOf(this)
        val result = mutableListOf<Mark>()
        var part = mutableListOf<Point>()
        var touched = false
        fun finish() {
            if (part.isNotEmpty())
                result +=
                    copy(
                        tool = if (tool in Tool.LINE..Tool.OVAL) Tool.PEN else tool,
                        pts = part,
                        id = uid(),
                    )
            part = mutableListOf()
        }
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            val dx = b.x - a.x
            val dy = b.y - a.y
            val d = dx * dx + dy * dy
            if (d < 1e-9f) continue
            val t = ((c.x - a.x) * dx + (c.y - a.y) * dy) / d
            val distance = hypot(a.x + t * dx - c.x, a.y + t * dy - c.y)
            val offset = sqrt(max(0f, rad * rad - distance * distance) / d)
            val start = max(0f, t - offset)
            val end = min(1f, t + offset)
            if (start >= end) {
                if (part.isEmpty()) part += a
                part += b
                continue
            }
            if (whole) return emptyList()
            touched = true
            if (start > 0) {
                if (part.isEmpty()) part += a
                part += a.mix(b, start)
            }
            finish()
            if (end < 1) {
                part += a.mix(b, end)
                part += b
            }
        }
        if (!touched) return listOf(this)
        finish()
        return result
    }
}

object Vectors {
    fun pack(ps: List<Point>): ByteArray {
        val buf = ByteArrayOutputStream(8 + ps.size * 20)
        DataOutputStream(buf).use { o ->
            o.writeInt(1)
            o.writeInt(ps.size)
            ps.forEach {
                o.writeFloat(it.x)
                o.writeFloat(it.y)
                o.writeFloat(it.pressure)
                o.writeFloat(it.tilt)
                o.writeInt(it.time)
            }
        }
        return buf.toByteArray()
    }

    fun read(data: ByteArray): List<Point> =
        DataInputStream(data.inputStream()).use { i ->
            require(i.readInt() == 1)
            val n = i.readInt()
            require(n in 1..90000 && i.available() == n * 20)
            List(n) {
                Point(i.readFloat(), i.readFloat(), i.readFloat(), i.readFloat(), i.readInt())
                    .also {
                        require(
                            it.x.isFinite() &&
                                it.y.isFinite() &&
                                it.pressure.isFinite() &&
                                it.tilt.isFinite()
                        )
                    }
            }
        }
}

data class Brush(
    val tool: Tool = Tool.PEN,
    val color: Int = 0xff2855ce.toInt(),
    val width: Float = 3f,
    val sensitivity: Float = 1f,
    val whole: Boolean = false,
) {
    fun thickness(pressure: Float, tilt: Float): Float =
        if (tool == Tool.PEN || tool == Tool.PENCIL)
            width *
                (.28f + .92f * pressure.coerceIn(0f, 1f).pow(1f / sensitivity.coerceIn(.2f, 3f))) *
                (if (tool == Tool.PENCIL) 1f + .55f * sin(tilt) else 1f)
        else width
}

data class Edit(val before: List<Mark>, val after: List<Mark>)

class History(private val limit: Int = 100) {
    private val past = ArrayDeque<Edit>()
    private val future = ArrayDeque<Edit>()

    fun push(change: Edit) {
        past.addLast(change)
        if (past.size > limit) past.removeFirst()
        future.clear()
    }

    fun undo() =
        past.removeLastOrNull()?.let {
            future.addLast(it)
            Edit(it.after, it.before)
        }

    fun redo() = future.removeLastOrNull()?.also { past.addLast(it) }
}
