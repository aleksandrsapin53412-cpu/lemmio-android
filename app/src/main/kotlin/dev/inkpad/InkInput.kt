package dev.inkpad

import kotlin.math.*

enum class Nib(val minFactor: Float, val maxFactor: Float, val midpoint: Float) {
    BALLPOINT(.28f, 1.2f, .5f),
    FOUNTAIN(.2f, 1.45f, .62f),
    GEL(.68f, 1.08f, .52f),
    BRUSH(.12f, 1.8f, .4f),
}

data class InkProfile(
    val nib: Nib = Nib.BALLPOINT,
    val minimum: Float = nib.minFactor,
    val maximum: Float = nib.maxFactor,
    val midpoint: Float = nib.midpoint,
    val smoothing: Float = .24f,
    val stabilization: Float = 0f,
) {
    fun factor(pressure: Float, sensitivity: Float): Float {
        val x = pressure.coerceIn(0f, 1f).pow(1f / sensitivity.coerceIn(.2f, 3f))
        val y = if (x < .5f) x * 2f * midpoint else midpoint + (x - .5f) * 2f * (1f - midpoint)
        return minimum + (maximum - minimum) * y
    }
}

/** Filter in page units and use sample timestamps, independent of Android event batching. */
internal class InkFilter {
    private var raw: Point? = null
    private var filtered: Point? = null

    fun reset() {
        raw = null
        filtered = null
    }

    fun sample(point: Point, profile: InkProfile, final: Boolean): Point {
        val lastRaw = raw
        val lastDrawn = filtered
        raw = point
        if (lastRaw == null || lastDrawn == null || final) {
            filtered = point
            return point
        }
        val seconds = (point.time - lastRaw.time).coerceIn(1, 40) * .001f
        val speed = point.dist(lastRaw) / seconds
        val cutoff = 16f + speed * .048f
        val alpha = 1f - exp(-seconds * cutoff)
        val amount = max(profile.smoothing, profile.stabilization * .9f)
        val mixed = lastDrawn.mix(point, 1f - amount * (1f - alpha))
        return mixed
            .copy(
                // Preserve the input's time and tilt. Filter width less than position.
                pressure =
                    lastDrawn.pressure +
                        (point.pressure - lastDrawn.pressure) * (.65f + .35f * alpha),
                tilt = point.tilt,
                time = point.time,
            )
            .also { filtered = it }
    }
}

internal inline fun forEachDash(a: Point, b: Point, width: Float, draw: (Point, Point) -> Unit) {
    val distance = a.dist(b)
    if (!distance.isFinite()) return
    if (distance <= width * 4f) {
        draw(a, b)
        return
    }
    val dash = max(width * 4f, distance / 2500f)
    val step = dash + width * 3f
    var start = 0f
    while (start < distance) {
        val end = min(distance, start + dash)
        draw(a.mix(b, start / distance), a.mix(b, end / distance))
        start += step
    }
}

internal fun dashedLine(a: Point, b: Point, width: Float, color: Int): List<Mark> = buildList {
    forEachDash(a, b, width) { from, to -> add(Mark(Tool.LINE, listOf(from, to), color, width)) }
}
