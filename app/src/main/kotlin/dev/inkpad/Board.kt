package dev.inkpad

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.*
import androidx.compose.runtime.*
import java.util.concurrent.Future
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.*

class Board(ctx: Context, val db: Store, var book: Book, start: Int) : View(ctx) {
    var pages by mutableStateOf(db.pages(book.id))
    var page by mutableIntStateOf(start.coerceIn(pages.indices))
    private var chosenBrush by mutableStateOf(Brush())
    private var previousBrush = chosenBrush
    var brush: Brush
        get() = chosenBrush
        set(value) {
            if (chosenBrush.tool != Tool.ERASER && value.tool == Tool.ERASER)
                previousBrush = chosenBrush
            chosenBrush = value
        }

    fun restoreBrush() {
        if (brush.tool == Tool.ERASER) brush = previousBrush
    }

    var selected by mutableStateOf(setOf<String>())
    var diagnostics = false
    var navigation = Navigation()
    var rectangularLasso = false
    var snapShapes = false
    private var pdfHit: PdfHit? = null
    private var snappedShape: FittedShape? = null
    private var holdAnchor: Point? = null
    private val shapeTimer = Runnable {
        if (snapShapes && pen >= 0 && current.tool == Tool.PEN) {
            snappedShape = fitShape(trace)
            invalidate()
        }
    }
    var markFilter = MarkFilter.ALL
    val zoomPercent
        get() = (scale * 100f).roundToInt()

    private val historyGesture = HistoryGesture(10f * resources.displayMetrics.density)
    var diagnosis by mutableStateOf("")
    var failed by mutableStateOf(false)
    var pending by mutableIntStateOf(0)
    var revision by mutableIntStateOf(0)
    var night = false
    var cream = false
    var onText: (Point, Mark?) -> Unit = { _, _ -> }
    var onImage: (Point) -> Unit = {}
    var onSwitch: () -> Unit = {}
    var onFailure: (String) -> Unit = {}
    val renderer = Drawing(ctx)
    val sheet
        get() = pages[page]

    private val cache = linkedMapOf<String, MutableList<Mark>>()
    private val layers = mutableMapOf<String, InkLayers>()
    private val pageIndices = mutableMapOf<String, Future<MarkGrid>>()
    private var erasing: ErasePass? = null
    private val eraseDirty = mutableSetOf<Int>()
    private var eraserTip: Point? = null
    private var hoverTip: Point? = null
    private val histories = mutableMapOf<String, History>()
    private val errors = mutableListOf<Pair<String, Edit>>()
    var zoomWindow by mutableStateOf(false)
        private set

    var windowHeight by mutableFloatStateOf(.45f)
        private set

    var windowMagnification by mutableFloatStateOf(2.8f)
        private set

    var advanceWindow by mutableStateOf(true)
    private var windowOrigin = Point(0f, 0f)
    private var overviewPointer = -1
    private val writingTop
        get() = if (zoomWindow) (height * (1f - windowHeight)).toInt() else 0

    private var scale by mutableFloatStateOf(0f)
    private var tx = 0f
    private var ty = 0f
    private var pen = -1
    private var fingerInk = false
    private var active = -1
    private var startTime = 0L
    private var current = Brush()
    private val trace = mutableListOf<Point>()
    private val inkFilter = InkFilter()
    private var previousRaw: Point? = null
    private var capabilities = PenCapabilities()
    private var laser: LaserTrace? = null

    private data class LaserTrace(val page: String, val mark: Mark, val ended: Long)

    private data class PenCapabilities(
        val pressure: Boolean = true,
        val tilt: Boolean = false,
        val orientation: Boolean = false,
    )

