package dev.inkpad

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.*

@Composable
internal fun MainActivity.MathDialog(board: Board) {
    var expressions by remember { mutableStateOf("") }
    var viewport by remember { mutableStateOf(PlotViewport()) }
    val lines = expressions.lines().filter { it.isNotBlank() }
    val entered =
        remember(expressions) { lines.take(4).map { runCatching { compileFunction(it) } } }
    val valid = entered.isNotEmpty() && entered.none { it.isFailure } && lines.size <= 4
    val palette =
        listOf(0xff3567ea.toInt(), 0xffd94a3d.toInt(), 0xff0d886b.toInt(), 0xff9465bf.toInt())
    Modal(tr("Графики функций", "Function plots")) {
        Text(
            tr(
                "До четырёх функций от x, по одной на строку. Например sin(x), x^2 или 1/x.",
                "Enter up to four functions of x, one per line. Examples include sin(x), x^2 and 1/x.",
            )
        )
        Field(expressions, "f(x)", lines = 4) { expressions = it.take(1030) }
        if (lines.isNotEmpty() && !valid)
            Text(
                tr(
                    "Проверьте формулы. Для умножения используйте *.",
                    "Check the expressions. Use * for multiplication.",
                )
            )
        Canvas(
            Modifier.fillMaxWidth().height(200.dp).background(desk).clipToBounds().pointerInput(
                Unit
            ) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val pixelWidth = size.width.coerceAtLeast(1)
                    val before = viewport.span / pixelWidth
                    val span = (viewport.span / zoom).coerceIn(.001, 100_000.0)
                    val after = span / pixelWidth
                    val dx = (centroid.x - size.width / 2f) * (before - after) - pan.x * after
                    val dy = -(centroid.y - size.height / 2f) * (before - after) + pan.y * after
                    viewport =
                        PlotViewport(
                            (viewport.x + dx).coerceIn(-1e6, 1e6),
                            (viewport.y + dy).coerceIn(-1e6, 1e6),
                            span,
                        )
                }
            }
        ) {
            val (x, y) = viewport.axes(size.width, size.height)
            if (x in 0f..size.width) drawLine(ink.copy(.5f), Offset(x, 0f), Offset(x, size.height))
            if (y in 0f..size.height) drawLine(ink.copy(.5f), Offset(0f, y), Offset(size.width, y))
            entered.forEachIndexed { index, result ->
                result.getOrNull()?.let { fn ->
                    for (part in viewport.traces(fn, size.width, size.height)) {
                        for (i in 1 until part.size) {
                            val a = part[i - 1]
                            val b = part[i]
                            drawLine(
                                Color(palette[index]),
                                Offset(a.x, a.y),
                                Offset(b.x, b.y),
                                1.7.dp.toPx(),
                            )
                        }
                    }
                }
            }
        }
        Text(tr("Ширина области по x ", "Visible x span ") + "%.3g".format(viewport.span))
        Strip {
            Chip(tr("Сбросить масштаб", "Reset view")) { viewport = PlotViewport() }
            if (valid)
                Chip(tr("Вставить графики", "Insert plots"), true) {
                    val w = min(680f, board.sheet.w * .84f)
                    val h = min(w * .6f, board.sheet.h * .65f)
                    val center = board.center()
                    val left =
                        if (board.book.layout == Layout.FREE) center.x
                        else center.x.coerceIn(4f, board.sheet.w - w - 4f)
                    val top =
                        if (board.book.layout == Layout.FREE) center.y
                        else center.y.coerceIn(4f, board.sheet.h - h - 4f)
                    val (x, y) = viewport.axes(w, h)
                    val marks = buildList {
                        if (x in 0f..w)
                            add(
                                Mark(
                                    Tool.ARROW,
                                    listOf(Point(left + x, top + h), Point(left + x, top)),
                                    ink.toArgbForMark(),
                                    1.8f,
                                )
                            )
                        if (y in 0f..h)
                            add(
                                Mark(
                                    Tool.ARROW,
                                    listOf(Point(left, top + y), Point(left + w, top + y)),
                                    ink.toArgbForMark(),
                                    1.8f,
                                )
                            )
                        entered.forEachIndexed { i, result ->
                            viewport.traces(result.getOrThrow(), w, h).forEach { run ->
                                clippedPlot(run, h).forEach { part ->
                                    add(
                                        Mark(
                                            Tool.PEN,
                                            part.map { it.copy(x = left + it.x, y = top + it.y) },
                                            palette[i],
                                            2.5f,
                                        )
                                    )
                                }
                            }
                        }
                    }
                    if (marks.isNotEmpty()) {
                        board.insert(marks)
                        dialog = ""
                    }
                }
        }
    }
}

private fun Color.toArgbForMark() =
    (255 shl 24) or
        ((red * 255).toInt() shl 16) or
        ((green * 255).toInt() shl 8) or
        (blue * 255).toInt()

internal fun clippedPlot(points: List<Point>, height: Float): List<List<Point>> = buildList {
    var piece = mutableListOf<Point>()
    fun finish() {
        if (piece.size >= 2) add(piece)
        piece = mutableListOf()
    }
    for (i in 1 until points.size) {
        val a = points[i - 1]
        val b = points[i]
        val dy = b.y - a.y
        if (max(a.y, b.y) < 0f || min(a.y, b.y) > height) {
            finish()
            continue
        }
        val lo =
            if (a.y in 0f..height) 0f else ((a.y.coerceIn(0f, height) - a.y) / dy).coerceIn(0f, 1f)
        val hi =
            if (b.y in 0f..height) 1f else ((b.y.coerceIn(0f, height) - a.y) / dy).coerceIn(0f, 1f)
        val start = a.mix(b, lo)
        val end = a.mix(b, hi)
        if (piece.lastOrNull() != start) piece.add(start)
        piece.add(end)
        if (hi < 1f) finish()
    }
    finish()
}
