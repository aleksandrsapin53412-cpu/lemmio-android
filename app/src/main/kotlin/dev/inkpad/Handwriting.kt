package dev.inkpad

import android.graphics.*
import android.util.Base64
import java.io.File
import org.json.JSONArray

class Handwriting(private val board: Board) {
    private val samples = File(board.context.filesDir, "samples").apply { mkdirs() }

    fun learn(letter: String) {
        val marks = board.selection().filter { it.tool == Tool.PEN || it.tool == Tool.PENCIL }
        require(letter.length == 1 && marks.isNotEmpty())
        val a = JSONArray()
        marks.forEach { a.put(Base64.encodeToString(Vectors.pack(it.pts), Base64.NO_WRAP)) }
        samples.resolve(letter.first().code.toString()).writeText(a.toString())
    }

    private fun example(c: Char, x: Float, y: Float, size: Float, color: Int): List<Mark>? {
        val f = samples.resolve(c.code.toString())
        if (!f.isFile) return null
        val a = JSONArray(f.readText())
        val lines =
            List(a.length()) { Vectors.read(Base64.decode(a.getString(it), Base64.NO_WRAP)) }
        val box = bounds(lines.flatten())
        val scale = size / (box.b - box.t).coerceAtLeast(1f)
        return lines.map { line ->
            Mark(
                Tool.PEN,
                line.map {
                    it.copy(x = x + (it.x - box.l) * scale, y = y + (it.y - box.b) * scale)
                },
                color,
                size * .06f,
            )
        }
    }

    // Paths are glyph outlines. A personalized trajectory exists only for a trained character.
    private fun outline(text: String, x: Float, y: Float, paint: Paint): List<Mark> {
        val path = Path()
        paint.getTextPath(text, 0, text.length, x, y, path)
        val measure = PathMeasure(path, false)
        val result = mutableListOf<Mark>()
        val xy = FloatArray(2)
        do {
            val length = measure.length
            if (length <= 0f) continue
            val n = (length / .85f).toInt().coerceIn(3, 10000)
            val points =
                List(n + 1) { i ->
                    measure.getPosTan(i * length / n, xy, null)
                    Point(xy[0], xy[1])
                }
            result += Mark(Tool.PEN, points, paint.color, paint.textSize * .034f)
        } while (measure.nextContour())
        return result
    }

    fun insert(text: String, at: Point, size: Float, font: String, mode: Int, old: Mark? = null) {
        val paint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = board.renderer.font(font)
                textSize = size
                color = board.brush.color
            }
        val free = board.book.layout == Layout.FREE
        val left = if (free) at.x else at.x.coerceIn(16f, (board.sheet.w - 120f).coerceAtLeast(16f))
        val right = if (free) left + 920f else board.sheet.w - 20f
        val paragraphs = text.split('\n')
        val lines = mutableListOf<String>()
        for (p in paragraphs) {
            var start = 0
            if (p.isEmpty()) lines += ""
            while (start < p.length) {
                val n =
                    paint.breakText(p, start, p.length, true, right - left, null).coerceAtLeast(1)
                val split = p.lastIndexOf(' ', start + n - 1)
                val end =
                    if (start + n < p.length && split > start) split + 1
                    else minOf(start + n, p.length)
                lines += p.substring(start, end)
                start = end
            }
        }
        var y = at.y
        val step = size * 1.32f
        var i = board.page
        val chunks = mutableListOf<List<Mark>>()
        var marks = mutableListOf<Mark>()
        for (line in lines) {
            if (y + step > board.sheet.h && !free) {
                chunks += marks
                marks = mutableListOf()
                y = 24f
            }
            if (line.isNotEmpty())
                when (mode) {
                    0 ->
                        marks +=
                            Mark(
                                Tool.TEXT,
                                listOf(
                                    Point(left, y),
                                    Point(left + paint.measureText(line), y + step),
                                ),
                                paint.color,
                                size,
                                line,
                                font,
                            )
                    1 -> marks += outline(line, left, y + size, paint)
                    else -> {
                        var x = left
                        for (c in line) {
                            val sample = example(c, x, y + size, size, paint.color)
                            if (sample != null) {
                                marks += sample
                                x = sample.maxOf { it.box.r } + size * .12f
                            } else {
                                marks += outline(c.toString(), x, y + size, paint)
                                x += paint.measureText(c.toString())
                            }
                        }
                    }
                }
            y += step
        }
        chunks += marks
        if (chunks.size > 1) {
            val extra = List(chunks.size - 1) { board.sheet.copy(id = uid(), pdf = "", index = 0) }
            board.pagesChanged(board.pages.toMutableList().apply { addAll(i + 1, extra) }, i)
        }
        for ((index, part) in chunks.withIndex()) {
            board.applyEdit(
                Edit(if (index == 0 && old != null) listOf(old) else emptyList(), part),
                i = i++,
            )
        }
    }
}
