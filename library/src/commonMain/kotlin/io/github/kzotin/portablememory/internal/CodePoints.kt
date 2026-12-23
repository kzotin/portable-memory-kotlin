package io.github.kzotin.portablememory.internal

/**
 * Compares strings by Unicode code point, as Python and the format do.
 *
 * Kotlin compares UTF-16 units. That order is wrong for characters above U+FFFF, because
 * their surrogates (U+D800 to U+DFFF) come before U+E000 to U+FFFF.
 */
internal object CodePointOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        for (i in 0 until minOf(a.length, b.length)) {
            if (a[i] != b[i]) return rank(a[i]) - rank(b[i])
        }
        return a.length - b.length
    }

    /** Moves the surrogates above all other units. */
    private fun rank(c: Char): Int = when {
        c.code >= 0xE000 -> c.code - 0x800
        c.code >= 0xD800 -> c.code + 0x2000
        else -> c.code
    }
}

/** The first [count] code points. `String.take` can cut an emoji in half. */
internal fun String.takeCodePoints(count: Int): String {
    var end = 0
    repeat(count) {
        if (end >= length) return this
        val pair = this[end].isHighSurrogate() && end + 1 < length && this[end + 1].isLowSurrogate()
        end += if (pair) 2 else 1
    }
    return substring(0, end)
}

internal fun String.codePointCount(): Int {
    var count = 0
    for (i in indices) {
        val secondHalf = this[i].isLowSurrogate() && i > 0 && this[i - 1].isHighSurrogate()
        if (!secondHalf) count++
    }
    return count
}
