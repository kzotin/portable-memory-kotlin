@file:UseSerializers(InstantSerializer::class)

package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.InstantSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlin.time.Instant

/** Constants of the on-disk format. */
public object MemFormat {
    /** The version of the on-disk format, not of this library. Bundles 1.0 and 1.1 stay valid. */
    public const val VERSION: String = "1.2.0"

    /** The specification that a bundle follows (`manifest.specURL`). */
    public const val SPEC_URL: String =
        "https://github.com/MacPaw/portable-memory/blob/main/Spec/portable-memory-spec.md"

    /** The usual suffix of a bundle folder. */
    public const val BUNDLE_SUFFIX: String = "mem"
}

/**
 * The native record kinds. A bundle keeps each kind in `items/<wireName>.jsonl`.
 * Other kinds are foreign: the library carries their lines unchanged.
 */
@Serializable
public enum class MemKind(public val wireName: String) {
    /** An event with a time. The basic unit of memory in all products. */
    @SerialName("episode") EPISODE("episode"),

    /** A node of the knowledge graph. */
    @SerialName("entity") ENTITY("entity"),

    /** A relation between two entities, with the time when it was true. */
    @SerialName("edge") EDGE("edge"),

    /** A subject, a predicate and an object, derived from an episode. */
    @SerialName("fact") FACT("fact"),

    /** A link between two facts. */
    @SerialName("factLink") FACT_LINK("factLink"),

    /** A link between two episodes. */
    @SerialName("episodeLink") EPISODE_LINK("episodeLink"),

    /** A reference to a file or document. The parent of chunks. */
    @SerialName("resource") RESOURCE("resource"),

    /** A part of a resource. */
    @SerialName("chunk") CHUNK("chunk"),

    /** A profile block that is always in the context of the assistant. */
    @SerialName("core") CORE("core"),

    /** A routine that the user defined. */
    @SerialName("procedure") PROCEDURE("procedure"),

    /** A scope, such as a project or a team. */
    @SerialName("context") CONTEXT("context"),

    /** A group of entities. */
    @SerialName("community") COMMUNITY("community"),

    /** A memory category. */
    @SerialName("category") CATEGORY("category"),

    /** A setting of the user: a key and a value. */
    @SerialName("preference") PREFERENCE("preference"),

    /** A reference to a secret. It never contains the secret, in any form. */
    @SerialName("secretRef") SECRET_REF("secretRef"),
    ;

    public companion object {
        /** The order of an import. Parents come before children, so references resolve. */
        public val importOrder: List<MemKind> = listOf(
            CONTEXT, CATEGORY, PREFERENCE, CORE,
            ENTITY, EPISODE, RESOURCE, CHUNK,
            EDGE, FACT, FACT_LINK, EPISODE_LINK,
            PROCEDURE, COMMUNITY, SECRET_REF,
        )

        private val byWireName = entries.associateBy { it.wireName }

        /** The kind with this JSON name, or `null` for a foreign kind. */
        public fun fromWireName(name: String): MemKind? = byWireName[name]
    }
}

/** Whether a bundle has all records, or only the changes since a time. */
@Serializable
public enum class ExportMode {
    @SerialName("full") FULL,
    @SerialName("incremental") INCREMENTAL,
}

/** The conformance levels (spec §8). The badge needs [L2]. */
@Serializable
public enum class ConformanceLevel {
    /** Export: a valid bundle with correct checksums. */
    L0,

    /** Import: a merge without loss that can run again without a change. */
    L1,

    /** Deletion: a tombstone removes the target and all that came from it. */
    L2,

    /** Governance: audit trail, Evidence Pack, signed tombstones. */
    L3,
}

/** The path, hash and size of one data file. */
@Serializable
public data class MemFileEntry(
    /** The path in the bundle, for example `items/episode.jsonl`. */
    val path: String,
    /** Lowercase hex. */
    val sha256: String,
    val bytes: Long,
)

/** The earliest and latest `eventTime` of the episodes in a bundle (format 1.1). */
@Serializable
public data class MemCoverage(val from: Instant, val to: Instant)

/** `manifest.json`: what a bundle contains, and the hashes that prove its integrity. */
@Serializable
public data class MemManifest(
    val format: String,
    /** `<vendor>/<version>` of the app that wrote the bundle. */
    val generator: String,
    val conformanceLevel: ConformanceLevel,
    val createdAt: Instant,
    val exportMode: ExportMode,
    /** The start of an incremental export. */
    val since: Instant? = null,
    /** The schema version of the source store. */
    val schemaVersion: Long,
    val embeddingModel: String,
    val embeddingDim: Long,
    /** When this is `false`, the receiver makes its own embeddings from the text. */
    val embeddingsIncluded: Boolean,
    val capabilities: List<String>,
    /** Records per kind. Foreign kinds, `tombstone` and `audit` count too. */
    val counts: Map<String, Long>,
    /** The data files. `manifest.json`, `CHECKSUMS` and `manifest.sig` are not in this list. */
    val files: List<MemFileEntry>,
    /** Since format 1.1, as are the three fields that follow. */
    val specURL: String? = null,
    /** Absent when the bundle has no episodes. */
    val coverage: MemCoverage? = null,
    /** The context ids that the records use, sorted. Absent when there are none. */
    val scopes: List<String>? = null,
    /** The SHA-256 of `CHECKSUMS`: one hash for the whole bundle. */
    val bundleDigest: String? = null,
)

/** Limits for bundles from an unknown source. */
public object MemLimits {
    /** The largest file that the library reads into memory by default: 256 MiB. */
    public const val DEFAULT_MAX_FILE_BYTES: Long = 256L * 1024 * 1024
}
