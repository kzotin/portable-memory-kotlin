package io.github.kzotin.portablememory.internal

import io.github.kzotin.portablememory.JsonValue
import io.github.kzotin.portablememory.fields
import io.github.kzotin.portablememory.items
import io.github.kzotin.portablememory.text
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encoding.AbstractDecoder
import kotlinx.serialization.encoding.AbstractEncoder
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.CompositeEncoder
import kotlinx.serialization.modules.EmptySerializersModule
import kotlinx.serialization.modules.SerializersModule

/**
 * Converts records to and from [JsonValue] trees.
 *
 * The kotlinx JSON format is not used for this, because it lets a quoted `"5"` fill a number
 * field and rejects `1.0` in an integer field. The format needs the opposite.
 */
internal object TreeCodec {
    fun <T> encode(serializer: SerializationStrategy<T>, value: T): JsonValue {
        var result: JsonValue? = null
        TreeEncoder { result = it }.encodeSerializableValue(serializer, value)
        return checkNotNull(result) { "${serializer.descriptor.serialName} wrote no value" }
    }

    fun <T> decode(deserializer: DeserializationStrategy<T>, value: JsonValue): T =
        TreeDecoder(value).decodeSerializableValue(deserializer)
}

/** Writes one value to [sink]. A nested structure gets its own encoder. */
@OptIn(ExperimentalSerializationApi::class)
private open class TreeEncoder(private val sink: (JsonValue) -> Unit) : AbstractEncoder() {
    override val serializersModule: SerializersModule = EmptySerializersModule()

    protected open fun put(value: JsonValue): Unit = sink(value)

    override fun encodeNull(): Unit = put(JsonValue.Null)
    override fun encodeBoolean(value: Boolean): Unit = put(JsonValue.Bool(value))
    override fun encodeInt(value: Int): Unit = put(JsonValue.Int64(value.toLong()))
    override fun encodeLong(value: Long): Unit = put(JsonValue.Int64(value))
    override fun encodeDouble(value: Double): Unit = put(JsonValue.Number(value))
    override fun encodeString(value: String): Unit = put(JsonValue.Text(value))
    override fun encodeEnum(enumDescriptor: SerialDescriptor, index: Int): Unit =
        put(JsonValue.Text(enumDescriptor.getElementName(index)))

    override fun beginStructure(descriptor: SerialDescriptor): CompositeEncoder = when (descriptor.kind) {
        StructureKind.LIST -> ArrayEncoder(::put)
        StructureKind.MAP -> MapEncoder(::put)
        else -> RecordEncoder(::put)
    }
}

private class ArrayEncoder(private val done: (JsonValue) -> Unit) : TreeEncoder({}) {
    private val items = mutableListOf<JsonValue>()
    override fun put(value: JsonValue) {
        items += value
    }
    override fun endStructure(descriptor: SerialDescriptor): Unit = done(JsonValue.Array(items))
}

/** A map arrives as key, value, key, value. */
private class MapEncoder(private val done: (JsonValue) -> Unit) : TreeEncoder({}) {
    private val fields = mutableMapOf<String, JsonValue>()
    private var key: String? = null
    override fun put(value: JsonValue) {
        val name = key
        if (name == null) {
            key = value.text ?: throw SerializationException("a JSON key must be a string")
        } else {
            fields[name] = value
            key = null
        }
    }
    override fun endStructure(descriptor: SerialDescriptor): Unit = done(JsonValue.Object(fields))
}

@OptIn(ExperimentalSerializationApi::class)
private class RecordEncoder(private val done: (JsonValue) -> Unit) : TreeEncoder({}) {
    private val fields = mutableMapOf<String, JsonValue>()
    private var name = ""
    override fun put(value: JsonValue) {
        // An absent optional field is omitted. The format never writes it as null (spec §1.1).
        if (value != JsonValue.Null) fields[name] = value
    }
    override fun encodeElement(descriptor: SerialDescriptor, index: Int): Boolean {
        name = descriptor.getElementName(index)
        return true
    }
    override fun shouldEncodeElementDefault(descriptor: SerialDescriptor, index: Int): Boolean = true
    override fun endStructure(descriptor: SerialDescriptor): Unit = done(JsonValue.Object(fields))
}

