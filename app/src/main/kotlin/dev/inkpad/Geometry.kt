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
    DASH,
    LASER,
    SPACE,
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
    MILLIMETER,
    CORNELL,
    ISOMETRIC,
    MATH,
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

fun bounds(ps: List<Point>): Box {
    val first = ps.first()
    var l = first.x
    var r = l
    var t = first.y
    var b = t
    for (p in ps) {
        l = min(l, p.x)
        r = max(r, p.x)
        t = min(t, p.y)
        b = max(b, p.y)
    }
    return Box(l, t, r, b)
}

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
    val layer: Long = 0,
) {
    val isShape
        get() = tool in Tool.LINE..Tool.OVAL

    fun radius(p: Point): Float =
        if (tool in Tool.PEN..Tool.PENCIL) (width * p.pressure / 2f).coerceAtLeast(.05f)
        else width / 2f

    val box by lazy {
        when {
            tool == Tool.TEXT || tool == Tool.IMAGE -> bounds(pts)
            isShape -> bounds(path()).expand(width / 2)
            else -> bounds(pts).expand(pts.maxOf(::radius))
        }
    }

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
        poly.size >= 3 && intersectsSelection(poly, bounds(poly))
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
    val eraseMode: EraseMode = EraseMode.PARTIAL,
    val returnAfterErase: Boolean = false,
    val ink: InkProfile = InkProfile(),
) {
    val eraserRadius
        get() = width / 2f

    fun thickness(
        pressure: Float,
        tilt: Float,
        orientation: Float? = null,
        heading: Float? = null,
    ): Float {
        if (tool !in Tool.PEN..Tool.PENCIL) return width
        val tiltWeight = sin(tilt.coerceIn(0f, PI.toFloat() / 2f))
        val shape =
            when {
                tool == Tool.PENCIL -> 1f + .55f * tiltWeight
                ink.nib == Nib.FOUNTAIN && orientation != null && heading != null ->
                    .76f + (.65f + .2f * tiltWeight) * abs(sin(heading - orientation))
                ink.nib == Nib.BRUSH -> 1f + .22f * tiltWeight
                else -> 1f
            }
        val factor = ink.factor(pressure, sensitivity)
        // Restrict nib effects to the selected range for customized profiles.
        val limit = if (tool == Tool.PENCIL) ink.maximum * 1.55f else ink.maximum
        return width * (factor * shape).coerceIn(ink.minimum, limit)
    }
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
