package io.github.kzotin.portablememory.internal

import io.github.kzotin.portablememory.Hashing
import io.github.kzotin.portablememory.MemKind
import io.github.kzotin.portablememory.PortableCategory
import io.github.kzotin.portablememory.PortableChunk
import io.github.kzotin.portablememory.PortableCommunity
import io.github.kzotin.portablememory.PortableContext
import io.github.kzotin.portablememory.PortableCore
import io.github.kzotin.portablememory.PortableEdge
import io.github.kzotin.portablememory.PortableEntity
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.PortableEpisodeLink
import io.github.kzotin.portablememory.PortableFact
import io.github.kzotin.portablememory.PortableFactLink
import io.github.kzotin.portablememory.PortableIdentified
import io.github.kzotin.portablememory.PortableMemoryStore
import io.github.kzotin.portablememory.PortablePreference
import io.github.kzotin.portablememory.PortableProcedure
import io.github.kzotin.portablememory.PortableRecord
import io.github.kzotin.portablememory.PortableResource
import io.github.kzotin.portablememory.PortableSecretRef
import io.github.kzotin.portablememory.StoreInfo
import io.github.kzotin.portablememory.Tombstone
import io.github.kzotin.portablememory.kind
import io.github.kzotin.portablememory.nativeLine
import kotlin.time.Instant

/** A store with every kind, in memory. An adapter fills it to write a bundle. */
internal open class InMemoryStore(private val info: StoreInfo) : PortableMemoryStore {
    /** The records of each kind. The key is the id, or the text of the record that identifies it. */
    val records = mutableMapOf<MemKind, MutableMap<String, PortableRecord>>()

    /** The foreign fields of each kind. The key is the one that the importer and exporter use. */
    val ext = mutableMapOf<MemKind, MutableMap<String, String>>()
    val tombstones = mutableListOf<Tombstone>()
    val passthrough = mutableMapOf<String, List<String>>()

    fun ids(kind: MemKind): Set<String> = records[kind]?.keys.orEmpty()

    protected open fun put(record: PortableRecord, foreign: String? = null) {
        val extKey = (record as? PortableIdentified)?.id ?: Hashing.sha256Hex(record.nativeLine())
        val key = when (record) {
            is PortableCategory -> record.name
            is PortablePreference -> record.key
            else -> extKey
        }
        records.getOrPut(record.kind) { mutableMapOf() }[key] = record
        if (foreign != null) ext.getOrPut(record.kind) { mutableMapOf() }[extKey] = foreign
    }

    // The exporter sorts the records, so their order is not important here.
    private inline fun <reified T : PortableRecord> all(kind: MemKind): List<T> =
        records[kind]?.values.orEmpty().map { it as T }

    override suspend fun storeInfo() = info
    override suspend fun exportExt(kind: MemKind): Map<String, String> = ext[kind].orEmpty()
    override suspend fun exportEpisodes() = all<PortableEpisode>(MemKind.EPISODE)
    override suspend fun exportEntities() = all<PortableEntity>(MemKind.ENTITY)
    override suspend fun exportEdges() = all<PortableEdge>(MemKind.EDGE)
    override suspend fun exportFacts() = all<PortableFact>(MemKind.FACT)
    override suspend fun exportFactLinks() = all<PortableFactLink>(MemKind.FACT_LINK)
    override suspend fun exportEpisodeLinks() = all<PortableEpisodeLink>(MemKind.EPISODE_LINK)
    override suspend fun exportResources() = all<PortableResource>(MemKind.RESOURCE)
    override suspend fun exportChunks() = all<PortableChunk>(MemKind.CHUNK)
    override suspend fun exportCoreBlocks() = all<PortableCore>(MemKind.CORE)
    override suspend fun exportProcedures() = all<PortableProcedure>(MemKind.PROCEDURE)
    override suspend fun exportContexts() = all<PortableContext>(MemKind.CONTEXT)
    override suspend fun exportCommunities() = all<PortableCommunity>(MemKind.COMMUNITY)
    override suspend fun exportCategories() = all<PortableCategory>(MemKind.CATEGORY)
    override suspend fun exportPreferences() = all<PortablePreference>(MemKind.PREFERENCE)
    override suspend fun exportSecretRefs() = all<PortableSecretRef>(MemKind.SECRET_REF)
    override suspend fun exportTombstones(since: Instant?) = tombstones.filter { since == null || it.deletedAt >= since }
    override suspend fun exportPassthroughKinds() = passthrough.keys.toList()
    override suspend fun exportPassthroughLines(kind: String) = passthrough[kind].orEmpty()

    override suspend fun tombstonedTargetIDs() = tombstones.map { it.targetID }.toSet()
    override suspend fun applyTombstone(tombstone: Tombstone) {
        for (kind in MemKind.entries) {
            records[kind]?.remove(tombstone.targetID)
            ext[kind]?.remove(tombstone.targetID)
        }
        tombstones += tombstone
    }
    override suspend fun importEpisode(episode: PortableEpisode, ext: String?) = put(episode, ext)
    override suspend fun importExt(kind: MemKind, key: String, ext: String) {
        this.ext.getOrPut(kind) { mutableMapOf() }[key] = ext
    }
    override suspend fun importEntity(entity: PortableEntity) = put(entity)
    override suspend fun importEdge(edge: PortableEdge) = put(edge)
    override suspend fun importFact(fact: PortableFact) = put(fact)
    override suspend fun importFactLink(link: PortableFactLink) = put(link)
    override suspend fun importEpisodeLink(link: PortableEpisodeLink) = put(link)
    override suspend fun importResource(resource: PortableResource) = put(resource)
    override suspend fun importChunk(chunk: PortableChunk) = put(chunk)
    override suspend fun importCoreBlock(core: PortableCore) = put(core)
    override suspend fun importProcedure(procedure: PortableProcedure) = put(procedure)
    override suspend fun importContext(context: PortableContext) = put(context)
    override suspend fun importCommunity(community: PortableCommunity) = put(community)
    override suspend fun importCategory(category: PortableCategory) = put(category)
    override suspend fun importPreference(preference: PortablePreference) = put(preference)
    override suspend fun importSecretRef(secretRef: PortableSecretRef) = put(secretRef)
    override suspend fun storePassthrough(kind: String, lines: List<String>) {
        passthrough[kind] = lines
    }
}
