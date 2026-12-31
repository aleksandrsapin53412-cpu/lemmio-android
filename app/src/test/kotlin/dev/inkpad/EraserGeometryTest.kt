package dev.inkpad

import org.junit.Assert.*
import org.junit.Test

class EraserGeometryTest {
    private fun stroke(vararg points: Point, width: Float = 2f, tool: Tool = Tool.PEN) =
        Mark(tool, points.toList(), 0x802641a0.toInt(), width, layer = 9)

    @Test
    fun sparseFastDiagonalSweepDoesNotLeaveIslands() {
        val line = stroke(Point(0f, 0f), Point(15000f, 0f))
        val sweep = Sweep(Point(1f, 0f), Point(14999f, 0f), .5f)
        assertTrue(sweep.cut(line, EraseMode.PARTIAL)!!.isEmpty())
        val crossing = Sweep(Point(2901f, -14000f), Point(2901f, 14000f), 1f)
        val parts = crossing.cut(line, EraseMode.PARTIAL)!!
        assertEquals(2, parts.size)
        assertEquals(2899f, parts[0].pts.last().x, .001f)
        assertEquals(2903f, parts[1].pts.first().x, .001f)
    }

    @Test
    fun circleRectangleAndArrowUseRenderedOutlines() {
        for (tool in listOf(Tool.RECT, Tool.OVAL)) {
            val shape = stroke(Point(0f, 0f), Point(100f, 100f), tool = tool)
            val crossing = Sweep(Point(50f, -40f), Point(50f, 130f), 6f)
            val pieces = crossing.cut(shape, EraseMode.PARTIAL)!!
            assertEquals(2, pieces.size)
            assertTrue(pieces.all { it.pts.size >= 2 && it.width == shape.width })
            assertTrue(pieces.flatMap { it.pts }.all { kotlin.math.abs(it.x - 50f) >= 6.99f })
            assertTrue(crossing.cut(shape, EraseMode.SHAPE)!!.isEmpty())
            assertNull(Sweep(Point(50f, 50f), Point(53f, 50f), 3f).cut(shape, EraseMode.SHAPE))
        }
        val arrow = stroke(Point(0f, 0f), Point(100f, 0f), tool = Tool.ARROW)
        val wing = arrow.path()[2]
        assertTrue(Sweep(wing, wing, .5f).cut(arrow, EraseMode.SHAPE)!!.isEmpty())
    }

    @Test
    fun crossingVectorsAndMathematicalDots() {
        val horizontal = stroke(Point(0f, 0f), Point(30f, 0f), Point(50f, 0f), Point(100f, 0f))
        val vertical = stroke(Point(50f, -40f), Point(50f, 0f), Point(50f, 40f))
        val nearby = stroke(Point(55f, 11f), width = 1f)
        val decimal = stroke(Point(50f, 0f), width = .4f)
        val duplicatedDot = stroke(Point(49f, 0f), Point(49f, 0f), Point(49f, 0f))
        val pass =
            ErasePass(
                listOf(horizontal, vertical, nearby, decimal, duplicatedDot),
                EraseMode.PARTIAL,
            )
        pass.advance(Point(50f, -9f), Point(50f, 9f), 3f) {}
        val edit = pass.edit()
        assertEquals(listOf(horizontal, vertical, decimal, duplicatedDot), edit.before)
        assertEquals(4, edit.after.size)
        assertTrue(
            edit.after.all {
                it.pts.size >= 2 && it.pts.zipWithNext().all { (a, b) -> a.dist(b) > 0f }
            }
        )
    }

    @Test
    fun taperAndInterpolatedPressureSurviveCuts() {
        val line = stroke(Point(0f, 0f, .2f, .1f, 0), Point(100f, 0f, 2f, .5f, 100), width = 20f)
        val gap = Sweep(Point(50f, -150f), Point(50f, 150f), 2f).cut(line, EraseMode.PARTIAL)!!
        val left = gap[0].pts.last()
        val right = gap[1].pts.first()
        assertEquals((50f - 2f - 2f) / 1.18f, left.x, .002f)
        assertEquals((50f + 2f + 2f) / .82f, right.x, .002f)
        for (p in listOf(left, right)) {
            assertEquals(.2f + .018f * p.x, p.pressure, .0001f)
            assertEquals(.1f + .004f * p.x, p.tilt, .0001f)
            assertEquals(kotlin.math.round(p.x).toInt(), p.time)
        }
        assertTrue(
            gap.all { it.width == line.width && it.color == line.color && it.layer == line.layer }
        )
        val thickDot = stroke(Point(95f, 0f, 2f), width = 20f)
        assertEquals(
            emptyList<Mark>(),
            Sweep(Point(95f, 19f), Point(95f, 19f), .5f).cut(thickDot, EraseMode.PARTIAL),
        )
    }

    @Test
    fun markerModeTargetsOnlySelectedMarkerWhenSelectionExists() {
        val a = stroke(Point(0f, 5f), Point(80f, 5f), tool = Tool.MARKER)
        val b = a.copy(id = uid())
        val ink = a.copy(tool = Tool.PEN, id = uid())
        val pass = ErasePass(listOf(a, b, ink), EraseMode.MARKER, setOf(b.id, ink.id))
        pass.advance(Point(40f, 0f), Point(40f, 20f), 4f) {}
        assertEquals(listOf(b), pass.edit().before)
        assertTrue(pass.edit().after.all { it.tool == Tool.MARKER })
    }

    @Test
    fun reapplyingSameSweepDoesNotChipAwayRemainingCaps() {
        val line = stroke(Point(0f, 0f), Point(100f, 0f), width = 8f)
        val pass = ErasePass(listOf(line), EraseMode.PARTIAL)
        val a = Point(50f, 0f)
        val b = Point(52f, 0f)
        pass.advance(a, b, 3f) {}
        val parts = pass.edit().after
        repeat(4) { pass.advance(a, b, 3f) { fail("Unchanged outline was invalidated") } }
        assertEquals(parts, pass.edit().after)
    }

    @Test
    fun editablePageWithTenThousandStrokesCanBeQueried() {
        val marks =
            List(10_000) { i ->
                val x = 10f * (i % 100)
                val y = 10f * (i / 100)
                stroke(Point(x, y), Point(x + 4f, y))
            }
        val started = System.nanoTime()
        val index = MarkGrid(marks)
        val pass = ErasePass(marks, EraseMode.PARTIAL, index = { index })
        val indexed = System.nanoTime()
        for (row in 0 until 100) {
            val p = Point(2f, row * 10f)
            pass.advance(p, p, 2f) {}
        }
        assertEquals(100, pass.edit().before.size)
        println(
            "10,000 strokes: index ${(indexed - started) / 1e6} ms, 100 queries ${(System.nanoTime() - indexed) / 1e6} ms"
        )
    }
}
