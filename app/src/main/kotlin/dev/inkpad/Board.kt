package dev.inkpad

import android.content.Context
import android.graphics.*
import android.view.*
import androidx.compose.runtime.*
import kotlin.math.*

class Board(ctx: Context, val db: Store, var book: Book, start: Int) : View(ctx) {
    var pages by mutableStateOf(db.pages(book.id))
    var page by mutableIntStateOf(start.coerceIn(pages.indices))
    var brush by mutableStateOf(Brush())
    var selected by mutableStateOf(setOf<String>())
    var diagnostics = false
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
    private val layers = mutableMapOf<String, RenderNode>()
    private val histories = mutableMapOf<String, History>()
    private val errors = mutableListOf<Pair<String, Edit>>()
    private var scale = 0f
    private var tx = 0f
    private var ty = 0f
    private var pen = -1
    private var active = -1
    private var startTime = 0L
    private var current = Brush()
    private val trace = mutableListOf<Point>()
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
        get() = book.layout == Layout.FLOW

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
        return cache.getOrPut(id) { db.marks(id).toMutableList() }
    }

    private fun pos(x: Float, y: Float, i: Int = page) =
        Point((x - tx) / scale, (y - ty) / scale - y(i))

    fun center() = pos(width * .3f, height * .33f)

    fun fit() {
        if (pen >= 0) finish(true)
        anchor = page
        scale = (width - 24f).coerceAtLeast(1f) / sheet.w
        tx = 12f
        ty = 12f
        invalidate()
    }

    fun go(i: Int) {
        if (pen >= 0) finish(true)
        selected = emptySet()
        page = i.coerceIn(pages.indices)
        fit()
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
        if (ow == 0 || scale == 0f) fit()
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
        if (e.before.isEmpty() && e.after.isEmpty()) return
        val id = pages[i].id
        val list = content(i)
        val remove = e.before.map { it.id }.toSet()
        if (remove.isNotEmpty()) list.removeAll { it.id in remove }
        list.addAll(e.after)
        if (remember) histories.getOrPut(id) { History() }.push(e)
        persist(id, e)
        layers.remove(id)
        revision++
        invalidate()
    }

    fun insert(ms: List<Mark>) = applyEdit(Edit(emptyList(), ms))

    fun history(redo: Boolean) {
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
                        if (copy) m.copy(id = uid()) else m
                    }
                }
        applyEdit(Edit(if (copy) emptyList() else old, new))
        selected = new.map { it.id }.toSet()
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
            drawBoard(c)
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
        layers.keys.retainAll(ids)
        for (i in visible) {
            val p = pages[i]
            c.save()
            c.translate(tx, ty + y(i) * scale)
            c.scale(scale, scale)
            if (!free) c.clipRect(0, 0, p.w, p.h)
            val ms = content(i)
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
                for (m in ms) if (m.box.meets(area))
                    renderer.mark(canvas, renderer.contrast(m, p, night))
            }
            try {
                if (c.isHardwareAccelerated && !free) {
                    val layer =
                        layers.getOrPut(p.id) {
                            val n = RenderNode(p.id)
                            n.setPosition(0, 0, p.w, p.h)
                            val rc = n.beginRecording()
                            try {
                                render(rc)
                            } finally {
                                n.endRecording()
                            }
                            n
                        }
                    if (layer.hasDisplayList()) c.drawRenderNode(layer)
                    else {
                        layers.remove(p.id)
                        render(c)
                    }
                } else render(c)
            } catch (ex: Exception) {
                onFailure(ex.message.orEmpty())
            }
            outline.strokeWidth = 2f / scale
            if (i == page && selected.isNotEmpty()) {
                val box = selection().map { it.box }.reduceOrNull(Box::union)?.expand(6f)
                if (box != null) {
                    val dx = if (dragging) trace.last().x - trace.first().x else 0f
                    val dy = if (dragging) trace.last().y - trace.first().y else 0f
                    c.drawRect(box.l + dx, box.t + dy, box.r + dx, box.b + dy, outline)
                }
            }
            if (i == active && trace.isNotEmpty() && !dragging) {
                val q = trace.last()
                when (current.tool) {
                    Tool.ERASER -> c.drawCircle(q.x, q.y, current.width, outline)
                    Tool.LASSO ->
                        trace.zipWithNext().forEach { (a, b) ->
                            c.drawLine(a.x, a.y, b.x, b.y, outline)
                        }
                    Tool.TEXT,
                    Tool.IMAGE,
                    Tool.MOVE -> Unit
                    else -> renderer.mark(c, renderer.contrast(live(), p, night))
                }
            }
            c.restore()
        }
    }

    private fun live() =
        Mark(
            current.tool,
            if (current.tool in Tool.LINE..Tool.OVAL) listOf(trace.first(), trace.last())
            else trace.toList(),
            current.color,
            current.width,
            id = "preview",
        )

    private fun erase() {
        val before = mutableListOf<Mark>()
        val after = mutableListOf<Mark>()
        val area = bounds(trace).expand(current.width)
        val dots = mutableListOf(trace.first())
        trace.zipWithNext().forEach { (a, b) ->
            val count = ceil(a.dist(b) / current.width).toInt().coerceIn(1, 500)
            for (k in 1..count) dots += a.mix(b, k.toFloat() / count)
        }
        for (m in content(active)) {
            if (!area.meets(m.box)) continue
            var parts = listOf(m)
            for (q in dots) {
                if (parts.isEmpty()) break
                if (m.box.expand(current.width).includes(q))
                    parts = parts.flatMap { it.cut(q, current.width, current.whole) }
            }
            if (parts.firstOrNull() !== m) {
                before += m
                after += parts
            }
        }
        applyEdit(Edit(before, after), i = active)
    }

    private fun finish(cancel: Boolean) {
        if (!cancel && trace.isNotEmpty() && active in pages.indices) {
            val a = trace.first()
            val b = trace.last()
            when {
                dragging -> transform(dx = b.x - a.x, dy = b.y - a.y)
                current.tool == Tool.LASSO ->
                    selected = content(active).filter { it.inLasso(trace) }.map { it.id }.toSet()
                current.tool == Tool.ERASER -> erase()
                current.tool == Tool.TEXT ->
                    onText(
                        a,
                        content(active).lastOrNull { it.tool == Tool.TEXT && it.box.includes(a) },
                    )
                current.tool == Tool.IMAGE -> onImage(a)
                current.tool != Tool.MOVE ->
                    applyEdit(Edit(emptyList(), listOf(live().copy(id = uid()))), i = active)
            }
        }
        pen = -1
        active = -1
        trace.clear()
        dragging = false
        invalidate()
    }

    private fun sample(e: MotionEvent, index: Int, h: Int) {
        fun axis(n: Int) =
            if (h < 0) e.getAxisValue(n, index) else e.getHistoricalAxisValue(n, index, h)
        val raw = pos(axis(MotionEvent.AXIS_X), axis(MotionEvent.AXIS_Y), active)
        val pr = axis(MotionEvent.AXIS_PRESSURE)
        val tilt = axis(MotionEvent.AXIS_TILT)
        val t = if (h < 0) e.eventTime else e.getHistoricalEventTime(h)
        val p =
            raw.copy(
                pressure = current.thickness(pr, tilt) / current.width,
                tilt = tilt,
                time = (t - startTime).toInt(),
            )
        val prev = trace.lastOrNull()
        if (prev == null || (prev.dist(p) * scale > .32f && trace.size < 85000)) {
            trace +=
                if (prev != null && h >= 0 && current.tool in Tool.PEN..Tool.PENCIL)
                    prev.mix(p, .82f)
                else p
        }
        if (h < 0 && diagnostics)
            diagnosis = "P %.3f   ∠ %.2f   B %d".format(pr, tilt, e.buttonState)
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

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            finish(true)
            lastFingers = emptyMap()
            return true
        }
        parent?.requestDisallowInterceptTouchEvent(true)
        val ai = e.actionIndex
        val kind = e.getToolType(ai)
        val isUp = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP
        val isDown = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
        buttonEvent(e)
        val stylus =
            kind == MotionEvent.TOOL_TYPE_STYLUS ||
                kind == MotionEvent.TOOL_TYPE_ERASER ||
                kind == MotionEvent.TOOL_TYPE_MOUSE
        if (isDown && pen < 0 && stylus) {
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
                        brush.copy(tool = Tool.ERASER, width = 18f)
                    else brush
                pen = e.getPointerId(ai)
                startTime = e.eventTime
                sample(e, ai, -1)
                dragging =
                    selection()
                        .map { it.box }
                        .reduceOrNull(Box::union)
                        ?.expand(10f)
                        ?.includes(trace.first()) == true
                if (!dragging) selected = emptySet()
            }
        }
        val fingers = mutableMapOf<Int, Point>()
        for (i in 0 until e.pointerCount) {
            val id = e.getPointerId(i)
            if (isUp && i == ai) continue
            if (
                (e.getToolType(i) == MotionEvent.TOOL_TYPE_FINGER &&
                    e.getTouchMajor(i) < resources.displayMetrics.density * 34f) ||
                    (id == pen && current.tool == Tool.MOVE)
            )
                fingers[id] = Point(e.getX(i), e.getY(i))
        }
        if (
            action == MotionEvent.ACTION_MOVE &&
                fingers.isNotEmpty() &&
                fingers.keys == lastFingers.keys
        ) {
            val now = fingers.values.toList()
            val old = fingers.keys.map { lastFingers.getValue(it) }
            val a = if (old.size > 1) old[0].mix(old[1], .5f) else old[0]
            val b = if (now.size > 1) now[0].mix(now[1], .5f) else now[0]
            val ratio =
                if (now.size > 1) now[0].dist(now[1]) / old[0].dist(old[1]).coerceAtLeast(1f)
                else 1f
            val z =
                (scale * ratio).coerceIn((width / sheet.w.toFloat() * .32f).coerceIn(.08f, 1f), 12f)
            tx = b.x - (a.x - tx) * z / scale
            ty = b.y - (a.y - ty) * z / scale
            if (!free)
                tx = tx.coerceIn(-sheet.w * z + min(width * .2f, sheet.w * z * .5f), width * .8f)
            scale = z
            updateAnchor()
        }
        lastFingers = fingers
        if (pen >= 0 && !isDown) {
            val i = e.findPointerIndex(pen)
            if (i >= 0 && current.tool != Tool.MOVE) {
                if (action == MotionEvent.ACTION_MOVE)
                    for (h in 0 until e.historySize) sample(e, i, h)
                sample(e, i, -1)
            }
            if (isUp && e.getPointerId(ai) == pen) finish(e.flags and 0x20 != 0)
        }
        invalidate()
        return true
    }
}
