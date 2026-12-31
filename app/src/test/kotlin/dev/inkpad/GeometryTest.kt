package dev.inkpad

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.*
import org.junit.Test

class GeometryTest {
    val a = Point(0f, 0f, .4f, .1f, 0)
    val b = Point(100f, 0f, .8f, .6f, 100)
    val line = Mark(Tool.LINE, listOf(a, b), 0, 2f)

    @Test
    fun exactCut() {
        val parts = Sweep(Point(50f, 0f), Point(50f, 0f), 9f).cut(line, EraseMode.PARTIAL)!!
        assertEquals(2, parts.size)
        assertEquals(40f, parts[0].pts.last().x, .001f)
        assertEquals(60f, parts[1].pts.first().x, .001f)
        assertEquals(60, parts[1].pts.first().time)
        assertEquals(1f, parts[1].pts.first().pressure, .001f)
    }

    @Test
    fun wholeAndMiss() {
        assertTrue(
            Sweep(Point(50f, 0f), Point(50f, 0f), 1f).cut(line, EraseMode.STROKE)!!.isEmpty()
        )
        assertNull(Sweep(Point(50f, 15f), Point(50f, 15f), 1f).cut(line, EraseMode.PARTIAL))
    }

    @Test
    fun pressureAndTilt() {
        val p = Brush(Tool.PENCIL)
        assertTrue(p.thickness(.5f, 0f) > p.thickness(.1f, 0f))
        assertTrue(p.thickness(.5f, .9f) > p.thickness(.5f, 0f))
        assertEquals(3f, Brush(Tool.MARKER).thickness(.1f, 0f), 0f)
    }

    @Test
    fun selectionAndResize() {
        val lasso = listOf(Point(-5f, -5f), Point(5f, -5f), Point(5f, 5f), Point(-5f, 5f))
        assertTrue(line.inLasso(lasso))
        val moved = line.move(11f, 20f, 2f)
        assertFalse(moved.inLasso(lasso))
        assertEquals(211f, moved.pts.last().x, 0f)
        assertEquals(4f, moved.width, 0f)
    }

    @Test
    fun redoBranch() {
        val h = History()
        val edit = Edit(emptyList(), listOf(line))
        h.push(edit)
        assertEquals(listOf(line), h.undo()!!.before)
        assertEquals(edit, h.redo())
        h.undo()
        h.push(edit)
        assertNull(h.redo())
    }

    @Test
    fun longStrokeRoundTrip() {
        val pts = List(80000) { Point(it.toFloat(), it / 10f, .5f, .3f, it) }
        val bytes = Vectors.pack(pts)
        assertEquals(pts, Vectors.read(bytes))
        assertTrue(runCatching { Vectors.read(bytes.copyOf(37)) }.isFailure)
    }

    @Test
    fun lectureDuration() {
        val file = File.createTempFile("lecture", ".wav")
        try {
            RandomAccessFile(file, "rw").use { f ->
                f.setLength(44L + 100 * 60 * 32000)
                wavHeader(f)
                f.seek(40)
                assertEquals(192000000, Integer.reverseBytes(f.readInt()))
            }
        } finally {
            file.delete()
        }
    }
}
