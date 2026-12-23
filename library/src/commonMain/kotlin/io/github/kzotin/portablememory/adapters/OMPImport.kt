package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.ClaimClass
import io.github.kzotin.portablememory.DerivedRefs
import io.github.kzotin.portablememory.Hashing
import io.github.kzotin.portablememory.Interop
import io.github.kzotin.portablememory.JsonValue
import io.github.kzotin.portablememory.MemCodec
import io.github.kzotin.portablememory.MemKind
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.PortableIdentified
import io.github.kzotin.portablememory.StoreInfo
import io.github.kzotin.portablememory.Tombstone
import io.github.kzotin.portablememory.TombstoneOp
import io.github.kzotin.portablememory.fields
import io.github.kzotin.portablememory.importRecord
import io.github.kzotin.portablememory.internal.InMemoryStore
import io.github.kzotin.portablememory.internal.Timestamps
import io.github.kzotin.portablememory.items
import io.github.kzotin.portablememory.serializer
import io.github.kzotin.portablememory.text
import io.github.kzotin.portablememory.textOrNull
import kotlinx.serialization.SerializationException
import okio.Path
import kotlin.time.Instant

/** Collects the objects of an OMP export in [store]. */
internal class OMPImport(private val manifest: Map<String, JsonValue>, generator: String?) {
    val store = InMemoryStore(if (generator == null) StoreInfo() else StoreInfo(generator))
    private val origin = manifest["origin"].text
    private val native = mutableMapOf<String, Long>()
    private val warnings = mutableListOf<String>()
    private var foreign = 0L
    private var passthrough = 0L

    fun report(outBundle: Path) =
        OMPImportReport(outBundle, origin, native, foreign, passthrough, store.tombstones.size.toLong(), warnings)

    suspend fun add(memories: List<Map<String, JsonValue>>) {
        val (deleted, live) = memories.partition { it["tombstone"] == JsonValue.Bool(true) }
        for (memory in deleted) store.applyTombstone(tombstone(memory))
        val gone = store.tombstonedTargetIDs()
        for (memory in live) {
            val identifier = memory["identifier"].text
            val body = memory["body"].text
            if (identifier == null || body == null) {
                warnings += "memory without a string identifier or body skipped"
            } else if (!addNative(memory, identifier, body, gone)) {
                val (episode, ext) = episode(memory, identifier, body)
                if (episode.id in gone) continue
                store.importEpisode(episode, ext)
                foreign++
            }
        }
    }

    /** Returns `false` when the memory must become an episode. */
    private suspend fun addNative(memory: Map<String, JsonValue>, identifier: String, body: String, gone: Set<String>): Boolean {
        val name = kindName(memory) ?: return false
        val kind = MemKind.fromWireName(name) ?: return addPassthrough(name, identifier, body)
        val record = try {
            MemCodec.decode(kind.serializer, body)
        } catch (_: SerializationException) {
            warnings += "$identifier: body does not decode as $name; kept as an episode"
            return false
        }
        if (record is PortableIdentified && record.id in gone) return true
        store.importRecord(record, Interop.extractExt(kind, body))
        native[name] = (native[name] ?: 0) + 1
        return true
    }

    private suspend fun addPassthrough(kind: String, identifier: String, body: String): Boolean {
        val line = if ('\n' in body || body.isBlank()) oneLine(body) else body
        if (line == null) {
            warnings += "$identifier: body is not one line of JSON; kept as an episode"
            return false
        }
        store.storePassthrough(kind, store.exportPassthroughLines(kind) + line)
        passthrough++
        return true
    }

    private fun oneLine(body: String): String? = try {
        MemCodec.line(MemCodec.parse(body))
    } catch (_: SerializationException) {
        null
    }

    /** The portable kind that a memory declares, or `null` for a memory of another system. */
    private fun kindName(memory: Map<String, JsonValue>): String? {
        val schema = memory["body_schema"].text
        val tags = memory["tags"].items.orEmpty().mapNotNull { it.text }
        val name = when {
            schema != null && schema.startsWith(OMPAdapter.SCHEMA_BASE) && schema.endsWith(SCHEMA_SUFFIX) ->
                schema.removePrefix(OMPAdapter.SCHEMA_BASE).removeSuffix(SCHEMA_SUFFIX)
            "portable-memory" in tags && memory["media_type"].text == JSON_MEDIA_TYPE ->
                tags.firstOrNull { it.startsWith("kind:") }?.removePrefix("kind:")
            else -> null
        }
        return name?.takeIf(::isPlainKindName)
    }

    /** The same memory always gets the same id, so a second import adds nothing. */
    private fun localID(origin: String?, identifier: String): String =
        "omp_" + Hashing.sha256Hex("${origin.orEmpty()}\n$identifier").take(24)

