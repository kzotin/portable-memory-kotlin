package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.ClaimClass
import io.github.kzotin.portablememory.Hashing
import io.github.kzotin.portablememory.Interop
import io.github.kzotin.portablememory.JsonValue
import io.github.kzotin.portablememory.MemCodec
import io.github.kzotin.portablememory.MemKind
import io.github.kzotin.portablememory.MemManifest
import io.github.kzotin.portablememory.PortableCategory
import io.github.kzotin.portablememory.PortableChunk
import io.github.kzotin.portablememory.PortableClaim
import io.github.kzotin.portablememory.PortableCommunity
import io.github.kzotin.portablememory.PortableContext
import io.github.kzotin.portablememory.PortableCore
import io.github.kzotin.portablememory.PortableEdge
import io.github.kzotin.portablememory.PortableEntity
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.PortableEpisodeLink
import io.github.kzotin.portablememory.PortableFact
import io.github.kzotin.portablememory.PortableFactLink
import io.github.kzotin.portablememory.PortablePreference
import io.github.kzotin.portablememory.PortableProcedure
import io.github.kzotin.portablememory.PortableRecord
import io.github.kzotin.portablememory.PortableResource
import io.github.kzotin.portablememory.PortableSecretRef
import io.github.kzotin.portablememory.Tombstone
import io.github.kzotin.portablememory.fields
import io.github.kzotin.portablememory.internal.BundleLayout
import io.github.kzotin.portablememory.internal.CodePointOrder
import io.github.kzotin.portablememory.internal.Timestamps
import io.github.kzotin.portablememory.internal.recordLines
import io.github.kzotin.portablememory.internal.takeCodePoints
import io.github.kzotin.portablememory.items
import io.github.kzotin.portablememory.kind
import io.github.kzotin.portablememory.nativeLine
import io.github.kzotin.portablememory.serializer
import io.github.kzotin.portablememory.text
import io.github.kzotin.portablememory.textOrNull
import okio.ByteString
import kotlin.time.Instant

/**
 * Builds the OMP objects of a valid bundle.
 *
 * @param read gives the bytes of a file that the manifest lists
 */
internal class OMPExport(private val manifest: MemManifest, private val origin: String, read: (String) -> ByteString) {
    val memories = mutableListOf<JsonValue.Object>()

    /** Objects per kind. */
    val counts = mutableMapOf<String, Long>()

    /** The `created_at` of records without a time. */
    private val bundleTime = Timestamps.format(manifest.createdAt)

    // Links between records. The key is the OMP identifier of the record that shows the link.
    private val supersedes = mutableMapOf<String, MutableList<JsonValue>>()
    private val linked = mutableMapOf<String, MutableList<JsonValue>>()

    private class Row(val record: PortableRecord, val line: String) {
        val kind = record.kind.wireName
        val key = Interop.extKey(record, record.nativeLine())
        val identifier = "$kind:$key"
    }

    init {
        val paths = manifest.files.map { it.path }
        fun lines(path: String) = if (path in paths) read(path).recordLines().map { it.trim() } else emptyList()

        // A receiver that applies the objects in this order never brings a deleted record back.
        for (line in lines(BundleLayout.TOMBSTONES)) add("tombstone", tombstone(MemCodec.decode<Tombstone>(line)))

        val rows = MemKind.importOrder.flatMap { kind ->
            lines(BundleLayout.items(kind.wireName)).map { Row(MemCodec.decode(kind.serializer, it), it) }
        }
        rows.forEach(::index)
        for (row in rows) add(row.kind, restored(row) ?: memory(row))

        val streams = paths.filter { it.startsWith("items/") && it.endsWith(BundleLayout.LINES) }
        for (path in streams.sortedWith(CodePointOrder)) {
            val kind = path.removePrefix("items/").removeSuffix(BundleLayout.LINES)
            if (MemKind.fromWireName(kind) == null) for (line in lines(path)) add(kind, passthrough(kind, line))
        }
    }

    private fun add(kind: String, memory: JsonValue.Object) {
        memories += memory
        counts[kind] = (counts[kind] ?: 0) + 1
    }

    private fun link(target: String, relation: String): JsonValue = jsonObject("target" to target.json, "rel" to relation.json)

    private fun index(row: Row) {
        fun MutableMap<String, MutableList<JsonValue>>.append(key: String, link: JsonValue) {
            getOrPut(key) { mutableListOf() } += link
        }
        when (val record = row.record) {
            is PortableEdge -> record.supersededBy?.let { supersedes.append("edge:$it", link(row.identifier, "supersedes")) }
            is PortableFact -> record.supersededBy?.let { supersedes.append("fact:$it", link(row.identifier, "supersedes")) }
            is PortableEpisodeLink ->
                linked.append("episode:${record.srcEpisodeID}", link("episode:${record.dstEpisodeID}", "relates_to"))
            is PortableFactLink ->
                // The source is evidence of the target, so the target comes from the source.
                if (record.linkType == "evidence_of") {
                    linked.append("fact:${record.dstFactID}", link("fact:${record.srcFactID}", "derived_from"))
                } else {
                    linked.append("fact:${record.srcFactID}", link("fact:${record.dstFactID}", EXTENSION + record.linkType))
                }
            else -> {}
        }
    }

