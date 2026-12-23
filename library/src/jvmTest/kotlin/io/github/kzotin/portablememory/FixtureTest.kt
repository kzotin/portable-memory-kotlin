package io.github.kzotin.portablememory

import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The bundles in Conformance/fixtures. The Python SDK, or Python alone, wrote them. */
class FixtureTest {
    private val fixture12 = Repository.fixtures / "sample-1.2.mem"
    private val bundles = Bundles()

    private suspend fun import(bundle: Path, store: PortableMemoryStore) = BundleImporter().importBundle(store, bundle)

    /** Imports a fixture, exports it again and compares every data file. */
    private suspend fun reexport(bundle: Path, checksums: Boolean = true): TestStore {
        val store = TestStore()
        import(bundle, store)
        val manifest = bundles.exporter.export(store, bundles.dir(bundle.name))
        assertEquals(dataFiles(Repository.files, bundle), dataFiles(bundles.files, bundles.dir(bundle.name)))
        val original = MemCodec.decode<MemManifest>(Repository.text(bundle / "manifest.json"))
        if (checksums) assertEquals(original.bundleDigest, manifest.bundleDigest)
        assertEquals(original.files, manifest.files)
        return store
    }

    @Test
    fun conformanceFixtureValidates() {
        for (name in listOf("sample.mem", "sample-1.1.mem", "sample-1.2.mem", "minimal-1.2.mem")) {
            val result = BundleValidator().validate(Repository.fixtures / name)
            assertEquals(emptyList(), result.issues, name)
            assertNotNull(result.manifest, name)
        }
    }

    @Test
    fun oldBundlesRemainValidAndImportable() = runTest {
        val bundle = Repository.fixtures / "sample.mem"
        val manifest = assertNotNull(BundleValidator().validate(bundle).manifest)
        assertTrue(manifest.format.startsWith("1.0"))
        assertEquals(listOf(null, null, null, null), listOf(manifest.specURL, manifest.coverage, manifest.scopes, manifest.bundleDigest))
        val store = TestStore()
        import(bundle, store)
        assertEquals(manifest.counts["episode"], store.ids(MemKind.EPISODE).size.toLong())
    }

    @Test
    fun fixture11ValidatesWithPythonWrittenDigest() {
        val manifest = assertNotNull(BundleValidator().validate(Repository.fixtures / "sample-1.1.mem").manifest)
        assertEquals("1.1.0", manifest.format)
        assertEquals(MemFormat.SPEC_URL, manifest.specURL)
        assertEquals(listOf("ctx_comms", "ctx_instructions", "ctx_root"), manifest.scopes)
        assertEquals(MemCoverage(Instant.fromEpochSeconds(1_700_000_000), Instant.parse("2026-03-01T00:00:00Z")), manifest.coverage)
        assertEquals(mapOf("context" to 3L, "episode" to 11L), manifest.counts)
    }

    @Test
    fun fixture11ImportsAndReexportsByteIdentically() = runTest {
        val store = reexport(Repository.fixtures / "sample-1.1.mem")
        assertEquals(setOf("ctx_comms", "ctx_instructions", "ctx_root"), store.ids(MemKind.CONTEXT))
    }

    @Test
    fun fixture12ValidatesAndDeclaresExtAllKinds() {
        val manifest = assertNotNull(BundleValidator().validate(fixture12).manifest)
        assertEquals("1.2.0", manifest.format)
        assertTrue(manifest.capabilities.containsAll(listOf("ext", "ext:all-kinds")))
        assertEquals(
            mapOf(
                "category" to 1L, "context" to 3L, "edge" to 1L, "entity" to 2L, "episode" to 11L, "episodeLink" to 1L,
                "fact" to 2L, "factLink" to 1L, "preference" to 2L,
            ),
            manifest.counts,
        )
    }

    @Test
    fun fixture12ImportsKeepingEveryKindsExtAndReexportsByteIdentically() = runTest {
        val store = reexport(fixture12)
        val expected = mapOf(
            MemKind.EPISODE to """{"x-vendor":{"score":0.7,"tags":["b","a"]}}""",
            MemKind.CONTEXT to """{"visibility":"team"}""",
            MemKind.ENTITY to """{"x-crm":{"id":4711,"tier":"gold"}}""",
            MemKind.EDGE to """{"x-weight":0.25}""",
            MemKind.FACT to """{"x-rank":3,"x-source":"crm"}""",
            MemKind.FACT_LINK to """{"x-note":"derived"}""",
            MemKind.EPISODE_LINK to """{"x-origin":"manual"}""",
            MemKind.PREFERENCE to """{"x-updated":"2026-01-01"}""",
            MemKind.CATEGORY to """{"x-color":"#ff0"}""",
        )
        assertEquals(expected, store.ext.mapValues { it.value.values.single() })
        assertEquals("ent_alice", store.ext[MemKind.ENTITY]!!.keys.single())
        assertEquals(Hashing.sha256Hex("""{"key":"theme","value":"dark"}"""), store.ext[MemKind.PREFERENCE]!!.keys.single())
        val link = store.records[MemKind.FACT_LINK]!!.values.single()
        assertEquals(Hashing.sha256Hex(link.nativeLine()), store.ext[MemKind.FACT_LINK]!!.keys.single())
    }

