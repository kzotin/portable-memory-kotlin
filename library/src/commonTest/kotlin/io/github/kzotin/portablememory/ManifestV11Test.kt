package io.github.kzotin.portablememory

import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class ManifestV11Test {
    private val bundles = Bundles()

    @Test
    fun manifestCarriesFormat11Fields() = runTest {
        val store = TestStore().apply { seed(episode("a", time = T_OLD)); seed(episode("b", time = T_NEW)) }
        val dir = bundles.dir("a.mem")
        val manifest = bundles.exporter.export(store, dir)
        assertEquals("1.2.0", manifest.format)
        assertEquals(Hashing.sha256Hex(bundles.text(dir / "CHECKSUMS")), manifest.bundleDigest)
        val fields = MemCodec.parse(bundles.text(dir / "manifest.json")).fields!!
        assertEquals("1.2.0" to MemFormat.SPEC_URL, fields["format"].text to fields["specURL"].text)
        assertEquals(setOf("from", "to"), fields["coverage"].fields!!.keys)
        assertTrue("scopes" !in fields, "an absent field is not written as null")
        val written = MemCodec.decode<MemManifest>(bundles.text(dir / "manifest.json"))
        assertEquals(manifest, written.copy(createdAt = manifest.createdAt), "only the parts of a second are lost")
    }

    @Test
    fun evidencePackManifestCarriesDigest() = runTest {
        val dir = bundles.dir("evidence.mem")
        val manifest = bundles.exporter.exportEvidencePack(fullStore(), dir)
        assertEquals(MemFormat.SPEC_URL, manifest.specURL)
        assertEquals(Hashing.sha256Hex(bundles.text(dir / "CHECKSUMS")), manifest.bundleDigest)
        assertEquals(null to null, manifest.coverage to manifest.scopes)
    }

    @Test
    fun scopesEnumerateContextIDsSortedAndUnique() = runTest {
        val store = TestStore()
        listOf("ctx_team", "ctx_personal", "ctx_team", null, "").forEachIndexed { i, id ->
            store.seed(episode("ep_$i", time = T_NEW + i.days, contextID = id))
        }
        store.seed(context("ctx_org"))
        val manifest = bundles.exporter.export(store, bundles.dir("a.mem"))
        assertEquals(listOf("ctx_org", "ctx_personal", "ctx_team"), manifest.scopes)
        assertEquals(MemCoverage(T_NEW, T_NEW + 4.days), manifest.coverage)
    }

    @Test
    fun incrementalCoverageDescribesOnlyTheBundle() = runTest {
        val store = TestStore().apply { seed(episode("old", time = T_OLD)); seed(episode("new", time = T_NEW)) }
        val manifest = bundles.exporter.export(store, bundles.dir("a.mem"), ExportMode.INCREMENTAL, CUTOFF)
        assertEquals(MemCoverage(T_NEW, T_NEW), manifest.coverage)
    }

    @Test
    fun incrementalScopesUnionDeltaEpisodesWithAllContexts() = runTest {
        val store = TestStore().apply {
            seed(episode("old", time = T_OLD, contextID = "ctx_old"))
            seed(episode("new", contextID = "ctx_new"))
            seed(context("ctx_always"))
        }
        val manifest = bundles.exporter.export(store, bundles.dir("a.mem"), ExportMode.INCREMENTAL, CUTOFF)
        assertEquals(listOf("ctx_always", "ctx_new"), manifest.scopes)
    }

    @Test
    fun emptyBundleOmitsCoverageAndScopesButHasDigest() = runTest {
        val dir = bundles.dir("a.mem")
        val manifest = bundles.exporter.export(TestStore(), dir)
        assertEquals(null, manifest.coverage)
        assertEquals(null, manifest.scopes)
        assertEquals(Hashing.sha256Hex(bundles.text(dir / "CHECKSUMS")), manifest.bundleDigest)
        assertEquals(emptyList(), bundles.validator.validate(dir).issues)
    }

    @Test
    fun validatorVerifiesBundleDigest() = runTest {
        fun issues(dir: okio.Path) = bundles.validator.validate(dir).issues.joinToString()
        var dir = bundles.export(fullStore())
        bundles.write(dir / "CHECKSUMS", bundles.text(dir / "CHECKSUMS") + "0".repeat(64) + "  items/evil.jsonl\n")
        assertContains(issues(dir), "bundleDigest mismatch")
        dir = bundles.export(fullStore())
        bundles.editManifest(dir) { it.copy(bundleDigest = "f".repeat(64)) }
        assertContains(issues(dir), "bundleDigest mismatch")
        dir = bundles.export(fullStore())
        bundles.files.delete(dir / "CHECKSUMS")
        assertContains(issues(dir), "CHECKSUMS is missing")
    }

    @Test
    fun forwardCompatUnknownManifestKeysAreIgnored() = runTest {
        val dir = bundles.export(fullStore())
        val path = dir / "manifest.json"
        bundles.write(path, Interop.mergeExt(bundles.text(path), """{"futureField":{"x":1},"visibility":{"private":3}}"""))
        assertEquals(emptyList(), bundles.validator.validate(dir).issues)
        assertEquals(1, bundles.importer.importBundle(TestStore(), dir).applied["episode"])
    }

    @Test
    fun coverageAndScopesPropertiesRandom() = runTest {
        val random = Random(20_260_914)
        val pool = listOf("ctx_a", "ctx_b", "ctx_c", "ctx_д", "ctx_～", "ctx_😀")
        repeat(20) { round ->
            val store = TestStore()
            val times = List(1 + random.nextInt(9)) { Instant.fromEpochSeconds(random.nextLong(2_000_000_000)) }
            val scopes = mutableSetOf<String>()
            times.forEachIndexed { i, time ->
                val id = pool.random(random).takeIf { random.nextBoolean() }
                if (id != null) scopes += id
                store.seed(episode("ep_$i", time = time, contextID = id))
            }
            val dir = bundles.dir("random$round.mem")
            val manifest = bundles.exporter.export(store, dir)
            assertEquals(MemCoverage(times.min(), times.max()), manifest.coverage)
            assertEquals(pool.filter { it in scopes }.ifEmpty { null }, manifest.scopes)
            assertTrue(bundles.validator.validate(dir).ok)
        }
    }
}
