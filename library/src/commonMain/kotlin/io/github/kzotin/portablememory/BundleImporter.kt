package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.BundleFile
import io.github.kzotin.portablememory.internal.BundleFiles
import io.github.kzotin.portablememory.internal.BundleLayout
import io.github.kzotin.portablememory.internal.CodePointOrder
import io.github.kzotin.portablememory.internal.recordLines
import io.github.kzotin.portablememory.internal.systemFileSystem
import kotlinx.serialization.SerializationException
import okio.ByteString
import okio.FileSystem
import okio.Path

/** A bundle that the importer refuses. The store did not change. */
public sealed class MemImportException(message: String) : Exception(message) {
    public class ManifestMissing(public val path: Path) : MemImportException("manifest not found at $path")

    /** A file is missing, changed, too large, not listed, or outside the bundle. */
    public class ChecksumMismatch(public val file: String) :
        MemImportException("checksum mismatch for $file — bundle is corrupt (integrity failure)")

    /** No trusted key signed the manifest. */
    public class SignatureInvalid(detail: String) : MemImportException("bundle signature verification failed: $detail")

    /** The bundle has embeddings that the store cannot use. */
    public class DimensionMismatch(public val expected: Long, public val got: Long) :
        MemImportException("embedding dimension mismatch: bundle=$got, store=$expected.")
}

/**
 * Merges a `.mem` bundle into a [PortableMemoryStore] (spec §4).
 *
 * The importer checks the whole bundle before the first write. Then it applies the tombstones
 * before all other records, so a bundle cannot bring deleted content back. A second import of
 * the same bundle changes nothing.
 *
 * The importer holds the verified files in memory until the import ends. File calls block the
 * thread, so call [importBundle] from an I/O dispatcher.
 *
 * @param maxFileBytes the size limit for each file
 */
