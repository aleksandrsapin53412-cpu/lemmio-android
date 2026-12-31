package dev.inkpad

import android.graphics.Canvas
import android.graphics.RenderNode
import kotlin.math.min

/** Reuses the paper and committed ink during a gesture. Only touched batches get a preview. */
internal class InkLayers(
    private val sheet: Sheet,
    private val renderer: Drawing,
    private val dark: Boolean,
    private val cream: Boolean,
) {
    private var paper: RenderNode? = null
    private val ink = mutableMapOf<Int, RenderNode>()
    private val preview = mutableMapOf<Int, RenderNode>()
    private val changed = mutableSetOf<Int>()

    fun dirty(index: Int) {
        val batch = index / BATCH_SIZE
        changed.add(batch)
        preview.remove(batch)
    }

    fun endGesture() {
        changed.clear()
        preview.clear()
    }

    fun draw(canvas: Canvas, marks: List<Mark>, erasing: ErasePass?) {
        val background =
            paper?.takeIf(RenderNode::hasDisplayList)
                ?: record("paper") { renderer.background(it, sheet, dark, cream) }
                    .also { paper = it }
        canvas.drawRenderNode(background)
        for (from in marks.indices step BATCH_SIZE) {
            val batch = from / BATCH_SIZE
            val staged = erasing != null && batch in changed
            val cache = if (staged) preview else ink
            val layer =
                cache[batch]?.takeIf(RenderNode::hasDisplayList)
                    ?: record("ink-$batch") {
                            for (index in from until min(from + BATCH_SIZE, marks.size)) {
                                val pieces = if (staged) erasing?.preview(index) else null
                                if (pieces == null) paint(it, marks[index])
                                else pieces.forEach { piece -> paint(it, piece) }
                            }
                        }
                        .also { cache[batch] = it }
            canvas.drawRenderNode(layer)
        }
    }

    private fun paint(canvas: Canvas, mark: Mark) {
        renderer.mark(canvas, renderer.contrast(mark, sheet, dark))
    }

    private fun record(label: String, draw: (Canvas) -> Unit): RenderNode =
        RenderNode(sheet.id + "-" + label).apply {
            setPosition(0, 0, sheet.w, sheet.h)
            val canvas = beginRecording()
            try {
                draw(canvas)
            } finally {
                endRecording()
            }
        }

    private companion object {
        const val BATCH_SIZE = 96
    }
}
