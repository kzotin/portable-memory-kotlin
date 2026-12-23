package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.BundleLayout
import io.github.kzotin.portablememory.internal.CodePointOrder
import io.github.kzotin.portablememory.internal.systemFileSystem
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Writes a [PortableMemoryStore] as a `.mem` bundle (spec §1, §4).
 *
 * Equal records always give equal data files, in any order that the store returns them. The
 * bundle has no embeddings: the receiver makes its own from the text.
 *
 * File calls block the thread. Call these functions from an I/O dispatcher.
 */
public class BundleExporter(
    private val fileSystem: FileSystem = systemFileSystem,
    private val clock: Clock = Clock.System,
) {
    /**
     * Writes a bundle to [dir] and replaces an older bundle there. Other files in [dir] stay.
     *
     * The export reads the whole store before it changes [dir]. An error of the store leaves an
     * older bundle as it was.
     *
     * @param since the start of an incremental export. A full export ignores it.
     * @param signingKey signs the manifest, and with it every file in the bundle
     * @throws IOException when a file operation fails
     */
    public suspend fun export(
        store: PortableMemoryStore,
        dir: Path,
        mode: ExportMode = ExportMode.FULL,
        since: Instant? = null,
        level: ConformanceLevel = ConformanceLevel.L2,
        signingKey: PortableSigningKey? = null,
    ): MemManifest {
        val incremental = mode == ExportMode.INCREMENTAL
        val cutoff = since.takeIf { incremental }
        fun changed(time: Instant) = cutoff == null || time >= cutoff

        val bundle = BundleContent()
        val episodes = store.exportEpisodes().filter { changed(it.ingestionTime) }
        val resources = store.exportResources().filter { changed(it.created) }
        val contexts = store.exportContexts()

        bundle.addRecords(store, episodes)
        bundle.addRecords(store, store.exportFacts().filter { changed(it.createdAt) })
        bundle.addRecords(store, store.exportFactLinks().filter { changed(it.createdAt) })
        bundle.addRecords(store, resources)
        // A chunk has no time of its own. It travels with its resource.
        val resourceIDs = resources.map { it.id }.toSet()
        bundle.addRecords(store, store.exportChunks().filter { !incremental || it.resourceID in resourceIDs })

        // These kinds are small and have no reliable time of change. An incremental export
        // includes all of them, so no reference in it points to a missing record.
        bundle.addRecords(store, store.exportEntities())
        bundle.addRecords(store, store.exportEdges())
        bundle.addRecords(store, store.exportEpisodeLinks())
        bundle.addRecords(store, store.exportCoreBlocks())
        bundle.addRecords(store, store.exportProcedures())
        bundle.addRecords(store, contexts)
        bundle.addRecords(store, store.exportCommunities())
        bundle.addRecords(store, store.exportCategories())
        bundle.addRecords(store, store.exportPreferences())
        bundle.addRecords(store, store.exportSecretRefs())

        for (kind in store.exportPassthroughKinds()) {
            if (MemKind.fromWireName(kind) == null) bundle.addPassthrough(kind, store.exportPassthroughLines(kind))
        }
        bundle.addLines("tombstone", BundleLayout.TOMBSTONES, store.exportTombstones(cutoff).map { MemCodec.line(it) })
        if (level != ConformanceLevel.L0) {
            bundle.addLines("audit", BundleLayout.AUDIT_LOG, store.exportAuditLog(cutoff).map { MemCodec.line(it) })
        }

        val manifest = bundle.manifest(store.storeInfo(), level, mode, cutoff, CAPABILITIES.signed(signingKey)).copy(
            coverage = coverage(episodes),
            scopes = scopes(episodes, contexts),
        )
        write(dir, bundle, manifest, signingKey, folders = listOf("items", "audit"))
        return manifest
    }

    /**
     * Writes the Evidence Pack (spec §6): the audit trail, the tombstones, and the edges with
     * their evidence. It is for a compliance review and has no memory content.
     *
     * @throws IOException when a file operation fails
     */
    public suspend fun exportEvidencePack(
        store: PortableMemoryStore,
        dir: Path,
        since: Instant? = null,
        signingKey: PortableSigningKey? = null,
    ): MemManifest {
        val bundle = BundleContent()
        bundle.addLines("audit", BundleLayout.AUDIT_LOG, store.exportAuditLog(since).map { MemCodec.line(it) })
        bundle.addLines("tombstone", BundleLayout.TOMBSTONES, store.exportTombstones(since).map { MemCodec.line(it) })
        bundle.addLines("provenanceEdge", BundleLayout.PROVENANCE, store.exportEdges().map { it.nativeLine() })
        val mode = if (since == null) ExportMode.FULL else ExportMode.INCREMENTAL
        val capabilities = EVIDENCE_CAPABILITIES.signed(signingKey)
        val manifest = bundle.manifest(store.storeInfo(), ConformanceLevel.L3, mode, since, capabilities)
        write(dir, bundle, manifest, signingKey, folders = listOf("audit", "provenance"))
        return manifest
    }

    private fun List<String>.signed(key: PortableSigningKey?) = if (key == null) this else this + "signed"

    private fun write(
        dir: Path,
        bundle: BundleContent,
        manifest: MemManifest,
        signingKey: PortableSigningKey?,
        folders: List<String>,
    ) {
        for (part in BUNDLE_PARTS) fileSystem.deleteRecursively(dir / part, mustExist = false)
        for (folder in folders) fileSystem.createDirectories(dir / folder)
        fun save(name: String, bytes: ByteString) = fileSystem.write(dir / name) { write(bytes) }
        for ((path, bytes) in bundle.files) save(path, bytes)
        save(BundleLayout.CHECKSUMS, bundle.checksums())
        val manifestBytes = MemCodec.line(manifest).encodeUtf8()
        save(BundleLayout.MANIFEST, manifestBytes)
        if (signingKey != null) {
            save(BundleLayout.SIGNATURE, "${PortableSigning.detachedToken(manifestBytes, signingKey)}\n".encodeUtf8())
        }
    }

    /** The data files of a new bundle, in memory. */
    private inner class BundleContent {
        val files = mutableMapOf<String, ByteString>()
        private val counts = mutableMapOf<String, Long>()

        /** Adds the records of one kind, each with its foreign fields. */
        suspend fun addRecords(store: PortableMemoryStore, records: List<PortableRecord>) {
            val kind = records.firstOrNull()?.kind ?: return
            val ext = store.exportExt(kind)
            val lines = records.map { it to it.nativeLine() }
                // The foreign fields must not change the order, so sort by the native line.
                .sortedWith(compareBy(CodePointOrder) { (record, native) -> if (record is PortableEpisode) record.id else native })
                .map { (record, native) -> Interop.mergeExt(native, ext[Interop.extKey(record, native)]) }
            add(kind.wireName, BundleLayout.items(kind.wireName), lines)
        }

        fun addPassthrough(kind: String, lines: List<String>) {
            val path = BundleLayout.items(kind)
            // The name can come from another bundle, and here it becomes a file name.
            require(kind.isNotEmpty() && '/' !in kind && BundlePath.isSafe(path)) { "not a safe kind name: $kind" }
            require(lines.none { '\n' in it }) { "a line of the kind $kind contains a newline" }
            add(kind, path, lines)
        }

        fun addLines(name: String, path: String, lines: List<String>): Unit = add(name, path, lines.sortedWith(CodePointOrder))

        private fun add(name: String, path: String, lines: List<String>) {
            if (lines.isEmpty()) return
            files[path] = lines.joinToString("\n", postfix = "\n").encodeUtf8()
            counts[name] = lines.size.toLong()
        }

        private fun entries() = files.entries.sortedWith(compareBy(CodePointOrder) { it.key })
            .map { (path, bytes) -> MemFileEntry(path, Hashing.sha256Hex(bytes), bytes.size.toLong()) }

        fun checksums(): ByteString = entries().joinToString("\n", postfix = "\n") { "${it.sha256}  ${it.path}" }.encodeUtf8()

        fun manifest(info: StoreInfo, level: ConformanceLevel, mode: ExportMode, since: Instant?, capabilities: List<String>) =
            MemManifest(
                format = MemFormat.VERSION,
                generator = info.generator,
                conformanceLevel = level,
                createdAt = clock.now(),
                exportMode = mode,
                since = since,
                schemaVersion = info.schemaVersion,
                embeddingModel = info.embeddingModel,
                embeddingDim = info.embeddingDim,
                embeddingsIncluded = false,
                capabilities = capabilities,
                counts = counts,
                files = entries(),
                specURL = MemFormat.SPEC_URL,
                bundleDigest = Hashing.sha256Hex(checksums()),
            )
    }

    private companion object {
        val CAPABILITIES =
            listOf("bitemporal", "tombstones", "redaction", "evidence-pack", "ext", "ext:all-kinds", "passthrough")
        val EVIDENCE_CAPABILITIES = listOf("evidence-pack", "proof-of-deletion", "audit", "provenance")
        val BUNDLE_PARTS = listOf(
            "items", "audit", "embeddings", "provenance",
            BundleLayout.MANIFEST, BundleLayout.SIGNATURE, BundleLayout.CHECKSUMS,
        )

        fun coverage(episodes: List<PortableEpisode>): MemCoverage? =
            if (episodes.isEmpty()) null else MemCoverage(episodes.minOf { it.eventTime }, episodes.maxOf { it.eventTime })

        fun scopes(episodes: List<PortableEpisode>, contexts: List<PortableContext>): List<String>? =
            (episodes.mapNotNull { it.contextID }.filter { it.isNotEmpty() } + contexts.map { it.id })
                .distinct().sortedWith(CodePointOrder).ifEmpty { null }
    }
}
