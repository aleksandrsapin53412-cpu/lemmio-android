package dev.inkpad

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import java.io.*
import kotlin.math.*

fun Context.withPdf(id: String, fn: (PdfRenderer) -> Unit) {
    ParcelFileDescriptor.open(assetFile(id), ParcelFileDescriptor.MODE_READ_ONLY).use {
        PdfRenderer(it).use(fn)
    }
}

class Drawing(private val ctx: Context) {
    private val images =
        object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
    private val fonts = LruCache<String, Typeface>(5)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Path()

    fun font(id: String): Typeface {
        if (id.isEmpty()) return Typeface.DEFAULT
        return fonts[id]
            ?: runCatching { Typeface.createFromFile(ctx.assetFile(id)).also { fonts.put(id, it) } }
                .getOrDefault(Typeface.DEFAULT)
    }

    fun pdfPages(id: String): List<Sheet> {
        val pages = mutableListOf<Sheet>()
        ctx.withPdf(id) { pdf ->
            repeat(pdf.pageCount) { i ->
                pdf.openPage(i).use {
                    pages +=
                        Sheet(
                            h = (1000f * it.height / it.width).toInt().coerceIn(100, 12000),
                            pdf = id,
                            index = i,
                            paper = Paper.BLANK,
                        )
                }
            }
        }
        return pages
    }

