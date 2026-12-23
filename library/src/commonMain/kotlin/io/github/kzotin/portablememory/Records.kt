@file:UseSerializers(InstantSerializer::class)

package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.InstantSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlin.time.Instant

// One data class per kind. A property has the name of its JSON key.
// Fields such as `sourceType` are plain strings, so a value of another vendor survives.

/**
 * The known values of `claimClass` (RFC-0003). The field is an open string: keep a value that
 * you do not know.
 */
public object ClaimClass {
    /** A person or an authoritative source said it. */
    public const val ASSERTED: String = "asserted"

    /** The system recorded it when it happened. */
    public const val OBSERVED: String = "observed"

    /** A model or a rule derived it. */
    public const val INFERRED: String = "inferred"

    /** It replaces two or more older records. */
    public const val MERGED: String = "merged"

    /** An adapter brought it in, and the source does not say more. */
    public const val IMPORTED: String = "imported"

    public val all: Set<String> = setOf(ASSERTED, OBSERVED, INFERRED, MERGED, IMPORTED)
}

/** A record of one of the native kinds. */
public sealed interface PortableRecord

/** A record with its own id: every kind except `factLink`, `episodeLink`, `preference` and `category`. */
public sealed interface PortableIdentified : PortableRecord {
    public val id: String
}

/** Typed provenance (format 1.2, RFC-0003). An absent field means "not specified". */
public sealed interface PortableClaim : PortableIdentified {
    /** How the record came to be. See [ClaimClass]. */
    public val claimClass: String?

    /** Who stands behind the claim, as `<type>:<id>`, for example `agent:claude`. */
    public val assertedBy: String?

    /** The ids of the records that a `merged` record replaces. */
    public val mergedFrom: List<String>?
}

/** An event with a time: the basic unit of memory. */
@Serializable
public data class PortableEpisode(
    override val id: String,
    /** When it happened. */
    val eventTime: Instant,
    /** When someone spoke about it. */
    val mentionTime: Instant,
    /** When the system stored it. */
    val ingestionTime: Instant,
    val sourceType: String,
    val sourceID: String? = null,
    val actors: List<String>,
    val summary: String,
    val details: String,
    val sensitivity: String,
    val deletedAt: Instant? = null,
    val metadata: Map<String, String>,
    val contextID: String? = null,
    val categories: List<String>,
    val importance: Double,
    val confidence: Double,
    val lifecycleState: String,
    val extractionState: String,
    val lastAccessed: Instant? = null,
    val accessCount: Long,
    val pinned: Boolean,
    val expirationDate: Instant? = null,
    val vaultRefs: List<String>,
    val speaker: String? = null,
    override val claimClass: String? = null,
    override val assertedBy: String? = null,
    override val mergedFrom: List<String>? = null,
) : PortableClaim

/** A node of the knowledge graph: a person, a place, a project. */
@Serializable
public data class PortableEntity(
    override val id: String,
    val type: String,
    val canonicalName: String,
    val aliases: List<String>,
    val summary: String,
    val sensitivity: String,
    val updatedAt: Instant,
    override val claimClass: String? = null,
    override val assertedBy: String? = null,
    override val mergedFrom: List<String>? = null,
) : PortableClaim

/** A relation between two entities. An update adds a new edge and closes the old one. */
@Serializable
public data class PortableEdge(
    override val id: String,
    val srcEntityID: String,
    val dstEntityID: String,
    val edgeType: String,
    val tValidFrom: Instant,
    val tValidTo: Instant? = null,
    val ingestionTime: Instant,
    val confidence: Double,
    val evidenceEpisodeIDs: List<String>,
    val supersededBy: String? = null,
    override val claimClass: String? = null,
    override val assertedBy: String? = null,
    override val mergedFrom: List<String>? = null,
) : PortableClaim

/** A subject, a predicate and an object, derived from an episode. */
@Serializable
public data class PortableFact(
    override val id: String,
    val episodeID: String,
    val subject: String,
    val predicate: String,
    /** The JSON key is `object`, which is a Kotlin keyword. */
    @SerialName("object") val obj: String,
    val text: String,
    val eventTime: Instant? = null,
    val tValidFrom: Instant,
    val tValidTo: Instant? = null,
    val supersededBy: String? = null,
    val confidence: Double,
    val importance: Double,
    val speaker: String? = null,
    val reconciledAt: Instant? = null,
    val lastReinforcedAt: Instant? = null,
    val prunedAt: Instant? = null,
    val createdAt: Instant,
    override val claimClass: String? = null,
    override val assertedBy: String? = null,
    override val mergedFrom: List<String>? = null,
) : PortableClaim

/** A link between two facts, for example `evidence_of`. */
@Serializable
public data class PortableFactLink(
    val srcFactID: String,
    val dstFactID: String,
    val linkType: String,
    val createdAt: Instant,
) : PortableRecord

/** A link between two episodes. */
@Serializable
public data class PortableEpisodeLink(
    val srcEpisodeID: String,
    val dstEpisodeID: String,
    val linkType: String,
    val weight: Double,
) : PortableRecord