/** Reads [current]. A nested structure gets its own decoder. */
@OptIn(ExperimentalSerializationApi::class)
private open class TreeDecoder(protected var current: JsonValue) : AbstractDecoder() {
    /** Names the field in error messages. */
    protected open val place: String get() = "value"

    override val serializersModule: SerializersModule = EmptySerializersModule()

    private fun fail(expected: String): Nothing = throw SerializationException("$place must be $expected")

    override fun decodeElementIndex(descriptor: SerialDescriptor): Int = 0
    override fun decodeNotNullMark(): Boolean = current != JsonValue.Null
    override fun decodeNull(): Nothing? = null
    override fun decodeBoolean(): Boolean = (current as? JsonValue.Bool)?.value ?: fail("a boolean")
    override fun decodeString(): String = current.text ?: fail("a string")

    override fun decodeLong(): Long = when (val value = current) {
        is JsonValue.Int64 -> value.value
        // 1.0 and 1e2 are integers. The range check comes first because toLong() clamps.
        is JsonValue.Number -> value.value.takeIf { it >= -TWO_POW_63 && it < TWO_POW_63 && it.toLong().toDouble() == it }
            ?.toLong() ?: fail("an integer")
        else -> fail("an integer")
    }

    override fun decodeInt(): Int {
        val value = decodeLong()
        return if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else fail("a 32-bit integer")
    }

    override fun decodeDouble(): Double = when (val value = current) {
        is JsonValue.Number -> value.value
        is JsonValue.Int64 -> value.value.toDouble()
        is JsonValue.UInt64 -> value.value.toDouble()
        else -> fail("a number")
    }

    override fun decodeEnum(enumDescriptor: SerialDescriptor): Int {
        val index = enumDescriptor.getElementIndex(decodeString())
        if (index < 0) fail("one of " + (0 until enumDescriptor.elementsCount).joinToString { enumDescriptor.getElementName(it) })
        return index
    }

    override fun beginStructure(descriptor: SerialDescriptor): CompositeDecoder = when (descriptor.kind) {
        StructureKind.LIST -> ArrayDecoder(current.items ?: fail("an array"), place)
        StructureKind.MAP -> MapDecoder(current.fields ?: fail("an object"), place)
        else -> RecordDecoder(current.fields ?: fail("an object"), descriptor.serialName.substringAfterLast('.'))
    }

    private companion object {
        const val TWO_POW_63 = 9.223372036854775807E18
    }
}

private class ArrayDecoder(private val items: List<JsonValue>, override val place: String) : TreeDecoder(JsonValue.Null) {
    private var next = 0
    override fun decodeCollectionSize(descriptor: SerialDescriptor): Int = items.size
    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
        if (next == items.size) return CompositeDecoder.DECODE_DONE
        current = items[next]
        return next++
    }
}

private class MapDecoder(fields: Map<String, JsonValue>, override val place: String) : TreeDecoder(JsonValue.Null) {
    private val flat = fields.flatMap { (key, value) -> listOf(JsonValue.Text(key), value) }
    private var next = 0
    override fun decodeCollectionSize(descriptor: SerialDescriptor): Int = flat.size / 2
    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
        if (next == flat.size) return CompositeDecoder.DECODE_DONE
        current = flat[next]
        return next++
    }
}

/** Skips foreign keys, and treats `null` as absent. A required field that is absent then fails. */
private class RecordDecoder(private val fields: Map<String, JsonValue>, private val record: String) : TreeDecoder(JsonValue.Null) {
    private var next = 0
    private var name = ""
    override val place: String get() = "$record.$name"
    override fun decodeElementIndex(descriptor: SerialDescriptor): Int {
        while (next < descriptor.elementsCount) {
            val index = next++
            name = descriptor.getElementName(index)
            val value = fields[name]
            if (value != null && value != JsonValue.Null) {
                current = value
                return index
            }
        }
        return CompositeDecoder.DECODE_DONE
    }
}