    fun image(id: String): Bitmap {
        images[id]?.let {
            return it
        }
        val path = ctx.assetFile(id).path
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opt)
        while (max(opt.outWidth, opt.outHeight) / opt.inSampleSize > 2500) opt.inSampleSize *= 2
        opt.inJustDecodeBounds = false
        return requireNotNull(BitmapFactory.decodeFile(path, opt)).also { images.put(id, it) }
    }

    fun background(c: Canvas, p: Sheet, dark: Boolean, cream: Boolean, free: Boolean = false) {
        val bg =
            when {
                p.pdf.isNotEmpty() -> Color.WHITE
                p.background != 0 -> p.background
                dark -> 0xff151c25.toInt()
                cream -> 0xfffffcef.toInt()
                else -> Color.WHITE
            }
        c.drawColor(bg)
        if (p.pdf.isNotBlank()) {
            val key = p.pdf + "-" + p.index
            val page =
                images[key]
                    ?: run {
                        val factor = min(2f, 2600f / max(p.w, p.h))
                        val bm =
                            Bitmap.createBitmap(
                                (p.w * factor).toInt(),
                                (p.h * factor).toInt(),
                                Bitmap.Config.ARGB_8888,
                            )
                        bm.eraseColor(Color.WHITE)
                        ctx.withPdf(p.pdf) {
                            it.openPage(p.index).use { page ->
                                page.render(
                                    bm,
                                    null,
                                    null,
                                    PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY,
                                )
                            }
                        }
                        images.put(key, bm)
                        bm
                    }
            c.drawBitmap(page, null, Rect(0, 0, p.w, p.h), null)
        }
        if (p.paper == Paper.BLANK) return
        val clip = c.clipBounds
        val g = p.gap.coerceAtLeast(8)
        val x0 = if (p.paper == Paper.AXES) p.w / 2 else 0
        val y0 = if (p.paper == Paper.AXES) p.h / 2 else 0
        val xs = (Math.floorDiv(clip.left - x0, g) * g + x0)..clip.right step g
        val ys = (Math.floorDiv(clip.top - y0, g) * g + y0)..clip.bottom step g
        paint.reset()
        paint.isAntiAlias = true
        paint.color = if (Color.luminance(bg) < .25f) 0xff344053.toInt() else 0xffd8e0ed.toInt()
        paint.strokeWidth = .75f
        if (p.paper == Paper.ISOMETRIC) {
            val dy = max(6f, g * .8660254f)
            val size = clip.height() * .5773503f
            for (n in floor(clip.top / dy).toInt()..ceil(clip.bottom / dy).toInt()) {
                val y = n * dy
                c.drawLine(clip.left.toFloat(), y, clip.right.toFloat(), y, paint)
            }
            val maxShift = max(abs(clip.top), abs(clip.bottom)) * .5773503f
            val i0 = floor((clip.left - maxShift) / g).toInt()
            val i1 = ceil((clip.right + maxShift) / g).toInt()
            for (i in i0..i1) {
                val atTop = i * g.toFloat()
                val shift = clip.top * .5773503f
                c.drawLine(
                    atTop + shift,
                    clip.top.toFloat(),
                    atTop + shift + size,
                    clip.bottom.toFloat(),
                    paint,
                )
                c.drawLine(
                    atTop - shift,
                    clip.top.toFloat(),
                    atTop - shift - size,
                    clip.bottom.toFloat(),
                    paint,
                )
            }
        } else if (p.paper == Paper.MILLIMETER) {
            val minor = max(2f, g / 5f)
            val originalAlpha = paint.alpha
            for (i in floor(clip.left / minor).toInt()..ceil(clip.right / minor).toInt()) {
                paint.alpha = if (i % 5 == 0) originalAlpha else originalAlpha / 2
                val x = i * minor
                c.drawLine(x, clip.top.toFloat(), x, clip.bottom.toFloat(), paint)
            }
            for (i in floor(clip.top / minor).toInt()..ceil(clip.bottom / minor).toInt()) {
                paint.alpha = if (i % 5 == 0) originalAlpha else originalAlpha / 2
                val y = i * minor
                c.drawLine(clip.left.toFloat(), y, clip.right.toFloat(), y, paint)
            }
            paint.alpha = originalAlpha
        } else if (p.paper == Paper.CORNELL || p.paper == Paper.MATH) {
            val left = if (p.paper == Paper.CORNELL) p.w * .28f else p.w * .08f
            val top = p.h * .12f
            val bottom = p.h * .82f
            for (y in ys) if (y > top && y < bottom)
                c.drawLine(left, y.toFloat(), p.w.toFloat(), y.toFloat(), paint)
            if (p.paper == Paper.MATH)
                for (x in xs) if (x > left) c.drawLine(x.toFloat(), top, x.toFloat(), bottom, paint)
            paint.strokeWidth = 1.6f
            c.drawLine(left, top, left, bottom, paint)
            c.drawLine(0f, top, p.w.toFloat(), top, paint)
            c.drawLine(0f, bottom, p.w.toFloat(), bottom, paint)
        } else if (p.paper == Paper.DOT) {
            paint.color = if (Color.luminance(bg) < .25f) 0xff627083.toInt() else 0xffaeb8bd.toInt()
            for (y in ys) for (x in xs) c.drawCircle(x.toFloat(), y.toFloat(), 1.45f, paint)
        } else {
            if (p.paper != Paper.RULED)
                for (x in xs) c.drawLine(
                    x.toFloat(),
                    clip.top.toFloat(),
                    x.toFloat(),
                    clip.bottom.toFloat(),
                    paint,
                )
            for (y in ys) c.drawLine(
                clip.left.toFloat(),
                y.toFloat(),
                clip.right.toFloat(),
                y.toFloat(),
                paint,
            )
            if (p.paper == Paper.AXES) {
                paint.color = 0xff8998b0.toInt()
                paint.strokeWidth = 2f
                c.drawLine(
                    x0.toFloat(),
                    clip.top.toFloat(),
                    x0.toFloat(),
                    clip.bottom.toFloat(),
                    paint,
                )
                c.drawLine(
                    clip.left.toFloat(),
                    y0.toFloat(),
                    clip.right.toFloat(),
                    y0.toFloat(),
                    paint,
                )
            }
        }
    }

    fun contrast(m: Mark, p: Sheet, dark: Boolean): Mark {
        if (p.pdf.isNotEmpty() || m.tool == Tool.IMAGE || m.tool == Tool.MARKER) return m
        val night = if (p.background == 0) dark else Color.luminance(p.background) < .2f
        val luma = Color.luminance(m.color)
        val rgb =
            when {
                night && luma < .24f ->
                    if (Color.blue(m.color) - Color.red(m.color) > 100) 0x72e5c6 else 0xe1ebff
                !night && luma > .7f -> 0x22385f
                else -> return m
            }
        return m.copy(color = (m.color and -0x1000000) or rgb)
    }

    fun mark(c: Canvas, m: Mark) {
        val a = m.pts.first()
        val b = m.pts.last()
        paint.reset()
        paint.isAntiAlias = true
        paint.color = m.color
        when (m.tool) {
            Tool.TEXT -> {
                paint.textSize = m.width
                paint.typeface = font(m.font)
                m.value.lines().forEachIndexed { i, line ->
                    c.drawText(line, a.x, a.y + m.width * (1 + i * 1.32f), paint)
                }
            }
            Tool.IMAGE -> {
                paint.isFilterBitmap = true
                c.drawBitmap(image(m.value), null, RectF(a.x, a.y, b.x, b.y), paint)
            }
            else -> {
                val pts = m.path()
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.style = Paint.Style.STROKE
                if (m.tool == Tool.MARKER || m.tool in Tool.LINE..Tool.OVAL) {
                    paint.strokeWidth = m.width
                    val path =
                        Path().apply {
                            moveTo(a.x, a.y)
                            pts.forEach { lineTo(it.x, it.y) }
                        }
                    if (pts.any { it.x != a.x || it.y != a.y }) c.drawPath(path, paint)
                    else c.drawPoint(a.x, a.y, paint)
                } else {
                    if (m.tool == Tool.PENCIL) paint.alpha = (paint.alpha * .64f).toInt()
                    paint.style = Paint.Style.FILL
                    outline.rewind()
                    var prev = a
                    var r = m.radius(a)
                    outline.addCircle(a.x, a.y, r, Path.Direction.CW)
                    for (i in 1 until pts.size) {
                        val next = pts[i]
                        val nextRadius = m.radius(next)
                        appendTaper(prev, next, r, nextRadius)
                        outline.addCircle(next.x, next.y, nextRadius, Path.Direction.CW)
                        prev = next
                        r = nextRadius
                    }
                    c.drawPath(outline, paint)
                }
            }
        }
    }

    fun dashes(c: Canvas, a: Point, b: Point, width: Float, color: Int) {
        paint.reset()
        paint.isAntiAlias = true
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = width
        paint.color = color
        forEachDash(a, b, width) { from, to ->
            if (from.dist(to) == 0f) c.drawPoint(from.x, from.y, paint)
            else c.drawLine(from.x, from.y, to.x, to.y, paint)
        }
    }

    // Convex hull of the two round samples. The eraser uses these same
    // linearly interpolated radii, including tilted pencil and pressure extremes.
    private fun appendTaper(a: Point, b: Point, ra: Float, rb: Float) {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val length = hypot(dx, dy)
        if (length <= abs(rb - ra) || length < 1e-6f) return
        val ux = dx / length
        val uy = dy / length
        val slope = (ra - rb) / length
        val side = sqrt((1f - slope * slope).coerceAtLeast(0f))
        val lx = ux * slope + uy * side
        val ly = uy * slope - ux * side
        val rx = ux * slope - uy * side
        val ry = uy * slope + ux * side
        outline.moveTo(a.x + ra * lx, a.y + ra * ly)
        outline.lineTo(b.x + rb * lx, b.y + rb * ly)
        outline.lineTo(b.x + rb * rx, b.y + rb * ry)
        outline.lineTo(a.x + ra * rx, a.y + ra * ry)
        outline.close()
    }

    fun thumbnail(p: Sheet, ms: List<Mark>, dark: Boolean, cream: Boolean): Bitmap {
        val h = (220f * p.h / p.w).toInt().coerceIn(32, 512)
        return Bitmap.createBitmap(220, h, Bitmap.Config.ARGB_8888).also {
            val c = Canvas(it)
            c.scale(220f / p.w, h.toFloat() / p.h)
            background(c, p, dark, cream)
            ms.forEach { m -> mark(c, contrast(m, p, dark)) }
        }
    }

    fun exportPng(page: Sheet, marks: List<Mark>, out: OutputStream) {
        val scale = min(2f, 2400f / max(page.w, page.h))
        val bitmap =
            Bitmap.createBitmap(
                (scale * page.w).roundToInt().coerceAtLeast(1),
                (scale * page.h).roundToInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
        try {
            val canvas = Canvas(bitmap)
            canvas.scale(scale, scale)
            background(canvas, page, false, false)
            marks.forEach { mark(canvas, contrast(it, page, false)) }
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        } finally {
            bitmap.recycle()
        }
    }

    fun export(db: Store, pages: List<Sheet>, free: Boolean, out: OutputStream) {
        val doc = PdfDocument()
        try {
            var num = 0
            for (p in pages) {
                val ms = db.marks(p.id)
                val tiles = linkedSetOf<Pair<Int, Int>>()
                if (free)
                    for (m in ms) {
                        val b = m.box
                        for (x in floor(b.l / p.w).toInt()..floor(b.r / p.w).toInt()) for (y in
                            floor(b.t / p.h).toInt()..floor(b.b / p.h).toInt()) {
                            require(tiles.size < 1000)
                            tiles.add(x to y)
                        }
                    }
                if (tiles.isEmpty()) tiles.add(0 to 0)
                for ((x, y) in tiles.sortedWith(compareBy({ it.second }, { it.first }))) {
                    val page =
                        doc.startPage(
                            PdfDocument.PageInfo.Builder(
                                    (.595f * p.w).roundToInt(),
                                    (.595f * p.h).roundToInt(),
                                    ++num,
                                )
                                .create()
                        )
                    val c = page.canvas
                    c.scale(.595f, .595f)
                    c.translate(-x * p.w.toFloat(), -y * p.h.toFloat())
                    background(c, p, false, false, free)
                    ms.forEach { m -> mark(c, contrast(m, p, false)) }
                    doc.finishPage(page)
                }
            }
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }
}