    private fun memory(row: Row): JsonValue.Object {
        val record = row.record
        val claim = record as? PortableClaim
        val times = times(record)
        val created = times.created?.let(Timestamps::format) ?: bundleTime
        val tags = listOf("portable-memory", "kind:${row.kind}") + tags(record) +
            listOfNotNull(claim?.claimClass?.ifEmpty { null }?.let { "claim:$it" })
        return withChecksum(
            jsonObject(
                "identifier" to row.identifier.json,
                "protocol_version" to OMPAdapter.PROTOCOL_VERSION.json,
                "path" to "items/${row.kind}/${row.key}.json".json,
                "media_type" to JSON_MEDIA_TYPE.json,
                "body_schema" to "${OMPAdapter.SCHEMA_BASE}${row.kind}.schema.json".json,
                "tags" to JsonValue.Array(tags.map { it.json }),
                "title" to title(record).trim().replace('\n', ' ').takeCodePoints(TITLE_LENGTH).ifEmpty { null }?.json,
                "created_at" to created.json,
                "valid_from" to times.validFrom?.let(Timestamps::format)?.json,
                "valid_until" to times.validUntil?.let(Timestamps::format)?.json,
                "updated_at" to times.updated?.takeIf { it != times.created }?.let(Timestamps::format)?.json,
                "provenance" to claim?.let { provenance(it, created) },
                "evidence" to evidence(record),
                "links" to links(row).jsonOrNull(),
                "body" to row.line.json,
            ),
        )
    }

    private class Times(
        val created: Instant? = null,
        val validFrom: Instant? = null,
        val validUntil: Instant? = null,
        val updated: Instant? = null,
    )

    private fun times(record: PortableRecord): Times = when (record) {
        is PortableEpisode -> Times(record.ingestionTime, record.eventTime, record.expirationDate)
        is PortableEntity -> Times(record.updatedAt)
        is PortableEdge -> Times(record.ingestionTime, record.tValidFrom, record.tValidTo)
        is PortableFact -> Times(record.createdAt, record.tValidFrom, record.tValidTo)
        is PortableFactLink -> Times(record.createdAt)
        is PortableContext -> Times(record.createdAt)
        is PortableSecretRef -> Times(record.createdAt)
        is PortableResource -> Times(record.created, updated = record.modified)
        else -> Times()
    }

    private fun title(record: PortableRecord): String = when (record) {
        is PortableEpisode -> record.summary.ifEmpty { record.details.substringBefore('\n') }
        is PortableEntity -> record.canonicalName
        is PortableEdge -> "${record.srcEntityID} ${record.edgeType} ${record.dstEntityID}"
        is PortableFact -> record.text.ifEmpty { "${record.subject} ${record.predicate} ${record.obj}" }
        is PortableFactLink -> "${record.srcFactID} ${record.linkType} ${record.dstFactID}"
        is PortableEpisodeLink -> "${record.srcEpisodeID} ${record.linkType} ${record.dstEpisodeID}"
        is PortableResource -> record.title
        is PortableChunk -> "${record.resourceID} #${record.position}"
        is PortableCore -> record.id
        is PortableProcedure -> record.name
        is PortableContext -> record.label
        is PortableCommunity -> record.label
        is PortableCategory -> record.name
        is PortablePreference -> record.key
        is PortableSecretRef -> record.label
    }

    private fun tags(record: PortableRecord): List<String> = when (record) {
        is PortableEpisode -> listOf("source:${record.sourceType}") + record.categories.filter { it.isNotEmpty() } +
            "sensitivity:${record.sensitivity}" + listOfNotNull(record.contextID?.ifEmpty { null }?.let { "context:$it" })
        is PortableEntity -> listOf("type:${record.type}", "sensitivity:${record.sensitivity}")
        is PortableEdge -> listOf("edge:${record.edgeType}")
        is PortableFactLink -> listOf("link:${record.linkType}")
        is PortableEpisodeLink -> listOf("link:${record.linkType}")
        is PortableChunk -> listOf("sensitivity:${record.sensitivity}")
        is PortableSecretRef -> listOf("sensitivity:${record.sensitivity}")
        else -> emptyList()
    }

    private fun provenance(record: PortableClaim, time: String): JsonValue? {
        val principal = record.assertedBy?.ifEmpty { null } ?: return null
        val type = principal.substringBefore(':')
        val contributor = jsonObject(
            "id" to principal.json,
            "kind" to (contributorKinds[type] ?: "system").json,
            "contribution" to (if (record.claimClass == ClaimClass.IMPORTED) "imported" else "authored").json,
            "name" to principal.substringAfter(':', "").takeIf { type == "model" && it.isNotEmpty() }?.json,
            "at" to time.json,
        )
        return JsonValue.Array(listOf(contributor))
    }

