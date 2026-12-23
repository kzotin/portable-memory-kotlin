package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.BundleExporter
import io.github.kzotin.portablememory.BundlePath
import io.github.kzotin.portablememory.BundleValidator
import io.github.kzotin.portablememory.ExportMode
import io.github.kzotin.portablememory.Hashing
import io.github.kzotin.portablememory.JsonValue
import io.github.kzotin.portablememory.MemCodec
import io.github.kzotin.portablememory.MemLimits
import io.github.kzotin.portablememory.MemManifest
import io.github.kzotin.portablememory.fields
import io.github.kzotin.portablememory.internal.BundleFile
import io.github.kzotin.portablememory.internal.BundleFiles
import io.github.kzotin.portablememory.internal.CodePointOrder
import io.github.kzotin.portablememory.internal.JsonWriter
import io.github.kzotin.portablememory.internal.Timestamps
import io.github.kzotin.portablememory.internal.systemFileSystem
import io.github.kzotin.portablememory.items
import io.github.kzotin.portablememory.text
import kotlinx.serialization.SerializationException
import okio.ByteString
import okio.FileSystem
import okio.IOException
import okio.Path
import kotlin.time.Clock
import kotlin.time.Instant

/** What [OMPAdapter.toOMP] wrote. */
public data class OMPExportReport(
    val outDir: Path,
    val origin: String,
    /** All memory objects, tombstones included. */
    val memories: Long,
    val tombstones: Long,
    /** Memory objects per kind. */
    val counts: Map<String, Long>,
    /** The SHA-256 of the `CHECKSUMS` file. */
    val checksumsDigest: String,
)

/** What [OMPAdapter.fromOMP] read and wrote. */
public data class OMPImportReport(
    val outBundle: Path,
    val origin: String?,
    /** Records that became native records again, per kind. */
    val native: Map<String, Long>,
    /** Memories of other systems. Each one became an episode. */
    val foreign: Long,
    /** Records of foreign kinds. */
    val passthrough: Long,
    val tombstones: Long,
    val warnings: List<String>,
)

/** An input that [OMPAdapter] refuses. */
public sealed class OMPAdapterException(message: String) : Exception(message) {
    public class BundleInvalid(public val issues: List<String>) :
        OMPAdapterException("bundle fails validation: " + issues.joinToString("; "))

    public class ManifestNotAnObject : OMPAdapterException("manifest.json is not a JSON object")

    public class NoMemoriesFile(public val dir: Path, public val tried: List<String>) :
        OMPAdapterException("no memories file found under $dir (tried ${tried.joinToString()})")

    public class NotMemoryObjects(public val file: String) : OMPAdapterException("$file: expected memory objects")

    public class MalformedJSON(public val file: String) : OMPAdapterException("$file: not valid JSON")

    /** A file is not the one that `CHECKSUMS` lists, or it is a link out of the folder. */
    public class ChecksumMismatch(public val file: String) :
        OMPAdapterException("checksum mismatch for $file — the OMP export is corrupt")

    public class FileTooLarge(public val file: String, public val limit: Long) :
        OMPAdapterException("$file exceeds the $limit-byte limit")
}

/**
 * Converts a `.mem` bundle to an export of the [Open Memory Protocol](https://openmemoryprotocol.org)
 * (OMP, draft v0.6), and back.
 *
 * - [toOMP] makes one OMP memory from each record. The body is the unchanged line of the bundle,
 *   so nothing is lost. The adapter also derives the OMP fields for time, tags, provenance,
 *   evidence and links.
 * - [fromOMP] makes native records from such memories again. A memory of another system becomes an
 *   episode, and its OMP object stays in the foreign field `omp`. A later [toOMP] restores it.
 *
 * File calls block the thread. Call these functions from an I/O dispatcher.
 *
 * @param maxFileBytes the size limit for each file
 * @param clock the time in the manifest of a new bundle
 */
