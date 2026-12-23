package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.BundleFile
import io.github.kzotin.portablememory.internal.BundleFiles
import io.github.kzotin.portablememory.internal.BundleLayout
import io.github.kzotin.portablememory.internal.recordLines
import io.github.kzotin.portablememory.internal.systemFileSystem
import kotlinx.serialization.SerializationException
import okio.ByteString
import okio.FileSystem
import okio.Path

/** The result of [BundleValidator.validate]. */
public data class ValidationResult(
    /** The manifest, or `null` when it is missing or does not parse. */
    val manifest: MemManifest?,
    /** All the problems. Empty for a valid bundle. */
    val issues: List<String>,
) {
    public val ok: Boolean get() = issues.isEmpty()
}

/**
 * Checks a `.mem` bundle without an import: the L0 conformance check. It verifies the manifest,
 * the checksums, that no other data file is present, and that each native record parses.
 *
 * @param maxFileBytes the size limit for each file
 */
public class BundleValidator(
    private val fileSystem: FileSystem = systemFileSystem,
    private val maxFileBytes: Long = MemLimits.DEFAULT_MAX_FILE_BYTES,
) {
    /**
     * Returns all the problems of the bundle. A bad bundle does not cause an exception.
     *
     * @param trustedKeys when not empty, one of these keys must have signed the bundle
     */
    public fun validate(dir: Path, trustedKeys: Collection<PortableVerifyingKey> = emptyList()): ValidationResult {
        val files = BundleFiles(fileSystem, dir, maxFileBytes)
        val manifestBytes = when (val file = files.read(BundleLayout.MANIFEST)) {
            is BundleFile.Content -> file.bytes
            BundleFile.Missing -> return ValidationResult(null, listOf("manifest.json missing"))
            BundleFile.TooLarge -> return ValidationResult(null, listOf("file exceeds size limit: manifest.json"))
            BundleFile.Unsafe -> return ValidationResult(null, listOf("path escapes the bundle: manifest.json"))
        }
        val manifestText = manifestBytes.utf8()
        val manifest = try {
            MemCodec.decode<MemManifest>(manifestText)
        } catch (_: SerializationException) {
            return ValidationResult(null, ManifestDiagnostics.issues(manifestText))
        }

        val issues = mutableListOf<String>()
        if (major(manifest.format) != major(MemFormat.VERSION)) {
            issues += "major format mismatch: bundle ${manifest.format} vs reader ${MemFormat.VERSION}"
        }
        if (trustedKeys.isNotEmpty()) signatureIssue(files, manifestBytes, trustedKeys)?.let { issues += it }
        val content = mutableMapOf<String, ByteString>()
        for (entry in manifest.files) {
            when (val file = files.read(entry.path)) {
                BundleFile.Unsafe -> issues += "path escapes the bundle: ${entry.path}"
                BundleFile.TooLarge -> issues += "file exceeds size limit: ${entry.path}"
                BundleFile.Missing -> issues += "listed file missing: ${entry.path}"
                is BundleFile.Content -> {
                    content[entry.path] = file.bytes
                    if (Hashing.sha256Hex(file.bytes) != entry.sha256) issues += "checksum mismatch: ${entry.path}"
                    if (file.bytes.size.toLong() != entry.bytes) issues += "byte-count mismatch: ${entry.path}"
                }
            }
        }
        files.unlisted(manifest.files.map { it.path }.toSet()).mapTo(issues) { "unlisted file present: $it" }
        for (kind in MemKind.entries) {
            val lines = content[BundleLayout.items(kind.wireName)]?.recordLines().orEmpty()
            if (!lines.all { parses(kind, it) }) issues += "malformed ${kind.wireName} record"
        }
        if (manifest.bundleDigest != null) digestIssue(files, manifest.bundleDigest)?.let { issues += it }
        return ValidationResult(manifest, issues)
    }

    private fun major(version: String): String = version.substringBefore('.')

    private fun parses(kind: MemKind, line: String): Boolean = try {
        MemCodec.decode(kind.serializer, line)
        true
    } catch (_: SerializationException) {
        false
    }

    private fun signatureIssue(files: BundleFiles, manifest: ByteString, trustedKeys: Collection<PortableVerifyingKey>): String? {
        val signature = files.read(BundleLayout.SIGNATURE) as? BundleFile.Content
            ?: return "manifest.sig missing (signature required)"
        val valid = PortableSigning.verify(signature.bytes.utf8().trim(), manifest, trustedKeys)
        return if (valid) null else "manifest signature invalid or not signed by a trusted key"
    }

    private fun digestIssue(files: BundleFiles, digest: String): String? = when (val file = files.read(BundleLayout.CHECKSUMS)) {
        is BundleFile.Content ->
            if (Hashing.sha256Hex(file.bytes) == digest) null
            else "bundleDigest mismatch: CHECKSUMS does not hash to the manifest's bundleDigest"
        BundleFile.TooLarge -> "CHECKSUMS exceeds size limit"
        else -> "bundleDigest declared but CHECKSUMS is missing"
    }
}
