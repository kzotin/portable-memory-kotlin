package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.JsonValue
import io.github.kzotin.portablememory.MemCodec
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.internal.Timestamps
import io.github.kzotin.portablememory.internal.takeCodePoints
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** An episode with the values that all adapters share. */
internal fun adapterEpisode(
    id: String?,
    text: String,
    summary: String,
    eventTime: Instant,
    mentionTime: Instant,
    ingestionTime: Instant,
    sourceType: String,
    sourceID: String?,
    metadata: Map<String, String>,
    claimClass: String,
    assertedBy: String?,
    actors: List<String> = emptyList(),
    contextID: String? = null,
    categories: List<String> = emptyList(),
    expirationDate: Instant? = null,
    speaker: String? = null,
) = PortableEpisode(
    id = id ?: randomID(),
    eventTime = eventTime,
    mentionTime = mentionTime,
    ingestionTime = ingestionTime,
    sourceType = sourceType,
    sourceID = sourceID,
    actors = actors,
    summary = summary.takeCodePoints(SUMMARY_LENGTH),
    details = text,
    sensitivity = "low",
    metadata = metadata,
    contextID = contextID,
    categories = categories,
    importance = 0.5,
    confidence = 0.7,
    lifecycleState = "HOT",
    extractionState = "done",
    accessCount = 0,
    pinned = false,
    expirationDate = expirationDate,
    vaultRefs = emptyList(),
    speaker = speaker,
    claimClass = claimClass,
    assertedBy = assertedBy,
)

private const val SUMMARY_LENGTH = 120

@OptIn(ExperimentalUuidApi::class)
private fun randomID(): String = "ep_" + Uuid.random().toHexString().take(16)

/** Adds a value that is not `null` and not empty. */
internal fun MutableMap<String, String>.putText(key: String, value: String?) {
    if (!value.isNullOrEmpty()) put(key, value)
}

/** The text of a field that is not empty. */
internal fun Map<String, JsonValue>.nonEmptyText(key: String): String? =
    (get(key) as? JsonValue.Text)?.value?.ifEmpty { null }

/** The first of the fields that has text, also when that text is empty. */
internal fun Map<String, JsonValue>.firstText(vararg keys: String): String? =
    keys.firstNotNullOfOrNull { (get(it) as? JsonValue.Text)?.value }

/** A foreign value as metadata. The reference SDKs write booleans as `1` and `0`. */
internal fun JsonValue.metadataText(): String = when (this) {
    is JsonValue.Text -> value
    is JsonValue.Bool -> if (value) "1" else "0"
    else -> MemCodec.line(this)
}

/**
 * Reads the timestamps of other products. A date without a time is midnight UTC, and a time
 * without a zone is UTC.
 */
internal fun foreignTime(text: String?): Instant? = text?.let {
    Timestamps.parse(it) ?: Timestamps.parse(it + "Z") ?: Timestamps.parse(it + "T00:00:00Z")
}
