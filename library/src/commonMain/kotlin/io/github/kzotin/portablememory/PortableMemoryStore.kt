package io.github.kzotin.portablememory

import kotlin.time.Instant

/** What a host says about itself in the manifest. */
public data class StoreInfo(
    /** `<vendor>/<version>`. */
    val generator: String = "portable-memory/${MemFormat.VERSION}",
    val schemaVersion: Long = 0,
    val embeddingModel: String = "",
    val embeddingDim: Long = 0,
)

/**
 * The connection between the format and the storage of a host app.
 *
 * [BundleExporter] reads from it and [BundleImporter] writes to it. The library handles the
 * files, the checksums, the order of the records and the foreign fields. The host maps its own
 * storage to the portable records, and builds its search indexes again after an import.
 *
 * Each function has a default: an empty read, or a write that does nothing. Override only the
 * kinds that your app has.
 */
public interface PortableMemoryStore {
    public suspend fun storeInfo(): StoreInfo = StoreInfo()

    // Export. Return all records. The exporter filters and sorts them.

    public suspend fun exportEpisodes(): List<PortableEpisode> = emptyList()

    /** Foreign fields of the episodes: the id of an episode to a JSON object. */
    public suspend fun exportEpisodeExt(): Map<String, String> = emptyMap()

    /**
     * Foreign fields of the [kind] records: the key of a record to a JSON object.
     * The key is the id, or for a kind without an id the hash that [Interop.extKey] returns.
     */
    public suspend fun exportExt(kind: MemKind): Map<String, String> =
        if (kind == MemKind.EPISODE) exportEpisodeExt() else emptyMap()

    public suspend fun exportEntities(): List<PortableEntity> = emptyList()
    public suspend fun exportEdges(): List<PortableEdge> = emptyList()
    public suspend fun exportFacts(): List<PortableFact> = emptyList()
    public suspend fun exportFactLinks(): List<PortableFactLink> = emptyList()
    public suspend fun exportEpisodeLinks(): List<PortableEpisodeLink> = emptyList()
    public suspend fun exportResources(): List<PortableResource> = emptyList()
    public suspend fun exportChunks(): List<PortableChunk> = emptyList()
    public suspend fun exportCoreBlocks(): List<PortableCore> = emptyList()
    public suspend fun exportProcedures(): List<PortableProcedure> = emptyList()
    public suspend fun exportContexts(): List<PortableContext> = emptyList()
    public suspend fun exportCommunities(): List<PortableCommunity> = emptyList()
    public suspend fun exportCategories(): List<PortableCategory> = emptyList()
    public suspend fun exportPreferences(): List<PortablePreference> = emptyList()
    public suspend fun exportSecretRefs(): List<PortableSecretRef> = emptyList()

    /** The tombstones with `deletedAt` at or after [since], or all of them for `null`. */
    public suspend fun exportTombstones(since: Instant?): List<Tombstone> = emptyList()

    /** The audit trail at or after [since], or all of it for `null`. */
    public suspend fun exportAuditLog(since: Instant?): List<PortableAuditRecord> = emptyList()

    /** The names of the foreign kinds that an import gave to [storePassthrough]. */
    public suspend fun exportPassthroughKinds(): List<String> = emptyList()

    /** The unchanged lines of a foreign kind, in their original order. */
    public suspend fun exportPassthroughLines(kind: String): List<String> = emptyList()

    // Import. Each write must replace the record with the same key, so a second import changes nothing.

    /** The targets of all tombstones that this store knows. The importer never merges these ids. */
    public suspend fun tombstonedTargetIDs(): Set<String> = emptySet()

    /**
     * Applies a deletion (spec §5). Remove the target and all that came from it: search indexes,
     * embeddings, caches, links. For [TombstoneOp.REDACT], also purge the content text.
     * Keep the tombstone, and return its target from [tombstonedTargetIDs].
     */
    public suspend fun applyTombstone(tombstone: Tombstone) {}

    /** Stores an episode. [ext] has its foreign fields as a JSON object. */
    public suspend fun importEpisode(episode: PortableEpisode, ext: String?) {}

    /**
     * Stores the foreign fields of a record that the store just received. Return them from
     * [exportExt] with the same [key]. Episodes get their foreign fields in [importEpisode].
     */
    public suspend fun importExt(kind: MemKind, key: String, ext: String) {}

    public suspend fun importEntity(entity: PortableEntity) {}
    public suspend fun importEdge(edge: PortableEdge) {}
    public suspend fun importFact(fact: PortableFact) {}
    public suspend fun importFactLink(link: PortableFactLink) {}
    public suspend fun importEpisodeLink(link: PortableEpisodeLink) {}
    public suspend fun importResource(resource: PortableResource) {}
    public suspend fun importChunk(chunk: PortableChunk) {}
    public suspend fun importCoreBlock(core: PortableCore) {}
    public suspend fun importProcedure(procedure: PortableProcedure) {}
    public suspend fun importContext(context: PortableContext) {}
    public suspend fun importCommunity(community: PortableCommunity) {}
    public suspend fun importCategory(category: PortableCategory) {}
    public suspend fun importPreference(preference: PortablePreference) {}

    /** Stores the description of a secret. The bundle never has the secret itself. */
    public suspend fun importSecretRef(secretRef: PortableSecretRef) {}

    /** Stores the lines of a foreign kind unchanged. */
    public suspend fun storePassthrough(kind: String, lines: List<String>) {}

    /**
     * Builds the search indexes for the imported episodes, and the embeddings when [reembed] is
     * `true`. Returns the number of embedded episodes.
     */
    public suspend fun finalizeImport(reembedEpisodeIDs: List<String>, reembed: Boolean): Long = 0

    /** Updates the replicas of the store. */
    public suspend fun sync() {}
}

/** Gives a record to the right function of the store, then its foreign fields. */
internal suspend fun PortableMemoryStore.importRecord(record: PortableRecord, ext: String?) {
    when (record) {
        is PortableEpisode -> return importEpisode(record, ext)
        is PortableEntity -> importEntity(record)
        is PortableEdge -> importEdge(record)
        is PortableFact -> importFact(record)
        is PortableFactLink -> importFactLink(record)
        is PortableEpisodeLink -> importEpisodeLink(record)
        is PortableResource -> importResource(record)
        is PortableChunk -> importChunk(record)
        is PortableCore -> importCoreBlock(record)
        is PortableProcedure -> importProcedure(record)
        is PortableContext -> importContext(record)
        is PortableCommunity -> importCommunity(record)
        is PortableCategory -> importCategory(record)
        is PortablePreference -> importPreference(record)
        is PortableSecretRef -> importSecretRef(record)
    }
    if (ext != null) importExt(record.kind, Interop.extKey(record, record.nativeLine()), ext)
}