    private fun episode(memory: Map<String, JsonValue>, identifier: String, body: String): Pair<PortableEpisode, String> {
        val memoryOrigin = memory["origin"].text ?: origin
        val created = time(memory, "created_at") ?: time(manifest, "exported_at") ?: Instant.fromEpochSeconds(0)
        val claim = claim(memory, memoryOrigin)
        val metadata = buildMap {
            put("omp_identifier", identifier)
            putText("omp_origin", memoryOrigin)
            for (key in listOf("path", "media_type", "protocol_version", "checksum")) putText("omp_$key", memory[key].text)
            putText("omp_exported_at", manifest["exported_at"].text)
            memory["version"]?.takeIf { it != JsonValue.Null }?.let { put("omp_version", it.text ?: MemCodec.line(it)) }
        }
        val episode = adapterEpisode(
            id = localID(memoryOrigin, identifier),
            text = body,
            summary = memory.textOrNull("title") ?: body.substringBefore('\n'),
            eventTime = time(memory, "valid_from") ?: created,
            mentionTime = time(memory, "updated_at") ?: created,
            ingestionTime = created,
            sourceType = "note",
            sourceID = identifier,
            metadata = metadata,
            claimClass = claim.claimClass,
            assertedBy = claim.assertedBy,
            mergedFrom = claim.mergedFrom,
            categories = memory["tags"].items.orEmpty().mapNotNull { it.text },
            expirationDate = time(memory, "valid_until"),
        )
        val withOrigin = if (memoryOrigin.isNullOrEmpty() || "origin" in memory) memory else memory + ("origin" to memoryOrigin.json)
        return episode to MemCodec.line(jsonObject(EXT_OMP to JsonValue.Object(withOrigin - "body")))
    }

    private fun time(fields: Map<String, JsonValue>, key: String): Instant? = foreignTime(fields[key].text)

    private fun objects(memory: Map<String, JsonValue>, key: String) = memory[key].items.orEmpty().mapNotNull { it.fields }

    private class Claim(val claimClass: String?, val assertedBy: String?, val mergedFrom: List<String>?)

    /** Who stands behind a memory, and how they know it. Unknown stays `null`. */
    private fun claim(memory: Map<String, JsonValue>, memoryOrigin: String?): Claim {
        val contributors = objects(memory, "provenance")
        val sources = objects(memory, "links").filter { it["rel"].text == "derived_from" }
        val human = contributors.firstOrNull { it["kind"].text == "human" }
        val evidence = objects(memory, "evidence").firstNotNullOfOrNull { claimClasses[it["relation"].text] }
        val claimClass = when {
            evidence != null -> evidence
            sources.isNotEmpty() -> ClaimClass.MERGED
            contributors.any { it["contribution"].text == "imported" } -> ClaimClass.IMPORTED
            human != null -> ClaimClass.ASSERTED
            // An agent or a system wrote it, and nothing says from what.
            contributors.isNotEmpty() -> ClaimClass.IMPORTED
            else -> null
        }
        val principal = human?.takeIf { claimClass == ClaimClass.ASSERTED } ?: contributors.firstOrNull()
        val merged = if (claimClass != ClaimClass.MERGED) emptyList() else sources.mapNotNull { link ->
            link["target"].text?.let { localID(link["origin"].text ?: memoryOrigin, it) }
        }
        return Claim(claimClass, principal?.let(::principalID), merged.ifEmpty { null })
    }

    private fun principalID(contributor: Map<String, JsonValue>): String? {
        val id = contributor.textOrNull("id") ?: return null
        if (':' in id && id.substringBefore(':') in contributorKinds) return id
        val type = when (val kind = contributor["kind"].text) {
            "human" -> "user"
            "agent" -> kind
            else -> "system"
        }
        return "$type:$id"
    }

    private fun tombstone(memory: Map<String, JsonValue>): Tombstone {
        val identifier = memory["identifier"].text.orEmpty()
        val kind = MemKind.fromWireName(identifier.substringBefore(':')).takeIf { ':' in identifier }
        val time = time(memory, "forgotten_at") ?: time(memory, "created_at") ?: Instant.fromEpochSeconds(0)
        val seed = "${origin.orEmpty()}\n$identifier\n${Timestamps.format(time)}"
        return Tombstone(
            id = memory.textOrNull(EXTENSION + "tombstone_id") ?: ("omp_ts_" + Hashing.sha256Hex(seed).take(16)),
            op = if (memory[EXTENSION + "op"].text == "redact") TombstoneOp.REDACT else TombstoneOp.DELETE,
            targetKind = (kind ?: MemKind.EPISODE).wireName,
            targetID = if (kind != null) identifier.substringAfter(':') else localID(origin, identifier),
            deletedAt = time,
            reason = memory["reason"].text ?: memory[EXTENSION + "reason"].text,
            actor = objects(memory, "provenance").firstNotNullOfOrNull { it.textOrNull("id") } ?: "omp",
            derived = derived(memory[EXTENSION + "derived"]),
        )
    }

    private fun derived(value: JsonValue?): DerivedRefs = try {
        if (value == null) DerivedRefs() else MemCodec.decode(MemCodec.line(value))
    } catch (_: SerializationException) {
        DerivedRefs()
    }

    internal companion object {
        private const val SCHEMA_SUFFIX = ".schema.json"
        private val claimClasses = relations.entries.associate { (claimClass, relation) -> relation to claimClass }
        private val plainName = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}")

        /** The name comes from untrusted input and becomes a file name, so it must be plain. */
        fun isPlainKindName(name: String): Boolean = plainName.matches(name)
    }
}