    @Test
    fun fixture12CarriesProvenanceOnEveryKindAndImportsIt() = runTest {
        val store = TestStore()
        import(fixture12, store)
        fun claim(kind: MemKind, id: String) = store.records[kind]!!.getValue(id) as PortableClaim
        assertEquals(setOf<String?>("imported"), store.records[MemKind.EPISODE]!!.values.map { (it as PortableClaim).claimClass }.toSet())
        assertEquals("asserted", claim(MemKind.ENTITY, "ent_alice").claimClass)
        assertEquals("user:alice@example.com", claim(MemKind.ENTITY, "ent_alice").assertedBy)
        assertEquals(null, claim(MemKind.ENTITY, "ent_macpaw").claimClass)
        assertEquals("model:example-llm@2026-01", claim(MemKind.EDGE, "edge_alice_macpaw").assertedBy)
        assertEquals("merged", claim(MemKind.FACT, "fact_2").claimClass)
        assertEquals(listOf("fact_0a", "fact_0b"), claim(MemKind.FACT, "fact_2").mergedFrom)
    }

    @Test
    fun theMinimalFixtureImportsAndReexportsItsDataFilesByteForByte() = runTest {
        val bundle = Repository.fixtures / "minimal-1.2.mem"
        val manifest = assertNotNull(BundleValidator().validate(bundle).manifest)
        assertEquals(ConformanceLevel.L0, manifest.conformanceLevel)
        assertEquals(mapOf("episode" to 1L, "example.note" to 1L, "tombstone" to 1L), manifest.counts)
        assertEquals(listOf("tombstones"), manifest.capabilities)
        val listed = Repository.text(bundle / "CHECKSUMS").trim().lines().map { it.substringAfterLast(' ') }
        assertEquals(listed, manifest.files.map { it.path })
        assertFalse("manifest.json" in listed)
        val store = reexport(bundle, checksums = false)
        assertEquals(setOf("ep_tea"), store.ids(MemKind.EPISODE))
        assertEquals(setOf("ep_old"), store.tombstonedTargetIDs())
        assertEquals(setOf("example.note"), store.passthrough.keys)
    }

    @Test
    fun episodeOnlyStoreKeepsWorkingAndDropsOtherKindsExtSilently() = runTest {
        // An app from the 1.0 time: foreign fields for episodes only.
        val legacy = object : PortableMemoryStore {
            val episodes = mutableListOf<PortableEpisode>()
            val episodeExt = mutableMapOf<String, String>()
            val entities = mutableListOf<PortableEntity>()
            override suspend fun exportEpisodes() = episodes
            override suspend fun exportEpisodeExt() = episodeExt
            override suspend fun exportEntities() = entities
            override suspend fun importEpisode(episode: PortableEpisode, ext: String?) {
                episodes += episode
                if (ext != null) episodeExt[episode.id] = ext
            }
            override suspend fun importEntity(entity: PortableEntity) {
                entities += entity
            }
        }
        import(fixture12, legacy)
        assertEquals(listOf(11, 1, 2), listOf(legacy.episodes.size, legacy.episodeExt.size, legacy.entities.size))
        val dir = bundles.export(legacy)
        assertEquals(Repository.text(fixture12 / "items/episode.jsonl"), bundles.text(dir / "items/episode.jsonl"))
        assertFalse("x-crm" in bundles.text(dir / "items/entity.jsonl"))
    }

    @Test
    fun rowsAreOrderedByNativeLineNotByMergedLine() = runTest {
        val store = TestStore()
        store.seed(entity("ent_first", listOf("n")), """{"aaa":1}""")
        store.seed(entity("ent_second", listOf("m")))
        val lines = bundles.text(bundles.export(store) / "items/entity.jsonl").lines()
        assertTrue("ent_second" in lines[0])
        assertTrue(lines[1].startsWith("""{"aaa":1,"aliases":["n"]"""))
    }

    @Test
    fun manifestDiagnosticsMatchTheVectors() {
        val cases = Repository.json(Repository.vectors / "manifest-diagnostics.json").getValue("cases").items!!
        assertTrue(cases.isNotEmpty())
        for ((i, case) in cases.withIndex()) {
            val fields = case.fields!!
            val dir = bundles.dir("case$i")
            bundles.write(dir / "manifest.json", fields["manifest"].text!!)
            val result = bundles.validator.validate(dir)
            assertEquals(null, result.manifest)
            assertEquals(fields["issues"].items!!.map { it.text }, result.issues, fields["name"].text)
        }
    }

    @Test
    fun aManifestWithNothingToNameGetsTheBareMessage() {
        val manifest = Repository.text(fixture12 / "manifest.json")
        assertEquals(listOf(ManifestDiagnostics.PREFIX), ManifestDiagnostics.issues(manifest))
    }
}