    private fun evidence(record: PortableRecord): JsonValue? {
        val episodes = when (record) {
            is PortableFact -> listOf(record.episodeID)
            is PortableEdge -> record.evidenceEpisodeIDs
            else -> emptyList()
        }
        val relation = relations[(record as? PortableClaim)?.claimClass] ?: "derived"
        return episodes.map { jsonObject("ref" to "episode:$it".json, "relation" to relation.json) }.jsonOrNull()
    }

    private fun links(row: Row): List<JsonValue> {
        val record = row.record
        val merged = (record as? PortableClaim)?.mergedFrom.orEmpty().map { link("${row.kind}:$it", "derived_from") }
        val own = when (record) {
            is PortableEpisode ->
                listOfNotNull(record.contextID?.ifEmpty { null }?.let { link("context:$it", EXTENSION + "in_context") })
            is PortableEdge -> listOf(record.srcEntityID, record.dstEntityID).map { link("entity:$it", "relates_to") }
            is PortableChunk -> listOf(link("resource:${record.resourceID}", "derived_from"))
            is PortableContext ->
                listOfNotNull(record.parentID?.ifEmpty { null }?.let { link("context:$it", EXTENSION + "child_of") })
            is PortableCommunity -> record.memberEntityIDs.map { link("entity:$it", "relates_to") }
            else -> emptyList()
        }
        return supersedes[row.identifier].orEmpty() + merged + own + linked[row.identifier].orEmpty()
    }

    /** The original object of a memory that [OMPImport] made an episode from, with the body of today. */
    private fun restored(row: Row): JsonValue.Object? {
        if (row.record !is PortableEpisode) return null
        val original = MemCodec.parse(row.line).fields?.get(EXT_OMP).fields ?: return null
        if (original["identifier"].text == null) return null
        val withoutOrigin = if (original["origin"].text == origin) original - "origin" else original
        return JsonValue.Object(withoutOrigin + ("body" to row.record.details.json))
    }

    private fun passthrough(kind: String, line: String): JsonValue.Object {
        val key = MemCodec.parseObjectOrNull(line)?.textOrNull("id") ?: Hashing.sha256Hex(line)
        return withChecksum(
            jsonObject(
                "identifier" to "$kind:$key".json,
                "protocol_version" to OMPAdapter.PROTOCOL_VERSION.json,
                "path" to "items/$kind/$key.json".json,
                "media_type" to JSON_MEDIA_TYPE.json,
                "tags" to JsonValue.Array(listOf("portable-memory", "kind:$kind", "passthrough").map { it.json }),
                "created_at" to bundleTime.json,
                "body" to line.json,
            ),
        )
    }

    /** The tombstone has the identity of its target, and nothing from the deleted content. */
    private fun tombstone(tombstone: Tombstone): JsonValue.Object {
        val time = Timestamps.format(tombstone.deletedAt).json
        val actor = tombstone.actor
        val actorType = if (':' in actor) actor.substringBefore(':') else if (actor == "user" || actor == "owner") "user" else "system"
        val contributor = jsonObject(
            "id" to actor.json,
            "kind" to (contributorKinds[actorType] ?: "system").json,
            "contribution" to "forgot".json,
            "at" to time,
        )
        val reason = tombstone.reason?.ifEmpty { null }
        val derived = MemCodec.parse(MemCodec.line(tombstone.derived)).fields.orEmpty()
            .filterValues { it != JsonValue.Int64(0) && it.items?.isEmpty() != true }
        return withChecksum(
            jsonObject(
                "identifier" to "${tombstone.targetKind}:${tombstone.targetID}".json,
                "protocol_version" to OMPAdapter.PROTOCOL_VERSION.json,
                "media_type" to TEXT_MEDIA_TYPE.json,
                // The creation time of the target is gone with the target.
                "created_at" to time,
                "tombstone" to JsonValue.Bool(true),
                "forgotten_at" to time,
                "provenance" to JsonValue.Array(listOf(contributor)),
                EXTENSION + "tombstone_id" to tombstone.id.json,
                EXTENSION + "op" to tombstone.op.name.lowercase().json,
                // OMP allows only these reasons.
                (if (reason in ompReasons) "reason" else EXTENSION + "reason") to reason?.json,
                EXTENSION + "derived" to if (derived.isEmpty()) null else JsonValue.Object(derived),
                "body" to "".json,
            ),
        )
    }

    private fun withChecksum(memory: JsonValue.Object) =
        JsonValue.Object(memory.fields + ("checksum" to OMPAdapter.ompChecksum(memory).json))

    private companion object {
        const val TITLE_LENGTH = 120
        val ompReasons = setOf("user_request", "legal", "retention_expiry", "error")
    }
}

/** The `claimClass` values, and their names in OMP evidence. */
internal val relations: Map<String?, String> = mapOf(
    ClaimClass.ASSERTED to "stated",
    ClaimClass.OBSERVED to "observed",
    ClaimClass.INFERRED to "inferred",
    ClaimClass.MERGED to "derived",
)
