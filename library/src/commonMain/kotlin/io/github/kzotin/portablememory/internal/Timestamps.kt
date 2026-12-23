package io.github.kzotin.portablememory.internal

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.time.Instant

/** RFC 3339 timestamps: a tolerant reader, and a writer with one canonical form (spec §1.1). */
internal object Timestamps {
    private val pattern = Regex(
        "([0-9]{4})-([0-9]{2})-([0-9]{2})T([0-9]{2}):([0-9]{2}):([0-9]{2})(?:\\.([0-9]+))?" +
            "(?:[Zz]|([+-])([0-9]{2}):?([0-9]{2}))",
    )

    /** UTC, whole seconds, literal `Z`. The fraction is rounded down, also before 1970. */
    fun format(instant: Instant): String = Instant.fromEpochSeconds(instant.epochSeconds).toString()

    /** Returns `null` for text that is not a timestamp with a time zone. */
    fun parse(text: String): Instant? {
        val g = pattern.matchEntire(text)?.groupValues ?: return null
        val offsetHours = g[9].ifEmpty { "0" }.toInt()
        val offsetMinutes = g[10].ifEmpty { "0" }.toInt()
        if (offsetHours > 23 || offsetMinutes > 59) return null
        val local = utc(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].toInt())
            ?: return null
        val offset = (offsetHours * 60 + offsetMinutes) * 60 * (if (g[8] == "-") -1 else 1)
        val nanos = g[7].take(9).padEnd(9, '0').toInt()
        return Instant.fromEpochSeconds(local - offset, nanos)
    }

    /** The epoch seconds of a UTC date and time, or `null` when it does not exist. */
    fun utc(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0, second: Int = 0): Long? {
        if (year !in 1..9999 || month !in 1..12 || day !in 1..daysInMonth(year, month)) return null
        if (hour !in 0..23 || minute !in 0..59 || second !in 0..59) return null
        return daysFromEpoch(year, month, day) * 86_400 + hour * 3_600 + minute * 60 + second
    }

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        4, 6, 9, 11 -> 30
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        else -> 31
    }

    /** Days from 1970-01-01 in the Gregorian calendar. The year starts in March here. */
    private fun daysFromEpoch(year: Int, month: Int, day: Int): Long {
        val y = if (month > 2) year else year - 1
        val dayOfYear = (153 * (month + if (month > 2) -3 else 9) + 2) / 5 + day - 1
        return 365L * y + y / 4 - y / 100 + y / 400 + dayOfYear - 719_468
    }
}

internal object InstantSerializer : KSerializer<Instant> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("io.github.kzotin.portablememory.Instant", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Instant): Unit = encoder.encodeString(Timestamps.format(value))

    override fun deserialize(decoder: Decoder): Instant {
        val text = decoder.decodeString()
        return Timestamps.parse(text) ?: throw SerializationException("not a valid RFC 3339 timestamp: $text")
    }
}
