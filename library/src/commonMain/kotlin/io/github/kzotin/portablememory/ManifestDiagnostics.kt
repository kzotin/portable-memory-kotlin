package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.Timestamps
import io.github.kzotin.portablememory.internal.codePointCount
import io.github.kzotin.portablememory.internal.takeCodePoints
import kotlinx.serialization.SerializationException
import kotlin.math.truncate

/**
 * Says why a `manifest.json` does not parse. The decoder stops at the first problem. This pass
 * runs after such a failure and names all the problems that it can find.
 *
 * The texts are the same as in the Swift and Python SDKs. `Conformance/vectors/manifest-diagnostics.json`
 * pins them.
 */
internal object ManifestDiagnostics {
    /** The start of every issue. Other code can depend on this text. */
    const val PREFIX = "manifest.json does not parse"

    private val required = listOf(
        "format", "generator", "conformanceLevel", "createdAt", "exportMode", "schemaVersion",
        "embeddingModel", "embeddingDim", "embeddingsIncluded", "capabilities", "counts", "files",
    )
    private val checked = required + listOf("since", "specURL", "coverage", "scopes", "bundleDigest")
    private val semver = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")

    /** The longest part of a wrong value that an issue shows, in code points. */
    private const val FOUND_LIMIT = 40

    fun issues(manifest: String): List<String> {
        val root = try {
            MemCodec.parse(manifest)
        } catch (_: SerializationException) {
            return listOf("$PREFIX: not valid JSON")
        }
        // A null counts as absent, as it does for the decoder.
        val fields = root.fields?.filterValues { it != JsonValue.Null }
            ?: return listOf("$PREFIX: the top level must be a JSON object")
        val missing = required.filter { it !in fields }
        val problems = buildList {
            if (missing.isNotEmpty()) add("missing required field(s): " + missing.joinToString())
            for (key in checked) fields[key]?.let { problem(key, it) }?.let { add("`$key` $it") }
        }
        return if (problems.isEmpty()) listOf(PREFIX) else problems.map { "$PREFIX: $it" }
    }

    /** What is wrong with a value, or `null` when it is correct. */
    private fun problem(key: String, value: JsonValue): String? = when (key) {
        "format" -> textProblem(value, "the semver of the on-disk format, for example \"1.2.0\"", semver::matches)
        "conformanceLevel" -> textProblem(value, "one of L0, L1, L2, L3") { it in setOf("L0", "L1", "L2", "L3") }
        "exportMode" -> textProblem(value, "\"full\" or \"incremental\"") { it == "full" || it == "incremental" }
        "generator", "embeddingModel", "specURL", "bundleDigest" -> "must be a string".unless(value is JsonValue.Text)
        "createdAt", "since" -> {
            val problem = "must be an RFC 3339 timestamp, for example \"2026-06-30T00:00:00Z\""
            when {
                isTimestamp(value) -> null
                value is JsonValue.Text -> "$problem ${found(value.value)}"
                else -> problem
            }
        }
        "schemaVersion", "embeddingDim" -> "must be an integer".unless(isInteger(value))
        "embeddingsIncluded" -> "must be a boolean".unless(value is JsonValue.Bool)
        "capabilities", "scopes" ->
            "must be an array of strings".unless(value.items?.all { it is JsonValue.Text } == true)
        "counts" -> "must be an object of integer counts".unless(value.fields?.values?.all(::isInteger) == true)
        "files" -> "must be an array of {path, sha256, bytes} entries".unless(value.items?.all(::isFileEntry) == true)
        "coverage" -> "must be an object with RFC 3339 `from` and `to`"
            .unless(isTimestamp(value.fields?.get("from")) && isTimestamp(value.fields?.get("to")))
        else -> null
    }

    private fun String.unless(correct: Boolean): String? = if (correct) null else this

    private fun textProblem(value: JsonValue, expected: String, isCorrect: (String) -> Boolean): String? {
        val text = value.text ?: return "must be a string"
        return if (isCorrect(text)) null else "must be $expected ${found(text)}"
    }

    private fun found(value: String): String =
        if (value.codePointCount() > FOUND_LIMIT) "(found \"${value.takeCodePoints(FOUND_LIMIT)}…\")" else "(found \"$value\")"

    private fun isTimestamp(value: JsonValue?): Boolean = value.text?.let(Timestamps::parse) != null

    private fun isInteger(value: JsonValue?): Boolean = when (value) {
        is JsonValue.Int64, is JsonValue.UInt64 -> true
        is JsonValue.Number -> truncate(value.value) == value.value
        else -> false
    }

    private fun isFileEntry(value: JsonValue): Boolean {
        val entry = value.fields ?: return false
        return entry["path"] is JsonValue.Text && entry["sha256"] is JsonValue.Text && isInteger(entry["bytes"])
    }
}
