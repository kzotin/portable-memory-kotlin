package io.github.kzotin.portablememory

import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.SpecificationVersion
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Tests that need the file system of the computer. */
class RealFilesTest {
    @TempDir
    lateinit var temp: File
    private val files = FileSystem.SYSTEM
    private val root: Path get() = temp.toOkioPath()

    private suspend fun assertRefused(dir: Path, name: String) {
        assertTrue("path escapes the bundle: $name" in BundleValidator().validate(dir).issues, name)
        val store = TestStore()
        assertFailsWith<MemImportException.ChecksumMismatch> { BundleImporter().importBundle(store, dir) }
        assertEquals(emptyList(), store.writes)
    }

    @Test
    fun aSymlinkedFileIsRefused() = runTest {
        val dir = root / "a.mem"
        BundleExporter().export(fullStore(), dir)
        val file = dir / "items/episode.jsonl"
        // The content is correct, so only the link check can refuse it.
        files.atomicMove(file, root / "outside.jsonl")
        files.createSymlink(file, root / "outside.jsonl")
        assertRefused(dir, "items/episode.jsonl")
        // A link that points into the bundle, and a link that points to nothing.
        files.delete(file)
        files.copy(root / "outside.jsonl", dir / "copy.jsonl")
        files.createSymlink(file, dir / "copy.jsonl")
        assertRefused(dir, "items/episode.jsonl")
        files.delete(dir / "copy.jsonl")
        assertRefused(dir, "items/episode.jsonl")
    }

    @Test
    fun aSymlinkedFolderIsRefused() = runTest {
        val dir = root / "a.mem"
        BundleExporter().export(fullStore(), dir)
        files.atomicMove(dir / "items", root / "outside")
        files.createSymlink(dir / "items", root / "outside")
        assertRefused(dir, "items/episode.jsonl")
    }

    @Test
    fun aSymlinkedManifestIsRefused() = runTest {
        val dir = root / "a.mem"
        BundleExporter().export(fullStore(), dir)
        files.atomicMove(dir / "manifest.json", root / "manifest.json")
        files.createSymlink(dir / "manifest.json", root / "manifest.json")
        assertRefused(dir, "manifest.json")
    }

    @Test
    fun aBundleBehindASymlinkAndARelativePathWork() = runTest {
        BundleExporter().export(fullStore(), root / "a.mem")
        files.createSymlink(root / "link.mem", root / "a.mem")
        assertEquals(emptyList(), BundleValidator().validate(root / "link.mem").issues)
        val relative = root.relativeTo(files.canonicalize(".".toPath())) / "a.mem"
        assertEquals(emptyList(), BundleValidator().validate(relative).issues)
    }

    @Test
    fun exportsPassTheJSONSchemas() = runTest {
        // CI gives the same bundles to the Python validator.
        val samples = checkNotNull(System.getProperty("portablememory.samples")).toPath()
        val source = fullStore().apply {
            audit += auditRecord("ep_gone")
            passthrough["example.note"] = listOf("""{"id":"note_1"}""")
            seed(episode("ep_～😀", "emoji 😀 and \u2028"), """{"x-small":0.00001,"x-large":12345678901234567890}""")
        }
        val key = PortableSigningKey((0..31).map(Int::toByte).toByteArray().toByteString())
        BundleExporter().export(source, samples / "full.mem", signingKey = key)
        BundleExporter().export(source, samples / "incremental.mem", ExportMode.INCREMENTAL, CUTOFF)
        BundleExporter().exportEvidencePack(source, samples / "evidence.mem")

        val registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
        fun check(schemaName: String, line: String) {
            val schema = registry.getSchema(Repository.text(Repository.root / "Schemas/$schemaName.schema.json"))
            assertEquals(emptyList(), schema.validate(line, InputFormat.JSON).map { it.toString() }, schemaName)
        }
        for (name in listOf("full.mem", "incremental.mem", "evidence.mem")) {
            check("manifest", Repository.text(samples / name / "manifest.json"))
            assertEquals(emptyList(), BundleValidator().validate(samples / name).issues)
        }
        for (file in files.listRecursively(samples / "full.mem").filter { it.name.endsWith(".jsonl") && it.name != "example.note.jsonl" }) {
            val schema = file.name.removeSuffix(".jsonl").let { if (it == "tombstones") "tombstone" else it }
            Repository.text(file).trimEnd('\n').split('\n').forEach { check(schema, it) }
        }
    }
}
