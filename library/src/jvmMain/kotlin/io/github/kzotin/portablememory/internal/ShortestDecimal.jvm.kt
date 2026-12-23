package io.github.kzotin.portablememory.internal

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

// HALF_EVEN comes first because it wins a tie. It is not enough alone: next to a power of two,
// a shorter number can lie on the far side of the value.
private val roundingModes = listOf(RoundingMode.HALF_EVEN, RoundingMode.DOWN, RoundingMode.UP)

/** 17 digits identify every double. */
private const val MAX_DIGITS = 17

internal actual fun shortestDecimal(value: Double): ShortestDecimal {
    val exact = BigDecimal(value)
    for (length in 1..MAX_DIGITS) {
        val best = roundingModes
            .map { exact.round(MathContext(length, it)) }
            .filter { it.toDouble() == value }
            .minByOrNull { (it - exact).abs() }
            ?: continue
        val decimal = best.stripTrailingZeros()
        return ShortestDecimal(decimal.unscaledValue().toString(), decimal.precision() - decimal.scale() - 1)
    }
    error("no decimal form for $value")
}
