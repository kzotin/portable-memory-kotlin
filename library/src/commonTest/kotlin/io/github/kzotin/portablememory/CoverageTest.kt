package io.github.kzotin.portablememory

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CoverageTest {
    private val bundles = Bundles()

    @Test
    fun allFifteenKindsRoundTripByteIdentically() = runTest {
        val first = bundles.dir("a.mem")
        val manifest = bundles.exporter.export(fullStore(), first)
        val oneEach = MemKind.entries.associate { it.wireName to 1L }
        assertEquals(oneEach + ("tombstone" to 1L), manifest.counts)
        assertEquals(emptyList(), bundles.validator.validate(first).issues)

        val target = TestStore()
        val report = bundles.importer.importBundle(target, first)
        assertEquals(oneEach, report.applied)
        assertEquals(1, report.warnings.size, "the secret values are not in the bundle")
        assertEquals(listOf("tombstone") + MemKind.importOrder.map { it.wireName }, target.writes)
        assertEquals(dataFiles(bundles.files, first), dataFiles(bundles.files, bundles.export(target, "b.mem")))
    }

    @Test
    fun auditLogIsExportedButNotImportedIntoTheStore() = runTest {
        val source = fullStore().apply { audit += auditRecord("ep_gone") }
        val dir = bundles.dir("a.mem")
        assertEquals(1, bundles.exporter.export(source, dir).counts["audit"])
        val target = TestStore()
        bundles.importer.importBundle(target, dir)
        assertEquals(emptyList(), target.audit)
        assertEquals(null, bundles.exporter.export(source, dir, level = ConformanceLevel.L0).counts["audit"])
    }

    @Test
    fun incrementalSinceSemantics() = runTest {
        val source = fullStore().apply {
            audit += auditRecord("ep_gone")
            seed(episode("ep_old", time = T_OLD))
            seed(PortableResource("res_old", "file:///old", "text/plain", "sha256:cd", "t", "s", T_OLD, T_OLD))
            seed(PortableChunk("chunk_old", "res_old", 0, "old", "low"))
            seed(episode("ep_cutoff", time = CUTOFF))
            tombstones += tombstone("tomb_old", "ep_ancient", time = T_OLD)
            audit += auditRecord("ep_ancient", T_OLD)
        }
        val dir = bundles.dir("inc.mem")
        val manifest = bundles.exporter.export(source, dir, ExportMode.INCREMENTAL, CUTOFF)
        assertEquals(ExportMode.INCREMENTAL, manifest.exportMode)
        assertEquals(CUTOFF, manifest.since)
        assertEquals(2, manifest.counts["episode"], "the cutoff itself is included")
        for (name in MemKind.entries.map { it.wireName } + listOf("tombstone", "audit") - "episode") {
            assertEquals(1, manifest.counts[name], name)
        }
        val all = dataFiles(bundles.files, dir).values.joinToString()
        for (old in listOf("ep_old", "res_old", "chunk_old", "tomb_old", "ep_ancient")) assertTrue(old !in all, old)

        val full = bundles.exporter.export(source, dir, ExportMode.FULL, CUTOFF)
        assertEquals(3, full.counts["episode"], "a full export ignores the cutoff")
        assertEquals(null, full.since)
    }

    @Test
    fun evidencePackExport() = runTest {
        val source = fullStore().apply { audit += auditRecord("ep_gone") }
        val dir = bundles.dir("evidence.mem")
        val manifest = bundles.exporter.exportEvidencePack(source, dir)
        assertEquals(setOf("audit/log.jsonl", "audit/tombstones.jsonl", "provenance/edges.jsonl"), manifest.files.map { it.path }.toSet())
        assertEquals(listOf("evidence-pack", "proof-of-deletion", "audit", "provenance"), manifest.capabilities)
        assertEquals(mapOf("audit" to 1L, "tombstone" to 1L, "provenanceEdge" to 1L), manifest.counts)
        assertEquals(ConformanceLevel.L3, manifest.conformanceLevel)
        assertEquals(null, manifest.coverage)
        assertEquals(null, manifest.scopes)
        assertEquals(Hashing.sha256Hex(bundles.text(dir / "CHECKSUMS")), manifest.bundleDigest)
        assertEquals(emptyList(), bundles.validator.validate(dir).issues)
    }

    @Test
    fun redactTombstoneSurvivesTheWireWithOpIntact() = runTest {
        val source = fullStore().apply { tombstones += tombstone("tomb_r", "ep_redact_me", op = TombstoneOp.REDACT) }
        val dir = bundles.export(source)
        assertContains(bundles.text(dir / "audit/tombstones.jsonl"), "\"op\":\"redact\"")
        val target = TestStore()
        bundles.importer.importBundle(target, dir)
        assertEquals(TombstoneOp.REDACT, target.tombstones.single { it.id == "tomb_r" }.op)
    }
}
