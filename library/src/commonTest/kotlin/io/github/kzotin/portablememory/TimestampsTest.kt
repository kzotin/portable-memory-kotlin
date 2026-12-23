package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.Timestamps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class TimestampsTest {
    @Test
    fun acceptedFormsBecomeCanonical() {
        val cases = mapOf(
            "2026-06-30T00:00:00Z" to "2026-06-30T00:00:00Z",
            "2026-06-30T00:00:00z" to "2026-06-30T00:00:00Z",
            "2026-06-30T00:00:00+02:00" to "2026-06-29T22:00:00Z",
            "2026-06-30T00:00:00+0200" to "2026-06-29T22:00:00Z",
            "2026-06-30T00:00:00-05:30" to "2026-06-30T05:30:00Z",
            "2026-06-30T00:00:00.123Z" to "2026-06-30T00:00:00Z",
            "2026-06-30T00:00:00.123456789123Z" to "2026-06-30T00:00:00Z",
            "2024-02-29T23:59:59Z" to "2024-02-29T23:59:59Z",
            "1969-12-31T23:59:59.5Z" to "1969-12-31T23:59:59Z",
            "0001-01-01T00:00:00Z" to "0001-01-01T00:00:00Z",
        )
        for ((input, expected) in cases) assertEquals(expected, Timestamps.parse(input)?.let(Timestamps::format), input)
    }

    @Test
    fun otherFormsAreRejected() {
        val invalid = listOf(
            "2026-06-30T00:00Z", "2026-06-30T00:00:00", "2026-06-30 00:00:00Z", "2026-06-30", "2026-02-30T00:00:00Z",
            "2025-02-29T00:00:00Z", "2026-13-01T00:00:00Z", "2026-06-30T24:00:00Z", "2026-06-30T23:59:60Z",
            " 2026-06-30T00:00:00Z", "2026-06-30T00:00:00.Z", "2026-06-30T00:00:00+25:00", "",
        )
        for (text in invalid) assertNull(Timestamps.parse(text), text)
    }

    @Test
    fun formatRoundsDownBefore1970() {
        assertEquals("1970-01-01T00:00:01Z", Timestamps.format(Instant.fromEpochMilliseconds(1_999)))
        assertEquals("1969-12-31T23:59:59Z", Timestamps.format(Instant.fromEpochMilliseconds(-500)))
    }

    @Test
    fun calendarAgreesWithTheStandardLibrary() {
        for (day in -719_000L..100_000L step 97) {
            val text = Instant.fromEpochSeconds(day * 86_400).toString()
            if (text.length == 20) assertEquals(day * 86_400, Timestamps.parse(text)?.epochSeconds, text)
        }
    }
}
