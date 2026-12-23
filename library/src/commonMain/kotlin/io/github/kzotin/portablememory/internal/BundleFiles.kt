package io.github.kzotin.portablememory.internal

import io.github.kzotin.portablememory.BundlePath
import okio.ByteString
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.buffer
import okio.use

/** Names in a bundle. */
internal object BundleLayout {
    const val MANIFEST = "manifest.json"
    const val SIGNATURE = "manifest.sig"
    const val CHECKSUMS = "CHECKSUMS"
    const val TOMBSTONES = "audit/tombstones.jsonl"
    const val AUDIT_LOG = "audit/log.jsonl"
    const val PROVENANCE = "provenance/edges.jsonl"
    const val LINES = ".jsonl"

    fun items(kind: String): String = "items/$kind$LINES"
}

/** The result of reading one untrusted file. */
internal sealed interface BundleFile {
    class Content(val bytes: ByteString) : BundleFile
    data object Unsafe : BundleFile
    data object TooLarge : BundleFile
    data object Missing : BundleFile
}

/** Reads the files of an untrusted bundle within the size limit. */
internal class BundleFiles(
    private val fileSystem: FileSystem,
    private val root: Path,
    private val maxFileBytes: Long,
) {
    fun read(relativePath: String): BundleFile {
        val path = BundlePath.safePath(relativePath, root, fileSystem) ?: return BundleFile.Unsafe
        return try {
            readLimited(fileSystem, path, maxFileBytes)?.let(BundleFile::Content) ?: BundleFile.TooLarge
        } catch (_: IOException) {
            BundleFile.Missing
        }
    }

    /** Data files on disk that are not in [listed]. An import would read them without a check. */
    fun unlisted(listed: Set<String>): List<String> = listOf("items", "audit", "embeddings").flatMap { folder ->
        fileSystem.listOrNull(root / folder).orEmpty().map { "$folder/${it.name}" }
            .filter { it !in listed }
            .sortedWith(CodePointOrder)
    }
}

/** The bytes of a file, or `null` when it is larger than [limit]. */
internal fun readLimited(fileSystem: FileSystem, path: Path, limit: Long): ByteString? {
    val size = fileSystem.metadata(path).size
    if (size != null && size > limit) return null
    return fileSystem.source(path).buffer().use { source ->
        // The file can grow after the first check. This check holds for the bytes themselves.
        if (limit < Long.MAX_VALUE && source.request(limit + 1)) null else source.readByteString()
    }
}

/** The lines of a JSONL stream. Lines without a record are left out. */
internal fun ByteString.recordLines(): List<String> = utf8().split('\n').filter { it.isNotBlank() }
