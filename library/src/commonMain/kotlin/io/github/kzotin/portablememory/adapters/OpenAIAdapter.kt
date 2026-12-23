package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.ClaimClass
import io.github.kzotin.portablememory.JsonValue
import io.github.kzotin.portablememory.MemCodec
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.fields
import io.github.kzotin.portablememory.internal.CodePointOrder
import io.github.kzotin.portablememory.internal.Timestamps
import io.github.kzotin.portablememory.items
import io.github.kzotin.portablememory.text
import io.github.kzotin.portablememory.textOrNull
import kotlinx.serialization.SerializationException
import kotlin.math.floor
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Maps a ChatGPT data export (`conversations.json`) to episodes: one for each turn of the user
 * or the assistant that has text. It also reads a plain list of saved memories.
 *
 * Data without a field in an episode goes to `metadata` as `openai_<key>`.
 */
public object OpenAIAdapter {
    // The export does not name the account, so the user is always `user:owner`.
    private val asserters = mapOf("user" to "user:owner", "assistant" to "agent:chatgpt")

    /** The times that a bundle can contain: from 0001-01-01T00:00:00Z to 9999-12-31T23:59:59Z. */
    private val validSeconds = -62_135_596_800.0..253_402_300_799.0

    /**
     * @param json an array of conversations, one conversation, an object with `conversations`, or a
     *   list of saved memories
     * @param now the time of turns and memories without a time of their own
     * @throws SerializationException when [json] is not JSON
     */
    public fun parseEpisodes(json: String, now: Instant = Clock.System.now()): List<PortableEpisode> {
        val root = MemCodec.parse(json)
        return conversations(root)?.flatMap { turns(it, now) }
            ?: savedMemories(root).mapNotNull { savedMemory(it, now) }
    }

    /** The conversations in the export, or `null` when it is a list of saved memories. */
    private fun conversations(root: JsonValue): List<Map<String, JsonValue>>? {
        fun List<JsonValue>.conversations() = mapNotNull { it.fields }.filter { it["mapping"].fields != null }
        val fields = root.fields ?: return root.items?.conversations()?.ifEmpty { null }
        return if (fields["mapping"].fields != null) listOf(fields) else fields["conversations"].items?.conversations()
    }

    private fun savedMemories(root: JsonValue): List<JsonValue> =
        root.items ?: listOf("memories", "results", "data").firstNotNullOfOrNull { root.fields?.get(it).items }.orEmpty()

    private class Turn(val node: String, val message: Map<String, JsonValue>, val role: String, val text: String) {
        val created: Double? = seconds(message["create_time"])
    }

    private fun turns(conversation: Map<String, JsonValue>, now: Instant): List<PortableEpisode> =
        conversation["mapping"].fields.orEmpty()
            .mapNotNull { (node, value) -> turn(node, value) }
            // The answers that the user regenerated stay. Turns without a time go last.
            .sortedWith(compareBy<Turn> { it.created ?: Double.POSITIVE_INFINITY }.thenBy(CodePointOrder) { it.node })
            .map { episode(it, conversation, now) }

    private fun turn(node: String, value: JsonValue): Turn? {
        val message = value.fields?.get("message").fields ?: return null
        val role = message["author"].fields?.get("role").text
        if (role == null || role !in asserters) return null
        if (message["metadata"].fields?.get("is_visually_hidden_from_conversation") == JsonValue.Bool(true)) return null
        val content = message["content"].fields ?: return null
        val parts = content["parts"].items
        // Images and files are parts too, but they are not strings.
        val text = (if (parts != null) parts.mapNotNull { it.text }.joinToString("\n") else content["text"].text.orEmpty()).trim()
        return if (text.isEmpty()) null else Turn(node, message, role, text)
    }

    private fun episode(turn: Turn, conversation: Map<String, JsonValue>, now: Instant): PortableEpisode {
        val message = turn.message
        val id = message.textOrNull("id")
        val conversationID = conversation.textOrNull("conversation_id") ?: conversation.textOrNull("id")
        val created = instant(turn.created)
        val metadata = buildMap {
            putText("openai_conversation_id", conversationID)
            putText("openai_conversation_title", conversation["title"].text)
            putText("openai_message_id", id)
            putText("openai_role", turn.role)
            putText("openai_model", message["metadata"].fields?.get("model_slug").text)
            putText("openai_recipient", message["recipient"].text.takeIf { it != "all" })
            putText("openai_create_time", created?.let(Timestamps::format))
        }
        return adapterEpisode(
            id = id,
            text = turn.text,
            summary = turn.text,
            eventTime = created ?: now,
            mentionTime = instant(seconds(message["update_time"])) ?: created ?: now,
            ingestionTime = created ?: now,
            sourceType = "chat",
            sourceID = message["id"].text,
            metadata = metadata,
            claimClass = ClaimClass.OBSERVED,
            assertedBy = asserters[turn.role],
            contextID = conversationID,
            speaker = turn.role,
        )
    }

    private fun savedMemory(item: JsonValue, now: Instant): PortableEpisode? {
        val text = item.text ?: item.fields?.firstText("memory", "content", "text")
        if (text.isNullOrBlank()) return null
        val id = item.fields?.textOrNull("id")
        return adapterEpisode(
            id = id,
            text = text,
            summary = text,
            eventTime = now,
            mentionTime = now,
            ingestionTime = now,
            sourceType = "note",
            sourceID = item.fields?.get("id").text,
            metadata = buildMap {
                put("openai_source", "memory")
                putText("openai_memory_id", id)
            },
            // The assistant wrote this note about the user.
            claimClass = ClaimClass.ASSERTED,
            assertedBy = "agent:chatgpt",
        )
    }

    private fun seconds(value: JsonValue?): Double? = when (value) {
        is JsonValue.Int64 -> value.value.toDouble()
        is JsonValue.UInt64 -> value.value.toDouble()
        is JsonValue.Number -> value.value
        else -> null
    }

    private fun instant(seconds: Double?): Instant? {
        if (seconds == null || seconds !in validSeconds) return null
        val whole = floor(seconds)
        return Instant.fromEpochSeconds(whole.toLong(), ((seconds - whole) * 1e9).toLong())
    }
}
