package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.ClaimClass
import io.github.kzotin.portablememory.JsonValue
import io.github.kzotin.portablememory.MemCodec
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.fields
import io.github.kzotin.portablememory.items
import io.github.kzotin.portablememory.text
import io.github.kzotin.portablememory.textOrNull
import kotlinx.serialization.SerializationException
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Maps an export of [mem0](https://github.com/mem0ai/mem0) to episodes.
 *
 * Data without a field in an episode goes to `metadata` as `mem0_<key>`. The adapter does not
 * read the `relations` of the graph memory.
 */
public object Mem0Adapter {
    /** The keys that the mapping reads. All others go to `metadata`. */
    private val handledKeys = setOf(
        "memory", "text", "data", "role", "user_id", "agent_id", "actor_id", "run_id", "created_at", "updated_at",
        "metadata", "categories", "id", "hash", "attributed_to", "expiration_date",
    )
    private val provenanceKeys = listOf(
        "id", "hash", "role", "user_id", "agent_id", "actor_id", "run_id", "created_at", "updated_at", "attributed_to",
        "expiration_date",
    )

    /**
     * @param json a JSON array of memories, or an object with `results`, `memories` or `data`
     * @param now the time of memories without `created_at`
     * @throws SerializationException when [json] is not JSON
     */
    public fun parseEpisodes(json: String, now: Instant = Clock.System.now()): List<PortableEpisode> {
        val root = MemCodec.parse(json)
        val items = root.items ?: listOf("results", "memories", "data")
            .firstNotNullOfOrNull { key -> root.fields?.get(key).items?.takeIf { it.isNotEmpty() } }
        return items.orEmpty().mapNotNull { item -> item.fields?.let { episode(it, now) } }
    }

    private fun episode(memory: Map<String, JsonValue>, now: Instant): PortableEpisode? {
        val text = memory.firstText("memory", "text", "data")
        if (text.isNullOrBlank()) return null
        val role = memory["role"].text
        val created = foreignTime(memory["created_at"].text) ?: now
        val id = memory.textOrNull("id")
        return adapterEpisode(
            id = id,
            text = text,
            summary = text,
            eventTime = created,
            mentionTime = foreignTime(memory["updated_at"].text) ?: created,
            ingestionTime = created,
            // Only a message in a conversation has a role.
            sourceType = if (role != null) "chat" else "text",
            sourceID = memory["id"].text,
            metadata = metadata(memory),
            // An LLM extracted the memory from a conversation.
            claimClass = ClaimClass.INFERRED,
            assertedBy = "agent:mem0",
            actors = listOf("user_id", "agent_id", "actor_id").mapNotNull(memory::textOrNull),
            contextID = memory.textOrNull("run_id"),
            categories = memory["categories"].items.orEmpty().mapNotNull { it.text },
            expirationDate = foreignTime(memory["expiration_date"].text),
            speaker = role.takeIf { it == "user" || it == "assistant" },
        )
    }

    private fun metadata(memory: Map<String, JsonValue>): Map<String, String> = buildMap {
        for ((key, value) in memory["metadata"].fields.orEmpty()) {
            if (value != JsonValue.Null) put(key, value.metadataText())
        }
        for (key in provenanceKeys) putText("mem0_$key", memory[key].text)
        for ((key, value) in memory) {
            // The user's own metadata wins over an unknown key.
            if (key !in handledKeys && value != JsonValue.Null && "mem0_$key" !in this) put("mem0_$key", value.metadataText())
        }
    }
}