public class OMPAdapter(
    private val fileSystem: FileSystem = systemFileSystem,
    private val maxFileBytes: Long = MemLimits.DEFAULT_MAX_FILE_BYTES,
    private val clock: Clock = Clock.System,
) {
    /**
     * Writes the [bundle] as an OMP export to [outDir]. The same bundle always gives the same files.
     *
     * @param origin the name of the exporting store. The default is `portable-memory:<generator>`.
     * @param exportedAt the default is the time of the bundle
     * @throws OMPAdapterException.BundleInvalid when the bundle is not valid
     */
    public fun toOMP(bundle: Path, outDir: Path, origin: String? = null, exportedAt: Instant? = null): OMPExportReport {
        val manifest = validManifest(bundle)
        val from = origin ?: defaultOrigin(manifest)
        val export = OMPExport(manifest, from) { read(bundle, manifest, it) }
        val lines = export.memories.joinToString("") { MemCodec.line(it) + "\n" }
        val checksums = "${Hashing.sha256Hex(lines)}  $MEMORIES\n"
        val digest = Hashing.sha256Hex(checksums)
        val ompManifest = manifest(manifest, export, from, exportedAt ?: manifest.createdAt, digest)

        fileSystem.createDirectories(outDir)
        fun save(name: String, text: String) = fileSystem.write(outDir / name) { writeUtf8(text) }
        save(MEMORIES, lines)
        save(CHECKSUMS, checksums)
        save(MANIFEST, JsonWriter.writeIndented(ompManifest) + "\n")
        return OMPExportReport(
            outDir = outDir,
            origin = from,
            memories = export.memories.size.toLong(),
            tombstones = export.counts["tombstone"] ?: 0,
            counts = export.counts,
            checksumsDigest = digest,
        )
    }

    /**
     * The OMP objects of a [bundle], as [toOMP] writes them: first the tombstones, then the records
     * in import order.
     *
     * @throws OMPAdapterException.BundleInvalid when the bundle is not valid
     */
    public fun memoryObjects(bundle: Path, origin: String? = null): List<JsonValue.Object> {
        val manifest = validManifest(bundle)
        return OMPExport(manifest, origin ?: defaultOrigin(manifest)) { read(bundle, manifest, it) }.memories
    }

    /**
     * Writes the OMP export in [ompDir] as a bundle to [outBundle]. It applies the tombstones first.
     *
     * @param generator the `generator` in the manifest of the new bundle
     * @throws OMPAdapterException when the export is not complete and correct
     */
    public suspend fun fromOMP(ompDir: Path, outBundle: Path, generator: String? = null): OMPImportReport {
        val files = BundleFiles(fileSystem, ompDir, maxFileBytes)
        val manifest = readOptional(files, MANIFEST)?.let {
            parse(it.utf8(), MANIFEST).fields ?: throw OMPAdapterException.ManifestNotAnObject()
        }.orEmpty()
        val import = OMPImport(manifest, generator)
        import.add(readMemories(ompDir, files, manifest))
        BundleExporter(fileSystem, clock).export(import.store, outBundle)
        return import.report(outBundle)
    }

    private fun validManifest(bundle: Path): MemManifest {
        val result = BundleValidator(fileSystem, maxFileBytes).validate(bundle)
        if (!result.ok) throw OMPAdapterException.BundleInvalid(result.issues)
        return result.manifest ?: throw OMPAdapterException.BundleInvalid(emptyList())
    }

    private fun defaultOrigin(manifest: MemManifest) = "portable-memory:${manifest.generator}"

    /** Reads a listed file. The check covers a change on disk after the validation. */
    private fun read(bundle: Path, manifest: MemManifest, path: String): ByteString {
        val file = BundleFiles(fileSystem, bundle, maxFileBytes).read(path)
        val hash = manifest.files.single { it.path == path }.sha256
        if (file !is BundleFile.Content || Hashing.sha256Hex(file.bytes) != hash) {
            throw OMPAdapterException.BundleInvalid(listOf("checksum mismatch: $path"))
        }
        return file.bytes
    }

    private fun manifest(manifest: MemManifest, export: OMPExport, origin: String, exportedAt: Instant, digest: String): JsonValue {
        val mediaTypes = export.memories.mapNotNull { it["media_type"].text }.distinct().sortedWith(CodePointOrder)
        return jsonObject(
            "protocol_version" to PROTOCOL_VERSION.json,
            "origin" to origin.json,
            "exported_at" to Timestamps.format(exportedAt).json,
            "profiles" to JsonValue.Array(listOf("minimal".json)),
            "selection" to (if (manifest.exportMode == ExportMode.FULL) "snapshot" else "selection").json,
            "intent" to "copy".json,
            "media_types" to JsonValue.Array(mediaTypes.map { it.json }),
            "version_comparator" to "integer".json,
            EXTENSION + "format" to manifest.format.json,
            EXTENSION + "generator" to manifest.generator.json,
            EXTENSION + "conformance_level" to manifest.conformanceLevel.name.json,
            EXTENSION + "counts" to JsonValue.Object(export.counts.mapValues { JsonValue.Int64(it.value) }),
            EXTENSION + "memories" to MEMORIES.json,
            EXTENSION + "checksums" to CHECKSUMS.json,
            EXTENSION + "checksums_digest" to digest.json,
            EXTENSION + "body_schema_base" to SCHEMA_BASE.json,
            EXTENSION + "spec_url" to manifest.specURL?.ifEmpty { null }?.json,
            EXTENSION + "bundle_digest" to manifest.bundleDigest?.ifEmpty { null }?.json,
            EXTENSION + "since" to manifest.since?.let(Timestamps::format)?.json,
        )
    }

    /** The memory objects in the file that the manifest names, or in a file with a usual name. */
    private fun readMemories(dir: Path, files: BundleFiles, manifest: Map<String, JsonValue>): List<Map<String, JsonValue>> {
        val candidates = listOfNotNull(manifest[EXTENSION + "memories"].text) + USUAL_NAMES
        val name = candidates.firstOrNull { BundlePath.isSafe(it) && isFile(dir / it) }
            ?: throw OMPAdapterException.NoMemoriesFile(dir, candidates)
        val bytes = readOptional(files, name) ?: throw OMPAdapterException.NoMemoriesFile(dir, candidates)
        verifyChecksum(files, name, bytes)
        val objects = if (name.endsWith(".jsonl")) {
            bytes.utf8().split('\n').filter { it.isNotBlank() }.map { parse(it, name) }
        } else {
            val root = parse(bytes.utf8(), name)
            root.items ?: root.fields?.let { it["memories"] ?: JsonValue.Array(emptyList()) }.items
        }
        return objects?.map { it.fields ?: throw OMPAdapterException.NotMemoryObjects(name) }
            ?: throw OMPAdapterException.NotMemoryObjects(name)
    }

    private fun isFile(path: Path): Boolean = try {
        fileSystem.metadataOrNull(path)?.isDirectory == false
    } catch (_: IOException) {
        false
    }

    private fun verifyChecksum(files: BundleFiles, name: String, bytes: ByteString) {
        val list = readOptional(files, CHECKSUMS)?.utf8() ?: return
        for (line in list.lines()) {
            val (hash, file) = line.trim().split(Regex("\\s+"), limit = 2).takeIf { it.size == 2 } ?: continue
            if (file == name && hash != Hashing.sha256Hex(bytes)) throw OMPAdapterException.ChecksumMismatch(name)
        }
    }

    private fun readOptional(files: BundleFiles, name: String): ByteString? = when (val file = files.read(name)) {
        is BundleFile.Content -> file.bytes
        BundleFile.Missing -> null
        BundleFile.TooLarge -> throw OMPAdapterException.FileTooLarge(name, maxFileBytes)
        BundleFile.Unsafe -> throw OMPAdapterException.ChecksumMismatch(name)
    }

    private fun parse(text: String, name: String): JsonValue = try {
        MemCodec.parse(text)
    } catch (_: SerializationException) {
        throw OMPAdapterException.MalformedJSON(name)
    }

    public companion object {
        /** The version of the OMP draft that this adapter reads and writes. */
        public const val PROTOCOL_VERSION: String = "0.6"

        /** The start of `body_schema` for a native record. The file name of its JSON Schema follows. */
        public const val SCHEMA_BASE: String = "https://macpaw.github.io/portable-memory/schemas/"

        private const val MEMORIES = "memories.jsonl"
        private const val MANIFEST = "manifest.json"
        private const val CHECKSUMS = "CHECKSUMS"
        private val USUAL_NAMES = listOf(MEMORIES, "memories.json", "export.jsonl", "export.json")

        /**
         * The `checksum` of an OMP memory: `sha256:<hex>` over `identifier`, `version`, `created_at`,
         * `updated_at` and `media_type`, each with a newline, and then the body. An absent `version`
         * or `updated_at` adds nothing.
         */
        public fun ompChecksum(memory: JsonValue.Object): String {
            fun text(key: String) = memory[key]?.let(::pythonText).orEmpty()
            val head = listOf("identifier", "version", "created_at", "updated_at", "media_type")
                .filter { it in memory.fields || (it != "version" && it != "updated_at") }
                .joinToString("") { text(it) + "\n" }
            return "sha256:" + Hashing.sha256Hex(head + text("body"))
        }

        /** The text that Python's `str()` gives, because the reference SDK hashes that text. */
        private fun pythonText(value: JsonValue): String = when (value) {
            is JsonValue.Text -> value.value
            is JsonValue.Bool -> if (value.value) "True" else "False"
            JsonValue.Null -> "None"
            is JsonValue.Number -> MemCodec.line(value).let { if (it.any { c -> c == '.' || c == 'e' }) it else "$it.0" }
            else -> MemCodec.line(value)
        }
    }
}

/** The start of the OMP field names that this library defines. */
internal const val EXTENSION = "portablememory."

/** The foreign field of an episode that keeps the OMP object of another system. */
internal const val EXT_OMP = "omp"

internal const val JSON_MEDIA_TYPE = "application/json"
internal const val TEXT_MEDIA_TYPE = "text/plain"

/** The kinds of principals in `assertedBy`, and their names in OMP. */
internal val contributorKinds = mapOf("user" to "human", "agent" to "agent", "model" to "agent", "system" to "system")

internal val String.json: JsonValue get() = JsonValue.Text(this)

/** An object without the fields that are `null`. */
internal fun jsonObject(vararg fields: Pair<String, JsonValue?>): JsonValue.Object = JsonValue.Object(
    buildMap { for ((key, value) in fields) if (value != null) put(key, value) },
)

internal fun List<JsonValue>.jsonOrNull(): JsonValue? = if (isEmpty()) null else JsonValue.Array(this)
