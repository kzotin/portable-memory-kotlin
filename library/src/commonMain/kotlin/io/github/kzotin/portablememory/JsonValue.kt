package io.github.kzotin.portablememory

/**
 * A JSON value. The library uses it for fields and records that it does not model.
 *
 * Integer tokens stay exact up to 2^64-1. [MemCodec] parses and writes these values.
 */
public sealed interface JsonValue {
    /** The JSON literal `null`. */
    public data object Null : JsonValue

    /** `true` or `false`. */
    public data class Bool(public val value: Boolean) : JsonValue

    /** An integer in the [Long] range. */
    public data class Int64(public val value: Long) : JsonValue

    /** An integer from 2^63 to 2^64-1. */
    public data class UInt64(public val value: ULong) : JsonValue

    /** Any other number. */
    public data class Number(public val value: Double) : JsonValue

    /** A string. */
    public data class Text(public val value: String) : JsonValue

    /** An array. The order of the items is part of the value. */
    public data class Array(public val items: List<JsonValue>) : JsonValue

    /** An object. The order of the fields is not part of the value. */
    public data class Object(public val fields: Map<String, JsonValue>) : JsonValue {
        /** The value of [key], or `null` when the key is absent. */
        public operator fun get(key: String): JsonValue? = fields[key]
    }
}

internal val JsonValue?.text: String? get() = (this as? JsonValue.Text)?.value
internal val JsonValue?.items: List<JsonValue>? get() = (this as? JsonValue.Array)?.items
internal val JsonValue?.fields: Map<String, JsonValue>? get() = (this as? JsonValue.Object)?.fields

/** The text of [key] when it is a string that is not empty. */
internal fun Map<String, JsonValue>.textOrNull(key: String): String? = this[key].text?.takeIf { it.isNotEmpty() }
