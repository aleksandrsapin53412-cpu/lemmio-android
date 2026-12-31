package dev.inkpad

import kotlin.math.*
import org.junit.Assert.*
import org.junit.Test

class MathToolsTest {
    @Test
    fun precedenceAndFunctions() {
        assertEquals(-3.0, compileFunction("-x^2 + 1")(2.0), 1e-10)
        assertEquals(512.0, compileFunction("2^3^2")(0.0), 1e-10)
        assertEquals(3.0, compileFunction("sin(pi/2) + sqrt(x)")(4.0), 1e-10)
        assertEquals(2.5, compileFunction("1,5 + abs(x)")(-1.0), 1e-10)
        assertTrue(runCatching { compileFunction("unknown(x)") }.isFailure)
        assertTrue(runCatching { compileFunction("(".repeat(45) + "2" + ")".repeat(45)) }.isFailure)
    }

    @Test
    fun discontinuityDoesNotGenerateVerticalBridge() {
        val traces = PlotViewport().traces(compileFunction("1/x"), 600f, 400f)
        assertTrue(traces.isNotEmpty())
        assertTrue(traces.none { it.first().x < 300f && it.last().x > 300f })
        val rendered = traces.flatMap { clippedPlot(it, 400f) }
        assertTrue(rendered.all { t -> t.all { it.y in -.001f..400.001f } })
    }

    @Test
    fun fitsCircleAndRectangleButKeepsSmallInk() {
        val circle =
            (0..100).map {
                Point(
                    200f + cos(it * PI / 50).toFloat() * 60f,
                    250f + sin(it * PI / 50).toFloat() * 59f,
                )
            }
        val snapped = fitShape(circle)!!
        assertEquals(Tool.OVAL, snapped.tool)
        assertEquals(snapped.b.x - snapped.a.x, snapped.b.y - snapped.a.y, .001f)
        val corners = rectangle(Point(15f, 25f), Point(200f, 130f))
        val loop =
            (corners + corners.first()).zipWithNext().flatMap { (a, b) ->
                (0..12).map { a.mix(b, it / 12f) }
            }
        assertEquals(Tool.RECT, fitShape(loop)!!.tool)
        assertNull(fitShape(listOf(Point(100f, 100f), Point(101f, 103f))))
    }

    @Test
    fun rangeKeepsRequestedOrderAndRejectsInvalidPages() {
        assertEquals(listOf(4, 0, 1, 2), pageRange("5, 1-3, 2", 8))
        assertEquals(listOf(0, 1, 2), pageRange("1 - 3", 4))
        assertTrue(runCatching { pageRange("0, 2", 3) }.isFailure)
        assertTrue(runCatching { pageRange("2-9", 4) }.isFailure)
    }
}