/** A reference to a file or document. */
@Serializable
public data class PortableResource(
    override val id: String,
    val uri: String,
    val mimeType: String,
    val contentHash: String,
    val title: String,
    val summary: String,
    val created: Instant,
    val modified: Instant,
) : PortableIdentified

/** A part of a resource. */
@Serializable
public data class PortableChunk(
    override val id: String,
    val resourceID: String,
    val position: Long,
    val text: String,
    val sensitivity: String,
    val contextPrefix: String? = null,
) : PortableIdentified

/** A profile block, for example with the id `human` or `persona`. */
@Serializable
public data class PortableCore(
    override val id: String,
    val content: String,
    val charBudget: Long,
    val version: Long,
) : PortableIdentified

/** A routine that the user defined. */
@Serializable
public data class PortableProcedure(
    override val id: String,
    val name: String,
    val triggerPattern: String,
    val steps: List<String>,
    val successCount: Long,
    val failureCount: Long,
    val lastUsed: Instant? = null,
    val enabled: Boolean,
) : PortableIdentified

/** A scope, such as a project or a team. */
@Serializable
public data class PortableContext(
    override val id: String,
    val label: String,
    val parentID: String? = null,
    val archived: Boolean,
    val createdAt: Instant,
) : PortableIdentified

/** A group of entities. */
@Serializable
public data class PortableCommunity(
    override val id: String,
    val label: String,
    val summary: String,
    val memberEntityIDs: List<String>,
) : PortableIdentified

/** A memory category. Its name is its key. */
@Serializable
public data class PortableCategory(val name: String, val description: String) : PortableRecord

/** A setting of the user. */
@Serializable
public data class PortablePreference(val key: String, val value: String) : PortableRecord

/**
 * A reference to a secret in a vault. It never contains the secret, as plain text or encrypted
 * (spec §7). [preview] is a masked hint only, for example the last four characters.
 */
@Serializable
public data class PortableSecretRef(
    override val id: String,
    val label: String,
    val sensitivity: String,
    val category: String,
    val preview: String,
    /** How the vault protects the value. Not the value. */
    val encryptionMetadata: String,
    val createdAt: Instant,
    val lastAccessed: Instant? = null,
) : PortableIdentified

/** The result of an import. */
@Serializable
public data class MemImportReport(
    val tombstonesApplied: Long = 0,
    /** Merged records per kind. */
    val applied: Map<String, Long> = emptyMap(),
    /** Always 0 here. The library cannot see that a host already had a record. */
    val skippedIdempotent: Long = 0,
    /** Records that a tombstone blocked. */
    val skippedTombstoned: Long = 0,
    /** Episodes that the host embedded again. */
    val reembedded: Long = 0,
    val warnings: List<String> = emptyList(),
)

internal val PortableRecord.kind: MemKind
    get() = when (this) {
        is PortableEpisode -> MemKind.EPISODE
        is PortableEntity -> MemKind.ENTITY
        is PortableEdge -> MemKind.EDGE
        is PortableFact -> MemKind.FACT
        is PortableFactLink -> MemKind.FACT_LINK
        is PortableEpisodeLink -> MemKind.EPISODE_LINK
        is PortableResource -> MemKind.RESOURCE
        is PortableChunk -> MemKind.CHUNK
        is PortableCore -> MemKind.CORE
        is PortableProcedure -> MemKind.PROCEDURE
        is PortableContext -> MemKind.CONTEXT
        is PortableCommunity -> MemKind.COMMUNITY
        is PortableCategory -> MemKind.CATEGORY
        is PortablePreference -> MemKind.PREFERENCE
        is PortableSecretRef -> MemKind.SECRET_REF
    }

internal val MemKind.serializer: KSerializer<out PortableRecord>
    get() = when (this) {
        MemKind.EPISODE -> PortableEpisode.serializer()
        MemKind.ENTITY -> PortableEntity.serializer()
        MemKind.EDGE -> PortableEdge.serializer()
        MemKind.FACT -> PortableFact.serializer()
        MemKind.FACT_LINK -> PortableFactLink.serializer()
        MemKind.EPISODE_LINK -> PortableEpisodeLink.serializer()
        MemKind.RESOURCE -> PortableResource.serializer()
        MemKind.CHUNK -> PortableChunk.serializer()
        MemKind.CORE -> PortableCore.serializer()
        MemKind.PROCEDURE -> PortableProcedure.serializer()
        MemKind.CONTEXT -> PortableContext.serializer()
        MemKind.COMMUNITY -> PortableCommunity.serializer()
        MemKind.CATEGORY -> PortableCategory.serializer()
        MemKind.PREFERENCE -> PortablePreference.serializer()
        MemKind.SECRET_REF -> PortableSecretRef.serializer()
    }

/** The canonical line of a record, without foreign fields and without a newline. */
@Suppress("UNCHECKED_CAST") // `kind` and `serializer` name the same class.
internal fun PortableRecord.nativeLine(): String = MemCodec.line(kind.serializer as KSerializer<PortableRecord>, this)
