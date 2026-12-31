package dev.inkpad

import kotlin.math.*

internal fun compileFunction(expression: String): (Double) -> Double =
    FunctionParser(expression.replace(',', '.').filterNot(Char::isWhitespace).lowercase()).parse()

private class FunctionParser(private val text: String) {
    private var cursor = 0
    private var depth = 0

    private fun take(c: Char): Boolean {
        if (text.getOrNull(cursor) != c) return false
        cursor++
        return true
    }

    fun parse(): (Double) -> Double {
        require(text.length in 1..256)
        val result = sum()
        require(cursor == text.length)
        return result
    }

    private fun sum(): (Double) -> Double {
        var left = product()
        while (true) {
            val previous = left
            left =
                when {
                    take('+') -> {
                        val right = product()
                        val combined: (Double) -> Double = { previous(it) + right(it) }
                        combined
                    }
                    take('-') -> {
                        val right = product()
                        val combined: (Double) -> Double = { previous(it) - right(it) }
                        combined
                    }
                    else -> return left
                }
        }
    }

    private fun product(): (Double) -> Double {
        var left = unary()
        while (true) {
            val previous = left
            left =
                when {
                    take('*') -> {
                        val right = unary()
                        val combined: (Double) -> Double = { previous(it) * right(it) }
                        combined
                    }
                    take('/') -> {
                        val right = unary()
                        val combined: (Double) -> Double = { previous(it) / right(it) }
                        combined
                    }
                    else -> return left
                }
        }
    }

    private fun unary(): (Double) -> Double {
        require(++depth < 42)
        try {
            if (take('-')) {
                val rhs = unary()
                return { -rhs(it) }
            }
            if (take('+')) return unary()
            val lhs = atom()
            if (!take('^')) return lhs
            val rhs = unary()
            return { lhs(it).pow(rhs(it)) }
        } finally {
            depth--
        }
    }

    private fun atom(): (Double) -> Double {
        if (take('(')) {
            val value = sum()
            require(take(')'))
            return value
        }
        val from = cursor
        while (text.getOrNull(cursor)?.isLetter() == true) cursor++
        if (cursor > from) {
            val name = text.substring(from, cursor)
            when (name) {
                "pi",
                "π" -> return { PI }
                "e" -> return { E }
                "x" -> return { it }
            }
            require(take('('))
            val arg = sum()
            require(take(')'))
            val fn: (Double) -> Double =
                when (name) {
                    "sin" -> ::sin
                    "cos" -> ::cos
                    "tan" -> ::tan
                    "sqrt" -> ::sqrt
                    "abs" -> ::abs
                    "ln" -> ::ln
                    "log" -> ::log10
                    "exp" -> ::exp
                    else -> throw IllegalArgumentException("Unknown function")
                }
            return { fn(arg(it)) }
        }
        while (text.getOrNull(cursor)?.let { it.isDigit() || it == '.' } == true) cursor++
        val value = text.substring(from, cursor).toDoubleOrNull()
        require(value != null && value.isFinite())
        return { value }
    }
}

internal data class PlotViewport(
    val x: Double = 0.0,
    val y: Double = 0.0,
    val span: Double = 16.0,
) {
    fun traces(fn: (Double) -> Double, width: Float, height: Float): List<List<Point>> = buildList {
        if (width <= 0 || height <= 0) return@buildList
        val units = span / width
        val ySpan = units * height
        var current = mutableListOf<Point>()
        fun finish() {
            if (current.size > 1) add(current)
            current = mutableListOf()
        }
        for (i in 0..600) {
            val screenX = width * i / 600f
            val graphX = x + (screenX - width / 2f) * units
            val graphY = fn(graphX)
            val screenY = height / 2f - (graphY - y) / units
            if (!screenY.isFinite() || abs(graphY - y) > ySpan * 12) {
                finish()
                continue
            }
            val previous = current.lastOrNull()
            if (previous != null && abs(previous.y - screenY) > height * .55f) finish()
            current.add(Point(screenX, screenY.toFloat()))
        }
        finish()
    }

    fun axes(width: Float, height: Float): Pair<Float, Float> =
        (width / 2f - x * width / span).toFloat() to (height / 2f + y * width / span).toFloat()
}
