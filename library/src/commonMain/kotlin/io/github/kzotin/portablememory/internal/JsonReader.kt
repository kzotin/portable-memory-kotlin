package io.github.kzotin.portablememory.internal

import io.github.kzotin.portablememory.JsonValue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Parses JSON strictly.
 *
 * The kotlinx parser accepts some text that is not JSON: raw control characters in strings,
 * and unquoted words such as `tru` or `01`. This reader rejects them.
 */
internal object JsonReader {
    // Swift has the same limit. Without one, a hostile bundle could overflow the stack.
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { maxNestingDepth = 512 }
    private val integer = Regex("-?(?:0|[1-9][0-9]*)")
    private val decimal = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    fun parse(text: String): JsonValue {
        rejectControlCharacters(text)
        return convert(json.parseToJsonElement(text))
    }

    private fun rejectControlCharacters(text: String) {
        var inString = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                when {
                    c == '\\' -> i++
                    c == '"' -> inString = false
                    c < ' ' -> throw SerializationException("control character in a JSON string at offset $i")
                }
            } else if (c == '"') {
                inString = true
            }
            i++
        }
    }

    private fun convert(element: JsonElement): JsonValue = when (element) {
        is JsonObject -> JsonValue.Object(element.mapValues { convert(it.value) })
        is JsonArray -> JsonValue.Array(element.map(::convert))
        is JsonNull -> JsonValue.Null
        is JsonPrimitive -> if (element.isString) JsonValue.Text(element.content) else literal(element.content)
    }

    private fun literal(token: String): JsonValue {
        when (token) {
            "true" -> return JsonValue.Bool(true)
            "false" -> return JsonValue.Bool(false)
        }
        if (integer.matches(token)) {
            token.toLongOrNull()?.let { return JsonValue.Int64(it) }
            token.toULongOrNull()?.let { return JsonValue.UInt64(it) }
        }
        if (decimal.matches(token)) {
            val number = token.toDouble()
            if (number.isFinite()) return JsonValue.Number(number)
        }
        throw SerializationException("not a JSON value: $token")
    }
}
