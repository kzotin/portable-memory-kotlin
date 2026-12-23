package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.JsonReader
import io.github.kzotin.portablememory.internal.JsonWriter
import io.github.kzotin.portablememory.internal.TreeCodec
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.serializer

/**
 * The one JSON configuration of the format (spec §1.1).
 *
 * The output is Canonical JSON: sorted keys, no white space, shortest numbers, whole-second
 * UTC timestamps, and no `null` for an absent field. Equal records always give equal bytes.
 */
public object MemCodec {
    /** Writes [value] as one canonical JSON line, without a newline. */
    public fun <T> line(serializer: SerializationStrategy<T>, value: T): String =
        JsonWriter.write(TreeCodec.encode(serializer, value))

    /** Writes [value] as one canonical JSON line, without a newline. */
    public inline fun <reified T> line(value: T): String = line(serializer<T>(), value)

    /** Writes a JSON value as one canonical JSON line, without a newline. */
    public fun line(value: JsonValue): String = JsonWriter.write(value)

    /**
     * Reads a record from JSON text. It ignores keys that the record does not have.
     *
     * @throws SerializationException when the text is not JSON or does not match the record
     */
    public fun <T> decode(deserializer: DeserializationStrategy<T>, json: String): T =
        TreeCodec.decode(deserializer, parse(json))

    /** Reads a record from JSON text. It ignores keys that the record does not have. */
    public inline fun <reified T> decode(json: String): T = decode(serializer<T>(), json)

    /**
     * Parses JSON text strictly.
     *
     * @throws SerializationException when the text is not JSON
     */
    public fun parse(json: String): JsonValue = JsonReader.parse(json)

    /** Parses a JSON object, or returns `null` when the text is something else. */
    internal fun parseObjectOrNull(json: String): Map<String, JsonValue>? =
        try {
            parse(json).fields
        } catch (_: SerializationException) {
            null
        }
}
