package io.github.kzotin.portablememory.internal

import io.github.kzotin.portablememory.JsonValue
import kotlin.math.abs
import kotlin.math.truncate

/** The shortest digits of a positive double: `d.ddd × 10^[exponent]`, without the point. */
internal class ShortestDecimal(val digits: String, val exponent: Int)

/**
 * The shortest digits that convert back to [value], and the closest ones when there are several.
 * `Double.toString()` does not promise this before Java 19 or on Android.
 */
internal expect fun shortestDecimal(value: Double): ShortestDecimal

/** Writes Canonical JSON (spec §1.1). Every byte of a bundle that the library makes comes from here. */
internal object JsonWriter {
    private const val HEX = "0123456789abcdef"

    /** From this size on, whole doubles use the exponent form, as in the Python SDK. */
    private const val WHOLE_LIMIT = 1e16

    fun write(value: JsonValue): String = buildString { appendCanonical(value) }

    /**
     * Two-space indentation, as Python's `json.dumps(indent=2, sort_keys=True)`.
     * Only the manifest of an OMP export uses this form.
     */
    fun writeIndented(value: JsonValue): String = buildString { appendIndented(value, "\n") }

    fun number(value: Double): String {
        require(value.isFinite()) { "JSON has no form for $value" }
        val size = abs(value)
        if (size < WHOLE_LIMIT && truncate(size) == size) return value.toLong().toString()
        val sign = if (value < 0) "-" else ""
        val shortest = shortestDecimal(size)
        val digits = shortest.digits
        val exponent = shortest.exponent
        return sign + when {
            // A whole number of this size is already done, so the point is always inside the digits.
            exponent in 0..15 -> digits.substring(0, exponent + 1) + "." + digits.substring(exponent + 1)
            exponent in -4..-1 -> "0." + "0".repeat(-exponent - 1) + digits
            else -> {
                val fraction = if (digits.length > 1) "." + digits.substring(1) else ""
                val power = abs(exponent).toString().padStart(2, '0')
                digits.substring(0, 1) + fraction + "e" + (if (exponent < 0) "-" else "+") + power
            }
        }
    }

    private fun StringBuilder.appendCanonical(value: JsonValue) {
        when (value) {
            is JsonValue.Object -> {
                append('{')
                value.fields.keys.sortedWith(CodePointOrder).forEachIndexed { i, key ->
                    if (i > 0) append(',')
                    appendQuoted(key)
                    append(':')
                    appendCanonical(value.fields.getValue(key))
                }
                append('}')
            }
            is JsonValue.Array -> {
                append('[')
                value.items.forEachIndexed { i, item ->
                    if (i > 0) append(',')
                    appendCanonical(item)
                }
                append(']')
            }
            else -> appendScalar(value)
        }
    }

    private fun StringBuilder.appendIndented(value: JsonValue, lineStart: String) {
        val inner = "$lineStart  "
        when {
            value is JsonValue.Object && value.fields.isNotEmpty() -> {
                append('{')
                value.fields.keys.sortedWith(CodePointOrder).forEachIndexed { i, key ->
                    if (i > 0) append(',')
                    append(inner)
                    appendQuoted(key)
                    append(": ")
                    appendIndented(value.fields.getValue(key), inner)
                }
                append(lineStart).append('}')
            }
            value is JsonValue.Array && value.items.isNotEmpty() -> {
                append('[')
                value.items.forEachIndexed { i, item ->
                    if (i > 0) append(',')
                    append(inner)
                    appendIndented(item, inner)
                }
                append(lineStart).append(']')
            }
            else -> appendCanonical(value)
        }
    }

    private fun StringBuilder.appendScalar(value: JsonValue) {
        when (value) {
            is JsonValue.Null -> append("null")
            is JsonValue.Bool -> append(value.value)
            is JsonValue.Int64 -> append(value.value)
            is JsonValue.UInt64 -> append(value.value.toString())
            is JsonValue.Number -> append(number(value.value))
            is JsonValue.Text -> appendQuoted(value.value)
            is JsonValue.Array, is JsonValue.Object -> error("not a scalar")
        }
    }

    private fun StringBuilder.appendQuoted(text: String) {
        append('"')
        for (c in text) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c >= ' ' -> append(c)
                c == '\b' -> append("\\b")
                c == '\t' -> append("\\t")
                c == '\n' -> append("\\n")
                c == '\u000C' -> append("\\f")
                c == '\r' -> append("\\r")
                else -> append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 0xF])
            }
        }
        append('"')
    }
}