    private var dragging = false
    private var button = false
    private var lastSwitch = 0L
    private var lastFingers = mapOf<Int, Point>()
    private val outline =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xff4578ef.toInt()
            strokeWidth = 2f
        }
    private val spacing = 18f
    private var anchor = page
    private val flow
        get() = book.layout == Layout.FLOW && !zoomWindow

    private val free
        get() = book.layout == Layout.FREE

    private fun y(i: Int): Float {
        if (!flow) return 0f
        var d = 0f
        for (j in min(i, anchor) until max(i, anchor)) d += pages[j].h + spacing
        return if (i < anchor) -d else d
    }

    private fun content(i: Int): MutableList<Mark> {
        val id = pages[i].id
        return cache.getOrPut(id) { db.marks(id).toMutableList().also { prepareIndex(id, it) } }
    }

    private fun prepareIndex(id: String, marks: List<Mark>) {
        pageIndices.remove(id)?.cancel(false)
        if (marks.size < 160) return
        val snapshot = marks.toList()
        pageIndices[id] =
            geometryWorker.schedule<MarkGrid>({ MarkGrid(snapshot) }, 120, TimeUnit.MILLISECONDS)
    }

    private fun pos(x: Float, y: Float, i: Int = page) =
        Point((x - tx) / scale, (y - ty) / scale - y(i))

    fun center() = pos(width * .3f, height * .33f)

    fun fit() {
        if (pen >= 0) finish(true)
        anchor = page
        if (zoomWindow) {
            setWindowOrigin(windowOrigin)
            return
        }
        scale = (width - 24f).coerceAtLeast(1f) / sheet.w
        tx = 12f
        ty = 12f
        invalidate()
    }

    fun zoomToActualSize() {
        if (pen >= 0) finish(true)
        if (scale <= 0f || zoomWindow) return
        val cx = width / 2f
        val cy = height / 2f
        tx = cx - (cx - tx) / scale
        ty = cy - (cy - ty) / scale
        scale = 1f
        invalidate()
    }

    fun go(i: Int) {
        if (pen >= 0) finish(true)
        selected = emptySet()
        pdfHit = null
        page = i.coerceIn(pages.indices)
        windowOrigin = Point(0f, 0f)
        fit()
    }

    fun toggleZoomWindow() {
        if (zoomWindow) {
            zoomWindow = false
            fit()
        } else if (!free) {
            if (pen >= 0) finish(true)
            zoomWindow = true
            val origin = Point((-tx / scale).coerceAtLeast(0f), (-ty / scale).coerceAtLeast(0f))
            setWindowOrigin(origin)
        }
    }

    fun resizeZoomWindow(
        magnification: Float = windowMagnification,
        fraction: Float = windowHeight,
    ) {
        if (pen >= 0) finish(true)
        windowMagnification = magnification.coerceIn(1.6f, 6f)
        windowHeight = fraction.coerceIn(.26f, .55f)
        if (zoomWindow) setWindowOrigin(windowOrigin)
    }

    fun nextWritingLine() {
        if (zoomWindow) setWindowOrigin(Point(0f, windowOrigin.y + sheet.gap))
    }

    private fun setWindowOrigin(origin: Point) {
        scale = (width - 24f).coerceAtLeast(1f) / sheet.w * windowMagnification
        windowOrigin =
            Point(
                origin.x.coerceIn(0f, (sheet.w - width / scale).coerceAtLeast(0f)),
                origin.y.coerceIn(0f, (sheet.h - (height - writingTop) / scale).coerceAtLeast(0f)),
            )
        tx = -windowOrigin.x * scale
        ty = writingTop - windowOrigin.y * scale
        invalidate()
    }

    private fun overviewScale(): Float =
        min(
            (width - 24f).coerceAtLeast(1f) / sheet.w,
            (writingTop - 22f).coerceAtLeast(1f) / sheet.h,
        )

    private fun placeWritingWindow(x: Float, y: Float) {
        val z = overviewScale()
        val left = (width - sheet.w * z) / 2f
        setWindowOrigin(
            Point(
                (x - left) / z - width / scale * .5f,
                (y - 9f) / z - (height - writingTop) / scale * .5f,
            )
        )
    }

    private fun drawOverview(c: Canvas) {
        val z = overviewScale()
        val saved = c.save()
        val left = (width - sheet.w * z) / 2f
        try {
            c.clipRect(0, 0, width, writingTop)
            c.drawColor(if (night) 0xff101518.toInt() else 0xffe7ecf6.toInt())
            c.translate(left, 9f)
            c.scale(z, z)
            c.clipRect(0, 0, sheet.w, sheet.h)
            val pass = erasing
            val marks = content(page)
            if (c.isHardwareAccelerated) {
                drawLayers(c, sheet, marks, pass)
            } else {
                renderer.background(c, sheet, night, cream)
                if (pass != null) drawErasingRange(c, sheet, pass, 0, pass.size)
                else marks.forEach { renderer.mark(c, renderer.contrast(it, sheet, night)) }
            }
            outline.strokeWidth = 2f / z
            c.drawRect(
                windowOrigin.x,
                windowOrigin.y,
                windowOrigin.x + width / scale,
                windowOrigin.y + (height - writingTop) / scale,
                outline,
            )
        } finally {
            c.restoreToCount(saved)
        }
        outline.strokeWidth = 2f
        c.drawLine(0f, writingTop.toFloat(), width.toFloat(), writingTop.toFloat(), outline)
    }

    internal fun showPdfHit(hit: PdfHit) {
        if (zoomWindow) toggleZoomWindow()
        val index = pages.indexOfFirst { it.id == hit.sheetId }
        if (index < 0) return
        go(index)
        pdfHit = hit
        val top = hit.rectangles.minOfOrNull { it.t } ?: 0f
        ty = height * .22f - top * scale
        if (!free) ty = min(12f, ty)
        invalidate()
    }

    internal fun highlightPdfHit(hit: PdfHit) {
        if (sheet.id != hit.sheetId) return
        val marks =
            hit.rectangles
                .filter { it.r > it.l && it.b > it.t }
                .map {
                    val y = (it.t + it.b) / 2
                    val width = (it.b - it.t).coerceAtMost((it.r - it.l) * .9f)
                    Mark(
                        Tool.MARKER,
                        listOf(Point(it.l + width / 2f, y), Point(it.r - width / 2f, y)),
                        0x6affcb3b,
                        width,
                    )
                }
        pdfHit = null
        insert(marks)
    }

    fun theme(dark: Boolean, warm: Boolean) {
        if (night != dark || cream != warm) {
            night = dark
            cream = warm
            layers.clear()
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        if (zoomWindow) setWindowOrigin(windowOrigin)
        else if (ow == 0 || scale == 0f) fit()
        else if (abs(scale - (ow - 24f) / sheet.w) < .005f) {
            scale = (w - 24f).coerceAtLeast(1f) / sheet.w
            tx = 12f
        } else {
            tx += (w - ow) * .5f
            ty += (h - oh) * .5f
        }
    }

    fun pagesChanged(ps: List<Sheet>, index: Int, dup: Pair<String, String>? = null) {
        require(ps.isNotEmpty())
        if (pen >= 0) finish(true)
        db.changePages(book.id, ps, dup)
        pages = ps
        layers.clear()
        go(index)
    }

    fun add(duplicate: Boolean = false) {
        val p =
            if (duplicate) sheet.copy(id = uid()) else sheet.copy(id = uid(), pdf = "", index = 0)
        pagesChanged(
            pages.toMutableList().apply { add(page + 1, p) },
            page + 1,
            if (duplicate) sheet.id to p.id else null,
        )
    }

    fun reorder(delta: Int) {
        val to = page + delta
        if (to in pages.indices)
            pagesChanged(pages.toMutableList().apply { add(to, removeAt(page)) }, to)
    }

    private fun persist(id: String, e: Edit) {
        pending++
        db.edit(book.id, id, e) { err ->
            post {
                pending--
                if (err != null) {
                    errors.add(id to e)
                    failed = true
                    onFailure(err.message.orEmpty())
                }
            }
        }
    }

    fun retry() {
        val list = errors.toList()
        errors.clear()
        failed = false
        list.forEach { persist(it.first, it.second) }
    }

    fun applyEdit(e: Edit, remember: Boolean = true, i: Int = page) {
        if (erasing != null) finish(true)
        if (e.before.isEmpty() && e.after.isEmpty()) return
        val id = pages[i].id
        val list = content(i)
        val remove = e.before.map { it.id }.toSet()
        if (remove.isNotEmpty()) list.removeAll { it.id in remove }
        val lastExistingLayer = list.lastOrNull()?.layer ?: 0
        var lastLayer = maxOf(lastExistingLayer, e.before.maxOfOrNull { it.layer } ?: 0)
        val previous = e.before.associateBy { it.id }
        val ordered =
            e.after.map { mark ->
                if (mark.layer > 0) mark
                else mark.copy(layer = previous[mark.id]?.layer ?: ++lastLayer)
            }
        list.addAll(ordered)
        if (
            ordered.any { it.layer <= lastExistingLayer } ||
                (remove.isNotEmpty() && ordered.size > 1)
        )
            list.sortBy { it.layer }
        val change = Edit(e.before, ordered)
        if (remember) histories.getOrPut(id) { History() }.push(change)
        persist(id, change)
        prepareIndex(id, list)
        layers.remove(id)
        revision++
        invalidate()
    }

    fun insert(ms: List<Mark>) = applyEdit(Edit(emptyList(), ms))

    fun clearPage() {
        if (pen >= 0) finish(true)
        clearSelection()
        applyEdit(Edit(content(page).toList(), emptyList()))
    }

    fun history(redo: Boolean) {
        if (pen >= 0) finish(true)
        selected = emptySet()
        val h = histories[sheet.id] ?: return
        (if (redo) h.redo() else h.undo())?.let { applyEdit(it, false) }
    }

    fun selection() = content(page).filter { it.id in selected }

    fun transform(
        factor: Float = 1f,
        dx: Float = 0f,
        dy: Float = 0f,
        copy: Boolean = false,
        delete: Boolean = false,
    ) {
        val old = selection()
        val box = old.map { it.box }.reduceOrNull(Box::union) ?: return
        val new =
            if (delete) emptyList()
            else
                old.map {
                    it.move(dx, dy, factor, box.l, box.t).let { m ->
                        if (copy) m.copy(id = uid(), layer = 0) else m
                    }
                }
        applyEdit(Edit(if (copy) emptyList() else old, new))
        selected = new.map { it.id }.toSet()
    }

    fun restyle(color: Int? = null, width: Float? = null) {
        val old =
            selection().filter { it.tool != Tool.IMAGE && (width == null || it.tool != Tool.TEXT) }
        val new =
            old.map {
                it.copy(
                    color =
                        color?.let { rgb -> (it.color and -0x1000000) or (rgb and 0xffffff) }
                            ?: it.color,
                    width = width ?: it.width,
                )
            }
        applyEdit(Edit(old, new))
    }

    fun paste(marks: List<Mark>, at: Point = center()) {
        val box = marks.map(Mark::box).reduceOrNull(Box::union) ?: return
        val x = if (free) at.x else at.x.coerceIn(0f, (sheet.w - (box.r - box.l)).coerceAtLeast(0f))
        val y = if (free) at.y else at.y.coerceIn(0f, (sheet.h - (box.b - box.t)).coerceAtLeast(0f))
        val pasted = marks.map { it.move(x - box.l, y - box.t).copy(id = uid(), layer = 0) }
        applyEdit(Edit(emptyList(), pasted))
        selected = pasted.map { it.id }.toSet()
    }

    private fun insertSpace(from: Point, to: Point) {
        val old = content(active).filter { it.box.t >= from.y }
        val furthest = old.maxOfOrNull { it.box.b } ?: return
        val limit = if (free) Float.POSITIVE_INFINITY else (sheet.h - furthest).coerceAtLeast(0f)
        val shift = (to.y - from.y).coerceIn(0f, limit)
        if (shift > 0f) applyEdit(Edit(old, old.map { it.move(0f, shift) }), i = active)
    }

    fun clearSelection() {
        selected = emptySet()
        invalidate()
    }

    private fun visible(): IntRange {
        if (!flow) return page..page
        var lo = anchor
        var hi = anchor
        var top = ty
        var bottom = ty + pages[anchor].h * scale
        while (lo > 0 && top > 0) {
            lo--
            top -= (pages[lo].h + spacing) * scale
        }
        while (hi < pages.lastIndex && bottom < height) {
            hi++
            bottom += (pages[hi].h + spacing) * scale
        }
        return lo..hi
    }

    private fun updateAnchor() {
        if (!flow || pen != -1) {
            if (!flow && !free) ty = ty.coerceIn(height * .20f - sheet.h * scale, height * .8f)
            return
        }
        val at = height * .4f
        var next = anchor
        var t = ty
        while (next > 0 && t > at) {
            next--
            t -= (pages[next].h + spacing) * scale
        }
        while (next < pages.lastIndex && t + (pages[next].h + spacing) * scale < at) {
            t += (pages[next].h + spacing) * scale
            next++
        }
        if (next != anchor) {
            page = next
            anchor = next
            ty = t
            clearSelection()
        }
        if (
            next == pages.lastIndex &&
                t + sheet.h * scale < height * .78f &&
                content(next).isNotEmpty()
        ) {
            val p = sheet.copy(id = uid(), pdf = "", index = 0)
            db.changePages(book.id, pages + p)
            pages = pages + p
        }
        if (anchor == 0) ty = min(ty, height * .55f)
        if (anchor == pages.lastIndex) ty = max(ty, height * .25f - sheet.h * scale)
    }

    override fun onDraw(c: Canvas) {
        val saved = c.save()
        try {
            c.clipRect(0, 0, width, height)
            val drawing = c.save()
            try {
                if (zoomWindow) c.clipRect(0, writingTop, width, height)
                drawBoard(c)
            } finally {
                c.restoreToCount(drawing)
            }
            if (zoomWindow && scale > 0f) drawOverview(c)
        } finally {
            c.restoreToCount(saved)
        }
    }

    private fun drawBoard(c: Canvas) {
        c.drawColor(
            if (night) 0xff101518.toInt() else if (cream) 0xffe9e8df.toInt() else 0xffe7ecf6.toInt()
        )
        if (scale <= 0f) return
        val visible = visible()
        val ids = visible.map { pages[it].id }.toSet()
        if (cache.size > ids.size + 3 && pending == 0 && !failed) cache.keys.retainAll(ids)
        val indexIterator = pageIndices.iterator()
        while (indexIterator.hasNext()) {
            val entry = indexIterator.next()
            if (entry.key !in cache) {
                entry.value.cancel(false)
                indexIterator.remove()
            }
        }
        layers.keys.retainAll(ids)
        for (i in visible) {
            val p = pages[i]
            c.save()
            c.translate(tx, ty + y(i) * scale)
            c.scale(scale, scale)
            if (!free) c.clipRect(0, 0, p.w, p.h)
            val ms = content(i)
            val pass = erasing?.takeIf { active == i }
            fun render(canvas: Canvas) {
                renderer.background(canvas, p, night, cream, free)
                val clip = canvas.clipBounds
                val area =
                    Box(
                        clip.left.toFloat(),
                        clip.top.toFloat(),
                        clip.right.toFloat(),
                        clip.bottom.toFloat(),
                    )
                if (pass == null) {
                    for (m in ms) if (m.box.meets(area))
                        renderer.mark(canvas, renderer.contrast(m, p, night))
                } else drawErasingRange(canvas, p, pass, 0, pass.size, area)
            }
            try {
                if (c.isHardwareAccelerated && !free) drawLayers(c, p, ms, pass) else render(c)
            } catch (ex: Exception) {
                onFailure(ex.message.orEmpty())
            }
            outline.strokeWidth = 2f / scale
            pdfHit
                ?.takeIf { it.sheetId == p.id }
                ?.rectangles
                ?.forEach { c.drawRect(it.l, it.t, it.r, it.b, outline) }
            if (i == page && selected.isNotEmpty()) {
                val box = selection().map { it.box }.reduceOrNull(Box::union)?.expand(6f)
                if (box != null) {
                    val dx = if (dragging) trace.last().x - trace.first().x else 0f
                    val dy = if (dragging) trace.last().y - trace.first().y else 0f
                    c.drawRect(box.l + dx, box.t + dy, box.r + dx, box.b + dy, outline)
                }
            }
            if (i == active)
                eraserTip?.let { c.drawCircle(it.x, it.y, current.eraserRadius, outline) }
            if (i == page && pen < 0)
                hoverTip?.let {
                    val radius =
                        if (brush.tool == Tool.ERASER) brush.eraserRadius
                        else max(2f / scale, brush.width / 2f)
                    c.drawCircle(it.x, it.y, radius, outline)
                }
            laser
                ?.takeIf { p.id == it.page }
                ?.let {
                    val elapsed = SystemClock.uptimeMillis() - it.ended
                    if (elapsed >= LASER_MS) laser = null
                    else {
                        val alpha =
                            ((it.mark.color ushr 24) * (1f - elapsed / LASER_MS.toFloat())).toInt()
                        renderer.mark(
                            c,
                            it.mark.copy(color = (it.mark.color and 0xffffff) or (alpha shl 24)),
                        )
                        postInvalidateOnAnimation()
                    }
                }
            if (i == active && trace.isNotEmpty() && !dragging) {
                when (current.tool) {
                    Tool.LASSO -> {
                        if (rectangularLasso) {
                            val box = bounds(listOf(trace.first(), trace.last()))
                            c.drawRect(box.l, box.t, box.r, box.b, outline)
                        } else
                            for (j in 1 until trace.size) {
                                val a = trace[j - 1]
                                val b = trace[j]
                                c.drawLine(a.x, a.y, b.x, b.y, outline)
                            }
                    }
                    Tool.SPACE -> {
                        val clip = c.clipBounds
                        val a = trace.first().y
                        val b = trace.last().y.coerceAtLeast(a)
                        c.drawRect(clip.left.toFloat(), a, clip.right.toFloat(), b, outline)
                    }
                    Tool.ERASER,
                    Tool.TEXT,
                    Tool.IMAGE,
                    Tool.MOVE -> Unit
                    Tool.DASH ->
                        renderer.dashes(
                            c,
                            trace.first(),
                            trace.last(),
                            current.width,
                            current.color,
                        )
                    Tool.LASER -> renderer.mark(c, live())
                    else -> renderer.mark(c, renderer.contrast(live(), p, night))
                }
            }
            c.restore()
        }
    }

    private fun live(snapshot: Boolean = false) =
        Mark(
            snappedShape?.tool ?: if (current.tool == Tool.LASER) Tool.PEN else current.tool,
            snappedShape?.let { listOf(it.a, it.b) }
                ?: if (current.tool in Tool.LINE..Tool.OVAL || current.tool == Tool.DASH)
                    listOf(trace.first(), trace.last())
                else if (snapshot) trace.toList() else trace,
            current.color,
            current.width,
            id = "preview",
        )

    private fun drawLayers(c: Canvas, p: Sheet, marks: List<Mark>, pass: ErasePass?) {
        val display = layers.getOrPut(p.id) { InkLayers(p, renderer, night, cream) }
        if (pass != null) {
            eraseDirty.forEach(display::dirty)
            eraseDirty.clear()
        }
        display.draw(c, marks, pass)
    }

    private fun drawErasingRange(
        c: Canvas,
        page: Sheet,
        pass: ErasePass,
        from: Int,
        to: Int,
        clip: Box? = null,
    ) {
        fun draw(mark: Mark) {
            if (clip == null || mark.box.meets(clip))
                renderer.mark(c, renderer.contrast(mark, page, night))
        }
        for (i in from until to) {
            val pieces = pass.preview(i)
            if (pieces == null) draw(pass.original(i)) else pieces.forEach(::draw)
        }
    }

    private fun finish(cancel: Boolean) {
        val pass = erasing
        erasing = null
        eraserTip = null
        eraseDirty.clear()
        if (pass != null) pages.getOrNull(active)?.id?.let { layers[it]?.endGesture() }
        if (pass != null && !cancel) {
            applyEdit(pass.edit(), i = active)
            if (current.returnAfterErase) restoreBrush()
        }
        if (!cancel && trace.isNotEmpty() && active in pages.indices) {
            val a = trace.first()
            val b = trace.last()
            when {
                dragging -> transform(dx = b.x - a.x, dy = b.y - a.y)
                current.tool == Tool.LASSO -> {
                    val polygon = if (rectangularLasso) rectangle(a, b) else trace
                    val area = bounds(polygon)
                    selected =
                        content(active)
                            .filter {
                                markFilter.accepts(it) && it.intersectsSelection(polygon, area)
                            }
                            .map { it.id }
                            .toSet()
                }
                current.tool == Tool.SPACE -> insertSpace(a, b)
                current.tool == Tool.TEXT ->
                    onText(
                        a,
                        content(active).lastOrNull { it.tool == Tool.TEXT && it.box.includes(a) },
                    )
                current.tool == Tool.IMAGE -> onImage(a)
                current.tool == Tool.LASER ->
                    laser = LaserTrace(sheet.id, live(true), SystemClock.uptimeMillis())
                current.tool == Tool.DASH ->
                    applyEdit(
                        Edit(emptyList(), dashedLine(a, b, current.width, current.color)),
                        i = active,
                    )
                current.tool != Tool.MOVE ->
                    applyEdit(Edit(emptyList(), listOf(live(true).copy(id = uid()))), i = active)
            }
        }
        val last = trace.lastOrNull()
        val advance =
            !cancel &&
                zoomWindow &&
                advanceWindow &&
                last != null &&
                !dragging &&
                current.tool in Tool.PEN..Tool.MARKER &&
                last.x >= windowOrigin.x + width / scale * .86f
        if (advance) {
            val next = windowOrigin.x + width / scale * .7f
            if (last!!.x >= sheet.w - width / scale * .14f) nextWritingLine()
            else setWindowOrigin(Point(next, windowOrigin.y))
        }
        removeCallbacks(shapeTimer)
        snappedShape = null
        holdAnchor = null
        pen = -1
        fingerInk = false
        active = -1
        trace.clear()
        dragging = false
        invalidate()
    }

    private fun sample(e: MotionEvent, index: Int, h: Int, final: Boolean = false) {
        fun axis(n: Int) =
            if (h < 0) e.getAxisValue(n, index) else e.getHistoricalAxisValue(n, index, h)
        val raw = pos(axis(MotionEvent.AXIS_X), axis(MotionEvent.AXIS_Y), active)
        if (current.tool == Tool.ERASER) {
            val last = eraserTip
            if (last == null || raw.dist(last) > 0f)
                erasing?.advance(last ?: raw, raw, current.eraserRadius) { eraseDirty.add(it) }
            eraserTip = raw
            return
        }
        val reportedPressure = axis(MotionEvent.AXIS_PRESSURE)
        val tilt =
            if (capabilities.tilt) axis(MotionEvent.AXIS_TILT).takeIf { it.isFinite() } ?: 0f
            else 0f
        val orientation =
            if (capabilities.orientation)
                axis(MotionEvent.AXIS_ORIENTATION).takeIf { it.isFinite() }
            else null
        val pressure =
            if (capabilities.pressure && reportedPressure.isFinite()) reportedPressure else .68f
        val t = if (h < 0) e.eventTime else e.getHistoricalEventTime(h)
        if (snapShapes && current.tool == Tool.PEN && !dragging) {
            val anchor = holdAnchor
            if (
                anchor == null || raw.dist(anchor) * scale > 5f * resources.displayMetrics.density
            ) {
                snappedShape = null
                holdAnchor = raw
                removeCallbacks(shapeTimer)
                if (!final) postDelayed(shapeTimer, 480L)
            }
        }
        val lastRaw = previousRaw
        val delta = lastRaw?.dist(raw) ?: 0f
        val heading =
            if (lastRaw != null && delta > .001f) atan2(raw.y - lastRaw.y, raw.x - lastRaw.x)
            else null
        // Some drivers report zero on lift. Use the last contact width when finishing.
        val widthFactor =
            if (final && pressure <= 0f && lastRaw != null) lastRaw.pressure
            else current.thickness(pressure, tilt, orientation, heading) / current.width
        val point =
            raw.copy(
                pressure = widthFactor,
                tilt = tilt,
                time = (t - startTime).toInt().coerceAtLeast(0),
            )
        val filtered =
            if (current.tool in Tool.PEN..Tool.PENCIL) inkFilter.sample(point, current.ink, final)
            else point
        val prev = trace.lastOrNull()
        if (prev == null || (prev.dist(filtered) >= .045f || (final && prev.dist(filtered) > 0f))) {
            if (trace.size < 85000) trace.add(filtered)
        }
        previousRaw = point
        if (h < 0 && diagnostics) {
            val pr = if (capabilities.pressure) "%.3f".format(pressure) else "—"
            val angle = if (capabilities.tilt) "%.2f".format(tilt) else "—"
            val direction = orientation?.let { "%.2f".format(it) } ?: "—"
            diagnosis = "P $pr   ∠ $angle   ↻ $direction   B ${e.buttonState}"
        }
    }

    private fun penCapabilities(e: MotionEvent): PenCapabilities {
        val device = e.device
        fun hasAxis(axis: Int) =
            device?.getMotionRange(axis, e.source)?.let { it.range > 0f } == true
        return PenCapabilities(
            pressure = device == null || hasAxis(MotionEvent.AXIS_PRESSURE),
            tilt = hasAxis(MotionEvent.AXIS_TILT),
            orientation = hasAxis(MotionEvent.AXIS_ORIENTATION),
        )
    }

    private fun buttonEvent(e: MotionEvent) {
        val pressed = e.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
        if (pressed && !button && e.eventTime - lastSwitch > 150) {
            onSwitch()
            lastSwitch = e.eventTime
        }
        button = pressed
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        buttonEvent(e)
        diagnosis = "B " + e.buttonState + " · " + e.actionMasked
        return super.onGenericMotionEvent(e)
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_STYLUS) || scale <= 0f) return super.onHoverEvent(e)
        hoverTip = if (e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else pos(e.x, e.y)
        invalidate()
        return true
    }

    override fun onDetachedFromWindow() {
        finish(true)
        laser = null
        hoverTip = null
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (scale <= 0f) return false
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            finish(true)
            lastFingers = emptyMap()
            historyGesture.reset()
            overviewPointer = -1
            return true
        }
        parent?.requestDisallowInterceptTouchEvent(true)
        val ai = e.actionIndex
        val kind = e.getToolType(ai)
        val isUp = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
        val isDown = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
        buttonEvent(e)
        if (zoomWindow && pen < 0 && isDown && e.getY(ai) < writingTop) {
            overviewPointer = e.getPointerId(ai)
            placeWritingWindow(e.getX(ai), e.getY(ai))
            return true
        }
        if (overviewPointer >= 0) {
            val overview = e.findPointerIndex(overviewPointer)
            if (overview >= 0) placeWritingWindow(e.getX(overview), e.getY(overview))
            if (isUp && e.getPointerId(ai) == overviewPointer) overviewPointer = -1
            return true
        }
        val stylus =
            kind == MotionEvent.TOOL_TYPE_STYLUS ||
                kind == MotionEvent.TOOL_TYPE_ERASER ||
                kind == MotionEvent.TOOL_TYPE_MOUSE
        if (isDown && fingerInk && e.pointerCount > 1) finish(true)
        val useFinger =
            !navigation.stylusOnly &&
                action == MotionEvent.ACTION_DOWN &&
                kind == MotionEvent.TOOL_TYPE_FINGER &&
                e.getTouchMajor(ai) < 34f * resources.displayMetrics.density
        if (isDown && pen < 0 && (stylus || useFinger)) {
            active =
                visible().firstOrNull { i ->
                    val a = pos(e.getX(ai), e.getY(ai), i)
                    free || (a.y in 0f..pages[i].h.toFloat() && a.x in 0f..pages[i].w.toFloat())
                } ?: -1
            if (active >= 0) {
                if (page != active) {
                    clearSelection()
                    page = active
                }
                current =
                    if (kind == MotionEvent.TOOL_TYPE_ERASER)
                        brush.takeIf { it.tool == Tool.ERASER } ?: hardwareEraser
                    else brush
                pen = e.getPointerId(ai)
                fingerInk = useFinger
                startTime = e.eventTime
                inkFilter.reset()
                previousRaw = null
                capabilities = penCapabilities(e)
                hoverTip = null
                if (current.tool == Tool.ERASER) {
                    val marks = content(active)
                    val candidate = pageIndices[sheet.id]
                    erasing =
                        ErasePass(marks, current.eraseMode, selected) {
                            if (candidate?.isDone == true)
                                runCatching { candidate.get() }.getOrNull()
                            else null
                        }
                }
                sample(e, ai, -1)
                dragging =
                    trace.isNotEmpty() &&
                        (current.tool == Tool.LASSO || current.tool == Tool.MOVE) &&
                        selection()
                            .map { it.box }
                            .reduceOrNull(Box::union)
                            ?.expand(10f)
                            ?.includes(trace.first()) == true
                if (!dragging) selected = emptySet()
            }
        }
        val penIndex = if (pen >= 0) e.findPointerIndex(pen) else -1
        if (!isDown && penIndex >= 0 && (current.tool != Tool.MOVE || dragging))
            for (h in 0 until e.historySize) sample(e, penIndex, h)

        val fingers = mutableMapOf<Int, Point>()
        var fingerCount = 0
        var hasPenContact = false
        for (i in 0 until e.pointerCount) {
            val id = e.getPointerId(i)
            val type = e.getToolType(i)
            if (type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER)
                hasPenContact = true
            if (
                type == MotionEvent.TOOL_TYPE_FINGER &&
                    e.getTouchMajor(i) < resources.displayMetrics.density * 34f
            ) {
                fingerCount++
                if (id != pen && (!isUp || i != ai)) fingers[id] = Point(e.getX(i), e.getY(i))
            } else if (id == pen && current.tool == Tool.MOVE && !dragging && (!isUp || i != ai)) {
                fingers[id] = Point(e.getX(i), e.getY(i))
            }
        }
        val minFingers =
            if (navigation.twoFingerPan || (navigation.protectPalm && hasPenContact)) 2 else 1
        val panningWithPen = pen >= 0 && current.tool == Tool.MOVE && !dragging
        if (
            navigation.historyGestures &&
                pen < 0 &&
                !hasPenContact &&
                kind == MotionEvent.TOOL_TYPE_FINGER
        ) {
            val taps =
                if (e.flags and MotionEvent.FLAG_CANCELED != 0) {
                    historyGesture.reset()
                    0
                } else
                    historyGesture.update(
                        e.eventTime,
                        fingers,
                        action == MotionEvent.ACTION_DOWN,
                        action == MotionEvent.ACTION_UP,
                    )
            if (taps in 2..3) history(taps == 3)
        } else if (hasPenContact || fingerCount == 0) historyGesture.reset()

        if (
            action == MotionEvent.ACTION_MOVE &&
                erasing == null &&
                !zoomWindow &&
                (panningWithPen || fingers.size in minFingers..2) &&
                fingers.isNotEmpty() &&
                fingers.keys == lastFingers.keys
        ) {
            val now = fingers.values.toList()
            val old = fingers.keys.map { lastFingers.getValue(it) }
            val a = if (old.size > 1) old[0].mix(old[1], .5f) else old[0]
            val b =
                if (navigation.lockPan) a else if (now.size > 1) now[0].mix(now[1], .5f) else now[0]
            val ratio =
                if (!navigation.lockScale && now.size > 1)
                    now[0].dist(now[1]) / old[0].dist(old[1]).coerceAtLeast(1f)
                else 1f
            val z =
                (scale * ratio).coerceIn((width / sheet.w.toFloat() * .32f).coerceIn(.08f, 1f), 12f)
            tx = b.x - (a.x - tx) * z / scale
            ty = b.y - (a.y - ty) * z / scale
            if (!free)
                tx = tx.coerceIn(-sheet.w * z + min(width * .2f, sheet.w * z * .5f), width * .8f)
            scale = z
            if (!navigation.lockPan) updateAnchor()
        }
        lastFingers = fingers
        if (penIndex >= 0 && (!isDown || e.getPointerId(ai) != pen)) {
            val ended = isUp && e.getPointerId(ai) == pen
            val cancelled = ended && e.flags and MotionEvent.FLAG_CANCELED != 0
            if (!cancelled && (current.tool != Tool.MOVE || dragging))
                sample(e, penIndex, -1, ended)
            if (ended) finish(cancelled)
        }
        postInvalidateOnAnimation()
        return true
    }

    var hardwareEraser = Brush(tool = Tool.ERASER, width = 36f)

    private companion object {
        const val LASER_MS = 1150L
        val geometryWorker =
            ScheduledThreadPoolExecutor(1) { task ->
                    Thread(task, "Lemmio spatial index").apply { isDaemon = true }
                }
                .apply { removeOnCancelPolicy = true }
    }
}