public class BundleImporter(
    private val fileSystem: FileSystem = systemFileSystem,
    private val maxFileBytes: Long = MemLimits.DEFAULT_MAX_FILE_BYTES,
) {
    /**
     * @param reembed goes to [PortableMemoryStore.finalizeImport]
     * @param dryRun checks the files and reports the counts of the manifest, without a write
     * @param trustedKeys when not empty, one of these keys must have signed the bundle
     * @throws MemImportException when the bundle is not complete and correct
     * @throws SerializationException when the manifest or a record does not parse
     */
    public suspend fun importBundle(
        store: PortableMemoryStore,
        dir: Path,
        reembed: Boolean = true,
        dryRun: Boolean = false,
        trustedKeys: Collection<PortableVerifyingKey> = emptyList(),
    ): MemImportReport {
        val files = BundleFiles(fileSystem, dir, maxFileBytes)
        val manifestBytes = when (val file = files.read(BundleLayout.MANIFEST)) {
            is BundleFile.Content -> file.bytes
            BundleFile.Missing -> throw MemImportException.ManifestMissing(dir / BundleLayout.MANIFEST)
            else -> throw MemImportException.ChecksumMismatch(BundleLayout.MANIFEST + problem(file))
        }
        if (trustedKeys.isNotEmpty()) verifySignature(files, manifestBytes, trustedKeys)
        val manifest = MemCodec.decode<MemManifest>(manifestBytes.utf8())
        val content = verifiedContent(files, manifest)
        val storeDim = store.storeInfo().embeddingDim
        if (manifest.embeddingsIncluded && storeDim > 0 && manifest.embeddingDim != storeDim) {
            throw MemImportException.DimensionMismatch(expected = storeDim, got = manifest.embeddingDim)
        }
        if (dryRun) {
            return MemImportReport(
                tombstonesApplied = manifest.counts["tombstone"] ?: 0,
                applied = manifest.counts.filterKeys { MemKind.fromWireName(it) != null },
            )
        }

        // Parse every line before the first write. A broken record must not leave half an import.
        val tombstones = lines(content, BundleLayout.TOMBSTONES).map { MemCodec.decode<Tombstone>(it) }
        val records = MemKind.importOrder.associateWith { kind ->
            lines(content, BundleLayout.items(kind.wireName)).map { MemCodec.decode(kind.serializer, it) to Interop.extractExt(kind, it) }
        }

        for (tombstone in tombstones) store.applyTombstone(tombstone)
        val gone = store.tombstonedTargetIDs()
        val applied = mutableMapOf<String, Long>()
        var skipped = 0L
        val episodeIDs = mutableListOf<String>()
        for ((kind, entries) in records) {
            for ((record, ext) in entries) {
                if (requiredIDs(record).any { it in gone }) {
                    skipped++
                    continue
                }
                store.importRecord(record, ext)
                applied[kind.wireName] = (applied[kind.wireName] ?: 0) + 1
                if (record is PortableEpisode) episodeIDs += record.id
            }
        }
        for ((kind, lines) in foreignKinds(content)) {
            store.storePassthrough(kind, lines)
            applied[kind] = lines.size.toLong()
        }
        val reembedded = store.finalizeImport(episodeIDs, reembed)
        store.sync()

        val secrets = applied[MemKind.SECRET_REF.wireName]
        val warnings = if (secrets == null) emptyList() else listOf(
            "$secrets secret reference(s): metadata skeleton restored, but the encrypted VALUE is not in the bundle — " +
                "transfer it via an authorized encrypted channel (spec §7).",
        )
        return MemImportReport(
            tombstonesApplied = tombstones.size.toLong(),
            applied = applied,
            skippedTombstoned = skipped,
            reembedded = reembedded,
            warnings = warnings,
        )
    }

    private fun verifySignature(files: BundleFiles, manifest: ByteString, trustedKeys: Collection<PortableVerifyingKey>) {
        val signature = files.read(BundleLayout.SIGNATURE) as? BundleFile.Content
            ?: throw MemImportException.SignatureInvalid("manifest.sig missing")
        if (!PortableSigning.verify(signature.bytes.utf8().trim(), manifest, trustedKeys)) {
            throw MemImportException.SignatureInvalid("manifest.sig invalid or not signed by a trusted key")
        }
    }

    /**
     * Checks every file and returns the checked bytes. The import uses only these bytes, so a
     * change on disk after the check has no effect.
     */
    private fun verifiedContent(files: BundleFiles, manifest: MemManifest): Map<String, ByteString> {
        val content = manifest.files.associate { entry ->
            val file = files.read(entry.path)
            if (file !is BundleFile.Content) throw MemImportException.ChecksumMismatch(entry.path + problem(file))
            if (Hashing.sha256Hex(file.bytes) != entry.sha256) throw MemImportException.ChecksumMismatch(entry.path)
            entry.path to file.bytes
        }
        files.unlisted(content.keys).firstOrNull()?.let {
            throw MemImportException.ChecksumMismatch("$it (present but not listed in manifest)")
        }
        return content
    }

    private fun problem(file: BundleFile): String = when (file) {
        BundleFile.Unsafe -> " (path escapes the bundle)"
        BundleFile.TooLarge -> " (exceeds $maxFileBytes-byte limit)"
        BundleFile.Missing -> " (missing)"
        is BundleFile.Content -> ""
    }

    private fun lines(content: Map<String, ByteString>, path: String): List<String> = content[path]?.recordLines().orEmpty()

    /** The streams of kinds that the library does not know. Their lines stay as they are. */
    private fun foreignKinds(content: Map<String, ByteString>): List<Pair<String, List<String>>> = content.keys
        .filter { it.startsWith("items/") && it.endsWith(BundleLayout.LINES) }
        .sortedWith(CodePointOrder)
        .map { it.removePrefix("items/").removeSuffix(BundleLayout.LINES) }
        .filter { MemKind.fromWireName(it) == null }
        .map { kind -> kind to content.getValue(BundleLayout.items(kind)).utf8().split('\n').filter { it.isNotEmpty() } }
        .filter { (_, lines) -> lines.isNotEmpty() }

    /** The record's own id, and the ids of the records that it cannot exist without. */
    private fun requiredIDs(record: PortableRecord): List<String> = when (record) {
        is PortableChunk -> listOf(record.id, record.resourceID)
        is PortableEdge -> listOf(record.id, record.srcEntityID, record.dstEntityID)
        is PortableFact -> listOf(record.id, record.episodeID)
        is PortableFactLink -> listOf(record.srcFactID, record.dstFactID)
        is PortableEpisodeLink -> listOf(record.srcEpisodeID, record.dstEpisodeID)
        is PortableIdentified -> listOf(record.id)
        // These two have no id, so a tombstone cannot name them.
        is PortableCategory, is PortablePreference -> emptyList()
    }
}
