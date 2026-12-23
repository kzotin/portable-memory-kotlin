package io.github.kzotin.portablememory

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PortableMemoryTest {
    private val bundles = Bundles()

    @Test
    fun roundTripLosslessAndIdempotent() = runTest {
        val a = TestStore()
        a.seed(episode("ep_a", "alpha"))
        a.seed(episode("ep_b", "beta"))
        a.seed(entity("ent_1"))
        a.seed(edge("edge_1", "ent_1", "ent_1"))
        val manifest = bundles.exporter.export(a, bundles.dir("rt.mem"))
        assertEquals(mapOf("episode" to 2L, "entity" to 1L, "edge" to 1L), manifest.counts)

        val c = TestStore()
        val report = bundles.importer.importBundle(c, bundles.dir("rt.mem"))
        assertEquals(manifest.counts, report.applied)
        assertEquals(a.records, c.records)
        bundles.importer.importBundle(c, bundles.dir("rt.mem"))
        assertEquals(a.records, c.records, "a second import changes nothing")
    }

    @Test
    fun tombstoneFirstNoResurrection() = runTest {
        val a = TestStore()
        a.seed(episode("ep_x", "secret"))
        a.seed(episode("ep_y", "ordinary"))
        val all = bundles.export(a, "all.mem")
        a.applyTombstone(tombstone("tomb_1", "ep_x"))
        val deleted = bundles.export(a, "del.mem")

        val d = TestStore()
        assertEquals(1, bundles.importer.importBundle(d, deleted).tombstonesApplied)
        assertEquals(1, bundles.importer.importBundle(d, all).skippedTombstoned)
        assertEquals(setOf("ep_y"), d.ids(MemKind.EPISODE))
    }

    @Test
    fun tombstoneNonEpisodeKindsNotResurrected() = runTest {
        val a = TestStore()
        a.seed(entity("ent_keep"))
        a.seed(entity("ent_kill"))
        a.seed(edge("edge_self", "ent_keep", "ent_keep"))
        a.seed(edge("edge_dep", "ent_keep", "ent_kill"))
        a.seed(edge("edge_kill", "ent_keep", "ent_keep"))
        val all = bundles.export(a, "all.mem")
        a.applyTombstone(tombstone("tb_ent", "ent_kill", "entity"))
        a.applyTombstone(tombstone("tb_edge", "edge_kill", "edge"))
        val deleted = bundles.export(a, "del.mem")

        val d = TestStore()
        bundles.importer.importBundle(d, deleted)
        val report = bundles.importer.importBundle(d, all)
        assertEquals(setOf("ent_keep"), d.ids(MemKind.ENTITY))
        assertEquals(setOf("edge_self"), d.ids(MemKind.EDGE))
        assertTrue(report.skippedTombstoned >= 3)
    }

    @Test
    fun extNumbersUseCanonicalShortestForm() = runTest {
        val a = TestStore()
        a.seed(episode("ep_n"), """{"vendorScore":0.92,"vendorCount":3,"vendorFlag":true}""")
        val dir = bundles.export(a)
        val line = bundles.text(dir / "items/episode.jsonl")
        for (part in listOf("\"confidence\":0.7,", "\"vendorScore\":0.92}", "\"vendorCount\":3,", "\"vendorFlag\":true,")) {
            assertContains(line, part)
        }
        val c = TestStore()
        bundles.importer.importBundle(c, dir)
        assertEquals(line, bundles.text(bundles.export(c, "b.mem") / "items/episode.jsonl"))
    }

    @Test
    fun foreignFieldsRoundTripViaExt() = runTest {
        val a = TestStore()
        val foreign = """{"vendorScore":0.91,"vendorTag":"alpha"}"""
        a.seed(episode("ep_e"), foreign)
        val dir = bundles.export(a)
        val c = TestStore()
        bundles.importer.importBundle(c, dir)
        assertEquals(foreign, c.ext[MemKind.EPISODE]?.get("ep_e"))
        assertEquals(dataFiles(bundles.files, dir), dataFiles(bundles.files, bundles.export(c, "b.mem")))
    }

    @Test
    fun unknownKindRoundTripsVerbatim() = runTest {
        val lines = listOf("""{"id":"vt_1","blob":"opaque"}""", """   {"id":"vt_2","pad":true}   """)
        val a = TestStore()
        a.passthrough["vendorThing"] = lines
        val dir = bundles.dir("a.mem")
        assertEquals(2, bundles.exporter.export(a, dir).counts["vendorThing"])
        val c = TestStore()
        bundles.importer.importBundle(c, dir)
        assertEquals(lines, c.passthrough["vendorThing"])
    }

    @Test
    fun reExportClearsStaleFiles() = runTest {
        val a = TestStore()
        a.seed(episode("ep_s"))
        val dir = bundles.export(a)
        bundles.write(dir / "items/episode_OLD.jsonl", "{}\n")
        bundles.write(dir / "manifest.sig", "old signature")
        bundles.write(dir / "notes.txt", "the user's own file")
        bundles.export(a)
        assertFalse(bundles.files.exists(dir / "items/episode_OLD.jsonl"))
        assertFalse(bundles.files.exists(dir / "manifest.sig"))
        assertTrue(bundles.files.exists(dir / "notes.txt"))
        assertEquals(emptyList(), bundles.validator.validate(dir).issues)
    }

    @Test
    fun rejectsManifestPathTraversal() = runTest {
        val dir = bundles.export(fullStore())
        bundles.editManifest(dir) { it.copy(files = it.files + MemFileEntry("../../../../etc/passwd", "0".repeat(64), 0)) }
        assertContains(bundles.validator.validate(dir).issues, "path escapes the bundle: ../../../../etc/passwd")
        assertRefused(dir)
    }

    @Test
    fun validatorDetectsTamper() = runTest {
        val dir = bundles.export(fullStore())
        assertTrue(bundles.validator.validate(dir).ok)
        bundles.write(dir / "items/episode.jsonl", """{"id":"ep_tampered"}""")
        assertEquals(
            listOf("checksum mismatch: items/episode.jsonl", "byte-count mismatch: items/episode.jsonl", "malformed episode record"),
            bundles.validator.validate(dir).issues,
        )
        assertRefused(dir)
    }

    // Tests that the Swift suite does not have.

    @Test
    fun unlistedAndMissingFilesAreRefused() = runTest {
        val dir = bundles.export(fullStore())
        bundles.write(dir / "items/evil.jsonl", "{}\n")
        assertContains(bundles.validator.validate(dir).issues, "unlisted file present: items/evil.jsonl")
        assertRefused(dir)

        val missing = bundles.export(fullStore(), "b.mem")
        bundles.files.delete(missing / "items/chunk.jsonl")
        assertContains(bundles.validator.validate(missing).issues, "listed file missing: items/chunk.jsonl")
        assertRefused(missing)
    }

    @Test
    fun aMissingManifestIsReported() = runTest {
        assertEquals(listOf("manifest.json missing"), bundles.validator.validate(bundles.dir("none")).issues)
        assertFailsWith<MemImportException.ManifestMissing> { bundles.importer.importBundle(TestStore(), bundles.dir("none")) }
    }

    @Test
    fun filesAboveTheLimitAreRefused() = runTest {
        val dir = bundles.export(TestStore().apply { seed(episode("ep_1", "x".repeat(5_000))) })
        val large = "file exceeds size limit: "
        assertContains(BundleValidator(bundles.files, 4_000).validate(dir).issues, large + "items/episode.jsonl")
        assertEquals(listOf(large + "manifest.json"), BundleValidator(bundles.files, 100).validate(dir).issues)
        for (limit in listOf(4_000L, 100L)) {
            val store = TestStore()
            assertFailsWith<MemImportException.ChecksumMismatch> { BundleImporter(bundles.files, limit).importBundle(store, dir) }
            assertEquals(emptyList(), store.writes)
        }
    }

    @Test
    fun aBrokenRecordStopsTheImportBeforeTheFirstWrite() = runTest {
        val dir = bundles.export(fullStore())
        // The checksums are correct. Only the last kind in the import order is broken.
        bundles.replaceData(dir, "items/secretRef.jsonl", "{\"id\":\"sec_1\"}\n")
        assertEquals(listOf("malformed secretRef record"), bundles.validator.validate(dir).issues)
        val store = TestStore()
        assertFailsWith<SerializationException> { bundles.importer.importBundle(store, dir) }
        assertEquals(emptyList(), store.writes)
    }

    @Test
    fun aDryRunWritesNothing() = runTest {
        val dir = bundles.export(fullStore())
        val store = TestStore()
        val report = bundles.importer.importBundle(store, dir, dryRun = true)
        assertEquals(1, report.tombstonesApplied)
        assertEquals(MemKind.entries.associate { it.wireName to 1L }, report.applied)
        assertEquals(emptyList(), store.writes)
    }

    @Test
    fun embeddingsOfAnotherSizeAreRefused() = runTest {
        val dir = bundles.export(fullStore())
        bundles.editManifest(dir) { it.copy(embeddingsIncluded = true, embeddingDim = 16) }
        val error = assertFailsWith<MemImportException.DimensionMismatch> { bundles.importer.importBundle(TestStore(), dir) }
        assertEquals(8L to 16L, error.expected to error.got)
    }

    @Test
    fun aStoreErrorLeavesTheOlderBundleAsItWas() = runTest {
        val dir = bundles.export(fullStore())
        val before = dataFiles(bundles.files, dir)
        val broken = object : TestStore() {
            override suspend fun exportSecretRefs(): List<PortableSecretRef> = error("database is closed")
        }
        assertFailsWith<IllegalStateException> { bundles.exporter.export(broken, dir) }
        assertEquals(before, dataFiles(bundles.files, dir))
        assertTrue(bundles.validator.validate(dir).ok)
    }

    @Test
    fun unsafePassthroughNamesAreRefused() = runTest {
        for (kind in listOf("", "../x", "a/b", "a\\b", "C:x")) {
            val store = TestStore().apply { passthrough[kind] = listOf("{}") }
            assertFailsWith<IllegalArgumentException>("accepted: $kind") { bundles.export(store) }
        }
        // The host cannot replace a native stream either.
        val store = TestStore().apply { passthrough["episode"] = listOf("{}") }
        assertEquals(emptyMap(), bundles.exporter.export(store, bundles.dir("n.mem")).counts)
    }

    @Test
    fun anotherMajorVersionIsReported() = runTest {
        val dir = bundles.export(fullStore())
        bundles.editManifest(dir) { it.copy(format = "2.0.0") }
        assertEquals(listOf("major format mismatch: bundle 2.0.0 vs reader 1.2.0"), bundles.validator.validate(dir).issues)
    }

    private suspend fun assertRefused(dir: okio.Path) {
        val store = TestStore()
        assertFailsWith<MemImportException.ChecksumMismatch> { bundles.importer.importBundle(store, dir) }
        assertEquals(emptyList(), store.writes, "a refused bundle must not change the store")
    }
}
