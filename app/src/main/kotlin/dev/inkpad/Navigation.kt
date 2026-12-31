package dev.inkpad

data class Navigation(
    val stylusOnly: Boolean = true,
    val twoFingerPan: Boolean = false,
    val protectPalm: Boolean = true,
    val lockScale: Boolean = false,
    val lockPan: Boolean = false,
    val historyGestures: Boolean = true,
    val leftHanded: Boolean = false,
)

/** Recognizes a chord released twice. Pinches, long presses and pen contacts reset the chord. */
internal class HistoryGesture(private val slop: Float) {
    private val starts = mutableMapOf<Int, Point>()
    private var peak = 0
    private var started = 0L
    private var valid = false
    private var previousAt = 0L
    private var previousSize = 0
    private var previousPoint: Point? = null

    fun reset() {
        starts.clear()
        valid = false
        previousSize = 0
        previousPoint = null
    }

    fun update(time: Long, active: Map<Int, Point>, first: Boolean, released: Boolean): Int {
        if (first) {
            starts.clear()
            peak = 0
            started = time
            valid = true
        }
        if (!valid) {
            if (released) reset()
            return 0
        }
        for ((id, p) in active) {
            val start = starts.getOrPut(id) { p }
            if (start.dist(p) > slop) valid = false
        }
        peak = maxOf(peak, active.size)
        if (peak > 3 || time - started > 260L) valid = false
        if (!released) return 0
        if (!valid || peak !in 2..3) {
            reset()
            return 0
        }
        val center =
            Point(
                starts.values.map { it.x }.average().toFloat(),
                starts.values.map { it.y }.average().toFloat(),
            )
        val previous = previousPoint
        valid = false
        if (
            previousSize == peak &&
                time - previousAt in 35L..420L &&
                previous != null &&
                previous.dist(center) <= slop * 4
        ) {
            val result = peak
            reset()
            return result
        }
        previousAt = time
        previousSize = peak
        previousPoint = center
        return 0
    }
}
