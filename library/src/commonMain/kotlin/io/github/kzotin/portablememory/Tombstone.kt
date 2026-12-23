@file:UseSerializers(InstantSerializer::class)

package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.InstantSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlin.time.Instant

/** What a deletion removed with its target. It is the proof that the deletion reached everything. */
@Serializable
public data class DerivedRefs(
    val sentenceIDs: List<String> = emptyList(),
    val factIDs: List<String> = emptyList(),
    /** Edges that lost their last evidence. */
    val edgeIDs: List<String> = emptyList(),
    /** Entities that lost their last edge. */
    val entityIDs: List<String> = emptyList(),
    val chunkIDs: List<String> = emptyList(),
    val episodeLinkCount: Long = 0,
    /** See [Hashing.embeddingCacheKey]. */
    val embeddingCacheKeys: List<String> = emptyList(),
) {
    /** Joins the results of two deletions. */
    public operator fun plus(other: DerivedRefs): DerivedRefs = DerivedRefs(
        sentenceIDs = sentenceIDs + other.sentenceIDs,
        factIDs = factIDs + other.factIDs,
        edgeIDs = edgeIDs + other.edgeIDs,
        entityIDs = entityIDs + other.entityIDs,
        chunkIDs = chunkIDs + other.chunkIDs,
        episodeLinkCount = episodeLinkCount + other.episodeLinkCount,
        embeddingCacheKeys = embeddingCacheKeys + other.embeddingCacheKeys,
    )
}

@Serializable
public enum class TombstoneOp {
    /** Remove the target and all that came from it. */
    @SerialName("delete") DELETE,

    /** As [DELETE], and also purge the content text. */
    @SerialName("redact") REDACT,
}

/**
 * The record of a deletion (spec §5). An import applies all tombstones before it adds a record,
 * so an old bundle cannot bring deleted content back.
 *
 * Tombstones travel with every bundle. Keep personal data out of [reason] and [actor].
 */
@Serializable
public data class Tombstone(
    val id: String,
    val op: TombstoneOp,
    /** The JSON name of the target's kind. It can be a foreign kind. */
    val targetKind: String,
    val targetID: String,
    val deletedAt: Instant,
    val reason: String? = null,
    val actor: String,
    val derived: DerivedRefs,
    /** An Ed25519 token over this record without this field (spec §1.3). */
    val signature: String? = null,
)

/** One line of the audit trail, `audit/log.jsonl`. */
@Serializable
public data class PortableAuditRecord(
    val ts: Instant,
    val actor: String,
    val op: String,
    val targetID: String,
    val reason: String? = null,
)
