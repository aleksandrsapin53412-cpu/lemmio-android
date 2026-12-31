package dev.inkpad

import org.junit.Assert.*
import org.junit.Test

class InputTest {
    @Test
    fun pressureProfilesAndOldEraserSettingsRoundTrip() {
        val p = Brush(ink = InkProfile(Nib.FOUNTAIN, .16f, 1.6f, .4f, .65f, .3f))
        assertEquals(p, decode(encode(p)))
        assertEquals(.48f, p.thickness(0f, 0f), .0001f)
        assertEquals(4.8f, p.thickness(1f, 0f), .0001f)
        val up = p.thickness(.5f, .3f, 0f, 0f)
        val across = p.thickness(.5f, .3f, 0f, 1.57f)
        assertTrue(up < across)
        val old = decode("ERASER|-1|18.0|1.0|true")
        assertEquals(36f, old.width, 0f)
        assertEquals(EraseMode.STROKE, old.eraseMode)
    }

    @Test
    fun filterKeepsDotsAndReachesPhysicalLiftPoint() {
        val filter = InkFilter()
        val profile = InkProfile(stabilization = .9f)
        val first = Point(30f, 40f, .6f, time = 17)
        val next = Point(30.05f, 40.03f, .8f, time = 25)
        val end = Point(31f, 41f, .8f, time = 33)
        assertEquals(first, filter.sample(first, profile, false))
        val middle = filter.sample(next, profile, false)
        assertTrue(middle.x in first.x..next.x)
        assertTrue(middle.x < next.x)
        assertEquals(end, filter.sample(end, profile, true))
    }

    @Test
    fun doubleChordDistinguishesUndoRedoAndDrag() {
        val tracker = HistoryGesture(10f)
        val fingers = mapOf(1 to Point(4f, 5f), 2 to Point(30f, 5f), 3 to Point(60f, 5f))
        fun tap(at: Long, count: Int, drag: Boolean = false): Int {
            val chord = fingers.toList().take(count).toMap()
            tracker.update(at, mapOf(1 to fingers.getValue(1)), true, false)
            tracker.update(at + 15, chord, false, false)
            if (drag)
                tracker.update(
                    at + 25,
                    chord.mapValues { (_, p) -> p.copy(x = p.x + 20) },
                    false,
                    false,
                )
            return tracker.update(at + 80, emptyMap(), false, true)
        }
        assertEquals(0, tap(100, 2))
        assertEquals(2, tap(310, 2))
        assertEquals(0, tap(850, 3))
        assertEquals(3, tap(1030, 3))
        assertEquals(0, tap(1550, 2))
        assertEquals(0, tap(1710, 2, true))
        assertEquals(0, tap(1890, 2))
    }

    @Test
    fun rectangleSelectsCrossingInkAndFilterExcludesImages() {
        val ink = Mark(Tool.PEN, listOf(Point(0f, 30f), Point(80f, 30f)), 0, 3f)
        assertTrue(ink.inLasso(rectangle(Point(45f, 25f), Point(51f, 35f))))
        assertFalse(ink.inLasso(rectangle(Point(45f, 4f), Point(51f, 8f))))
        assertFalse(MarkFilter.IMAGES.accepts(ink))
        assertTrue(MarkFilter.HANDWRITING.accepts(ink))
    }
}
