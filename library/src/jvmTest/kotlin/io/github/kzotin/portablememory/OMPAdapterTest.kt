package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.adapters.OMPAdapter
import io.github.kzotin.portablememory.adapters.OMPAdapterException
import io.github.kzotin.portablememory.adapters.OMPImport
import kotlinx.coroutines.test.runTest
import okio.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class OMPAdapterTest {
    private val bundles = Bundles()
    private val adapter = OMPAdapter(bundles.files)
    private val ompFixture = Repository.fixtures / "omp/sample-1.2"
    private val stamp = "2023-11-14T22:13:20Z"
    private val origin = "store:6f1c2a9e"
    private val foreignManifest =
        """{"protocol_version":"0.6","origin":"$origin","exported_at":"2026-11-25T18:00:00Z","profiles":["minimal"]}"""

    /** The fixture sample-1.2.mem in the in-memory file system. */
    private val fixture: Path = bundles.dir("sample-1.2.mem").also { target ->
        for ((name, text) in dataFiles(Repository.files, Repository.fixtures / "sample-1.2.mem")) bundles.write(target / name, text)
        bundles.write(target / "manifest.json", Repository.text(Repository.fixtures / "sample-1.2.mem/manifest.json"))
    }

    /** The example in the OMP draft. */
    private val example = json(
        """{"identifier": "9b2e7c14", "protocol_version": "0.6", "path": "team/preferences/status-update-day.md",
         "title": "Status updates move to Friday", "media_type": "text/markdown", "tags": ["preference", "team-process"],
         "scope": ["team:platform"], "created_at": "2026-09-15T09:30:00Z", "valid_from": "2026-09-15T00:00:00Z",
         "version": {"value": 2, "comparator": "integer"}, "checksum": "sha256:9f2c",
         "provenance": [
           {"id": "user:jordan", "kind": "human", "contribution": "instructed", "at": "2026-09-15T09:28:00Z"},
           {"id": "agent:notes-assistant", "kind": "agent", "contribution": "authored", "name": "example-model-1"}],
         "evidence": [{"ref": "transcripts/2026-09-15-standup#turn-14", "relation": "stated"},
           {"ref": "https://wiki.example.com/team/process", "relation": "observed", "dangling": true}],
         "links": [{"target": "9b2e7c14", "version": 1, "rel": "supersedes"}], "weight": 1.7,
         "body": "Status updates are due Fridays from Sep 15. They were due Tuesdays before that."}""",
    )

    private fun json(text: String) = MemCodec.parse(text) as JsonValue.Object
    private fun mem(identifier: String, extra: String = "{}") = JsonValue.Object(
        json("""{"media_type":"text/markdown","created_at":"2026-10-14T00:00:00Z","body":"The user prefers concise answers."}""").fields +
            json(extra).fields + ("identifier" to JsonValue.Text(identifier)),
    )

    private fun ompDir(vararg memories: JsonValue): Path = bundles.dir("foreign").also { dir ->
        bundles.write(dir / "memories.jsonl", memories.joinToString("") { MemCodec.line(it) + "\n" })
        bundles.write(dir / "manifest.json", foreignManifest)
    }

    private fun memories(dir: Path) = bundles.text(dir / "memories.jsonl").lines().filter { it.isNotEmpty() }.map(::json)
    private fun byIdentifier(dir: Path) = memories(dir).associateBy { it["identifier"].text!! }
    private fun export(bundle: Path, origin: String? = null): Path =
        bundles.dir("omp").also { adapter.toOMP(bundle, it, origin) }

    private fun assertField(expected: String, memory: JsonValue.Object, key: String) =
        assertEquals(expected, memory[key]?.let(MemCodec::line), key)

    private suspend fun episodes(bundle: Path): Map<String, PortableEpisode> {
        val store = TestStore()
        bundles.importer.importBundle(store, bundle)
        return store.exportEpisodes().associateBy { it.metadata.getValue("omp_identifier") }
    }

    // .mem → OMP

    @Test
    fun exportMatchesTheConformanceFixture() {
        val out = bundles.dir("omp")
        val report = adapter.toOMP(fixture, out)
        for (name in listOf("manifest.json", "memories.jsonl", "CHECKSUMS")) {
            assertEquals(Repository.text(ompFixture / name), bundles.text(out / name), name)
        }
        assertEquals("portable-memory:portable-memory-fixture/1.2", report.origin)
        assertEquals(24L to 0L, report.memories to report.tombstones)
        assertEquals(Hashing.sha256Hex(bundles.text(out / "CHECKSUMS")), report.checksumsDigest)
        assertEquals(memories(out), adapter.memoryObjects(fixture))
    }

    @Test
    fun exportShapeAndIntegrity() {
        val memories = memories(export(fixture))
        assertEquals(24, memories.map { it["identifier"] }.toSet().size)
        for (memory in memories) {
            assertEquals(OMPAdapter.ompChecksum(memory), memory["checksum"].text)
            assertTrue(memory["body_schema"].text!!.startsWith(OMPAdapter.SCHEMA_BASE))
        }
    }

    @Test
    fun bodiesAreTheBundleLinesAndIdentityIsKindColonKey() {
        val byIdentifier = byIdentifier(export(fixture))
        val alice = byIdentifier.getValue("entity:ent_alice")
        assertContains(bundles.text(fixture / "items/entity.jsonl").lines(), alice["body"].text!!)
        assertContains(alice["body"].text!!, "\"x-crm\"")
        assertField("""["portable-memory","kind:entity","type:person","sensitivity:low","claim:asserted"]""", alice, "tags")
        assertField("""[{"at":"$stamp","contribution":"authored","id":"user:alice@example.com","kind":"human"}]""", alice, "provenance")
        assertContains(byIdentifier, "preference:" + Hashing.sha256Hex("""{"key":"theme","value":"dark"}"""))
    }

    @Test
    fun provenanceEvidenceAndLinksFollowTheRecord() {
        val byIdentifier = byIdentifier(export(fixture))
        val edge = byIdentifier.getValue("edge:edge_alice_macpaw")
        assertField(
            """[{"at":"$stamp","contribution":"authored","id":"model:example-llm@2026-01","kind":"agent","name":"example-llm@2026-01"}]""",
            edge, "provenance",
        )
        assertField("""[{"rel":"relates_to","target":"entity:ent_alice"},{"rel":"relates_to","target":"entity:ent_macpaw"}]""", edge, "links")
        val fact = byIdentifier.getValue("fact:fact_2")
        assertField(
            """[{"rel":"derived_from","target":"fact:fact_0a"},{"rel":"derived_from","target":"fact:fact_0b"},""" +
                """{"rel":"portablememory.refines","target":"fact:fact_1"}]""",
            fact, "links",
        )
        assertEquals("derived", fact["evidence"].items!!.single().fields!!["relation"].text)
        val comms = byIdentifier.getValue("context:ctx_comms")
        assertField("""[{"rel":"portablememory.child_of","target":"context:ctx_root"}]""", comms, "links")
    }

    @Test
    fun supersedesAndTombstonesBothWays() = runTest {
        val store = TestStore().apply {
            seed(edge("e_old", "a", "b").copy(supersededBy = "e_new", tValidTo = T_NEW))
            seed(edge("e_new", "a", "b"))
            tombstones += tombstone("ts1", "ep_gone", op = TombstoneOp.REDACT).copy(reason = "user_request", actor = "user:alice")
            tombstones += tombstone("ts2", "ent_gone", "entity")
                .copy(reason = "older than policy", actor = "retention-job", derived = DerivedRefs(edgeIDs = listOf("e_x"), episodeLinkCount = 2))
        }
        val bundle = bundles.export(store, "s.mem")
        val out = export(bundle)
        assertEquals(listOf(true, true, false, false), memories(out).map { "tombstone" in it.fields })
        val byIdentifier = byIdentifier(out)
        val first = byIdentifier.getValue("episode:ep_gone")
        assertEquals(
            setOf(
                "identifier", "protocol_version", "media_type", "created_at", "tombstone", "forgotten_at", "provenance",
                "portablememory.tombstone_id", "portablememory.op", "reason", "body", "checksum",
            ),
            first.fields.keys,
        )
        assertField("\"\"", first, "body")
        val second = byIdentifier.getValue("entity:ent_gone")
        assertField("\"older than policy\"", second, "portablememory.reason")
        assertField("""{"edgeIDs":["e_x"],"episodeLinkCount":2}""", second, "portablememory.derived")
        assertEquals("system", second["provenance"].items!!.single().fields!!["kind"].text)
        assertContains(MemCodec.line(byIdentifier.getValue("edge:e_new")), """{"rel":"supersedes","target":"edge:e_old"}""")
        assertFalse("supersedes" in MemCodec.line(byIdentifier.getValue("edge:e_old")))

        val back = bundles.dir("back.mem")
        val report = adapter.fromOMP(out, back)
        assertEquals(listOf(2L, 0L), listOf(report.tombstones, report.foreign))
        assertEquals(mapOf("edge" to 2L), report.native)
        assertEquals(dataFiles(bundles.files, bundle), dataFiles(bundles.files, back))
    }

    @Test
    fun roundTripMemToOMPToMemIsByteIdentical() = runTest {
        val all = bundles.export(fullStore().apply { passthrough["vendorNote"] = listOf("""{"id":"n1"}""", """{"text":"no id"}""") }, "all.mem")
        for (bundle in listOf(fixture, all)) {
            val back = bundles.dir("back.mem")
            val report = adapter.fromOMP(export(bundle), back, generator = "test/2")
            assertEquals(dataFiles(bundles.files, bundle), dataFiles(bundles.files, back))
            assertEquals(0L to emptyList<String>(), report.foreign to report.warnings)
            assertEquals("test/2", bundles.validator.validate(back).manifest!!.generator)
        }
    }

    @Test
    fun passthroughKindsTravelAsOpaqueJSON() = runTest {
        val store = TestStore().apply { passthrough["vendorNote"] = listOf("""{"id":"n1","text":"hello"}""", """{"text":"no id"}""") }
        val memories = memories(export(bundles.export(store)))
        assertEquals("vendorNote:n1", memories[0]["identifier"].text)
        for (memory in memories) {
            assertField("""["portable-memory","kind:vendorNote","passthrough"]""", memory, "tags")
            assertFalse("body_schema" in memory.fields)
        }
    }

    // OMP → .mem

    @Test
    fun foreignMemoriesBecomeEpisodesAndGoBackOutUnchanged() = runTest {
        val minimal = mem("MEMORY.md")
        val bundle = bundles.dir("f.mem")
        val report = adapter.fromOMP(ompDir(example, minimal), bundle)
        assertEquals(listOf(2L, 0L, 0L), listOf(report.foreign, report.passthrough, report.tombstones))
        assertEquals(origin, report.origin)
        assertTrue(bundles.validator.validate(bundle).ok)

        val episodes = episodes(bundle)
        val episode = episodes.getValue("9b2e7c14")
        assertEquals(example["body"].text, episode.details)
        assertEquals("Status updates move to Friday", episode.summary)
        assertEquals(Instant.parse("2026-09-15T00:00:00Z") to Instant.parse("2026-09-15T09:30:00Z"), episode.eventTime to episode.ingestionTime)
        assertEquals("asserted" to "user:jordan", episode.claimClass to episode.assertedBy)
        assertEquals(listOf("preference", "team-process"), episode.categories)
        assertEquals("""{"comparator":"integer","value":2}""", episode.metadata["omp_version"])
        assertEquals(origin, episode.metadata["omp_origin"])
        assertEquals(null to null, episodes.getValue("MEMORY.md").let { it.claimClass to it.assertedBy })

        val elsewhere = byIdentifier(export(bundle, "store:elsewhere")).getValue("9b2e7c14")
        assertEquals(JsonValue.Object(example.fields + ("origin" to JsonValue.Text(origin))), elsewhere)
        assertEquals(mapOf("9b2e7c14" to example, "MEMORY.md" to minimal), byIdentifier(export(bundle, origin)))
    }

    @Test
    fun claimClassMappingFromOMPProvenance() = runTest {
        val bundle = bundles.dir("c.mem")
        adapter.fromOMP(
            ompDir(
                mem("plain"),
                mem("agent-authored", """{"provenance":[{"id":"agent:notes","kind":"agent","contribution":"authored"}]}"""),
                mem("imported", """{"provenance":[{"id":"sync-bot","kind":"system","contribution":"imported"}]}"""),
                mem("inferred", """{"evidence":[{"ref":"x","relation":"inferred"}],"provenance":[{"id":"llm-7","kind":"agent"}]}"""),
                mem(
                    "derived",
                    """{"links":[{"target":"plain","rel":"derived_from"},{"target":"imported","rel":"derived_from"}],
                    "provenance":[{"id":"consolidator","kind":"system","contribution":"edited"}]}""",
                ),
                mem("observed", """{"evidence":[{"ref":"x","relation":"observed"}],"provenance":[{"id":"jordan","kind":"human"}]}"""),
            ),
            bundle,
        )
        val episodes = episodes(bundle)
        val expected = mapOf(
            "plain" to (null to null), "agent-authored" to ("imported" to "agent:notes"), "imported" to ("imported" to "system:sync-bot"),
            "inferred" to ("inferred" to "agent:llm-7"), "derived" to ("merged" to "system:consolidator"),
            "observed" to ("observed" to "user:jordan"),
        )
        assertEquals(expected, episodes.mapValues { it.value.claimClass to it.value.assertedBy }.toSortedMap(compareBy { expected.keys.indexOf(it) }))
        assertEquals(listOf("plain", "imported").map { episodes.getValue(it).id }, episodes.getValue("derived").mergedFrom)
    }

    @Test
    fun sameForeignMemoryImportedTwiceMerges() = runTest {
        adapter.fromOMP(ompDir(mem("MEMORY.md"), mem("MEMORY.md")), bundles.dir("a.mem"))
        adapter.fromOMP(ompDir(mem("MEMORY.md")), bundles.dir("b.mem"))
        assertEquals(dataFiles(bundles.files, bundles.dir("a.mem")), dataFiles(bundles.files, bundles.dir("b.mem")))
    }

    @Test
    fun foreignTombstoneBlocksItsMemory() = runTest {
        val tomb = mem(
            "MEMORY.md",
            """{"tombstone":true,"forgotten_at":"2026-11-01T00:00:00Z","reason":"user_request","body":"",
            "provenance":[{"id":"user:sam","kind":"human","contribution":"forgot"}]}""",
        )
        val bundle = bundles.dir("t.mem")
        val report = adapter.fromOMP(ompDir(mem("MEMORY.md"), tomb), bundle)
        assertEquals(1L to 0L, report.tombstones to report.foreign)
        val tombstone = MemCodec.decode<Tombstone>(bundles.text(bundle / "audit/tombstones.jsonl"))
        assertTrue(tombstone.targetID.startsWith("omp_") && tombstone.id.startsWith("omp_ts_"))
        assertEquals(listOf("episode", "user:sam", "user_request"), listOf(tombstone.targetKind, tombstone.actor, tombstone.reason))
        assertEquals(TombstoneOp.DELETE to Instant.parse("2026-11-01T00:00:00Z"), tombstone.op to tombstone.deletedAt)
        assertFalse(bundles.files.exists(bundle / "items/episode.jsonl"))
    }

    @Test
    fun unsafeKindNamesFromAnExportNeverBecomeFilePaths() = runTest {
        fun variant(identifier: String, extra: String) = JsonValue.Object(
            mem(identifier, extra).fields + mapOf("media_type" to JsonValue.Text("application/json"), "body" to JsonValue.Text("""{"x":1}""")),
        )
        val bundle = bundles.dir("e.mem")
        val report = adapter.fromOMP(
            ompDir(
                variant("t1", """{"tags":["portable-memory","kind:../../evil"]}"""),
                variant("t2", """{"body_schema":"${OMPAdapter.SCHEMA_BASE}../../evil.schema.json"}"""),
                variant("t3", """{"tags":["portable-memory","kind:/etc/passwd"]}"""),
                variant("t4", """{"tags":["portable-memory","kind:ok_kind-1"]}"""),
            ),
            bundle,
        )
        assertEquals(3L to 1L, report.foreign to report.passthrough)
        assertEquals(setOf("episode.jsonl", "ok_kind-1.jsonl"), bundles.files.list(bundle / "items").map { it.name }.toSet())
        assertTrue(bundles.validator.validate(bundle).ok)
    }

    @Test
    fun kindNameRuleMatchesThePythonPattern() {
        for (name in listOf("a", "A", "ok_kind-1", "vendorNote", "Z9", "a".repeat(64))) assertTrue(OMPImport.isPlainKindName(name), name)
        for (name in listOf("", "1a", "_a", "-a", "a b", "a.b", "a/b", "a:b", "é", "aé", "../evil", "a\n", "a".repeat(65))) {
            assertFalse(OMPImport.isPlainKindName(name), name)
        }
    }

    @Test
    fun brokenMemoriesAreReportedAndNotLost() = runTest {
        val schema = "${OMPAdapter.SCHEMA_BASE}fact.schema.json"
        val tags = """"media_type":"application/json","tags":["portable-memory","kind:vendor"]"""
        val bundle = bundles.dir("w.mem")
        val report = adapter.fromOMP(
            ompDir(
                json("""{"identifier":5,"body":"x"}"""),
                mem("bad", """{"body_schema":"$schema","body":"{}"}"""),
                mem("two-lines", """{$tags,"body":"{\"a\":\n1}"}"""),
                mem("prose", """{$tags,"body":"one\ntwo"}"""),
            ),
            bundle,
        )
        assertEquals(
            listOf(
                "memory without a string identifier or body skipped",
                "bad: body does not decode as fact; kept as an episode",
                "prose: body is not one line of JSON; kept as an episode",
            ),
            report.warnings,
        )
        assertEquals("{\"a\":1}\n", bundles.text(bundle / "items/vendor.jsonl"))
        assertEquals(setOf("bad", "prose"), episodes(bundle).keys)
    }

    @Test
    fun memoriesJSONArrayAndDeclaredFileNames() = runTest {
        val dir = bundles.dir("array")
        bundles.write(dir / "data/mine.json", """{"memories":[${MemCodec.line(mem("a"))}]}""")
        bundles.write(dir / "manifest.json", """{"portablememory.memories":"data/mine.json"}""")
        assertEquals(1, adapter.fromOMP(dir, bundles.dir("x.mem")).foreign)
        bundles.files.delete(dir / "manifest.json")
        assertFailsWith<OMPAdapterException.NoMemoriesFile> { adapter.fromOMP(dir, bundles.dir("y.mem")) }
        bundles.write(dir / "export.json", "[${MemCodec.line(mem("a"))}]")
        assertEquals(1, adapter.fromOMP(dir, bundles.dir("y.mem")).foreign)
    }

    @Test
    fun corruptOrInvalidInputIsRefused() = runTest {
        val out = export(fixture)
        val target = bundles.dir("x.mem")
        val memories = bundles.text(out / "memories.jsonl")
        bundles.write(out / "memories.jsonl", memories.replace("Alice", "Mallory"))
        assertFailsWith<OMPAdapterException.ChecksumMismatch> { adapter.fromOMP(out, target) }
        bundles.write(out / "memories.jsonl", memories)
        assertFailsWith<OMPAdapterException.FileTooLarge> { OMPAdapter(bundles.files, 2_000).fromOMP(out, target) }

        bundles.files.delete(out / "CHECKSUMS")
        bundles.write(out / "memories.jsonl", "[1]\n")
        assertFailsWith<OMPAdapterException.NotMemoryObjects> { adapter.fromOMP(out, target) }
        bundles.write(out / "memories.jsonl", "{\n")
        assertFailsWith<OMPAdapterException.MalformedJSON> { adapter.fromOMP(out, target) }
        bundles.write(out / "manifest.json", "[]")
        assertFailsWith<OMPAdapterException.ManifestNotAnObject> { adapter.fromOMP(out, target) }
        assertFalse(bundles.files.exists(target))

        val error = assertFailsWith<OMPAdapterException.BundleInvalid> { adapter.toOMP(bundles.dir("none"), bundles.dir("y")) }
        assertEquals("bundle fails validation: manifest.json missing", error.message)
        assertFalse(bundles.files.exists(bundles.dir("y")))
    }

    @Test
    fun checksumFollowsTheU1FieldList() {
        val memory = """"identifier":"a","created_at":"2026-01-01T00:00:00Z","media_type":"text/plain","body":"hi""""
        fun checksum(extra: String) = OMPAdapter.ompChecksum(json("{$memory$extra}"))
        fun hash(text: String) = "sha256:" + Hashing.sha256Hex(text)
        assertEquals(hash("a\n2026-01-01T00:00:00Z\ntext/plain\nhi"), checksum(""))
        assertEquals(
            hash("a\n2\n2026-01-01T00:00:00Z\n2026-01-02T00:00:00Z\ntext/plain\nhi"),
            checksum(""","version":2,"updated_at":"2026-01-02T00:00:00Z""""),
        )
        assertEquals(hash("a\nTrue\n2026-01-01T00:00:00Z\ntext/plain\nhi"), checksum(""","version":true"""))
        assertEquals(hash("a\n1.5\n2026-01-01T00:00:00Z\ntext/plain\nhi"), checksum(""","version":1.5"""))
    }
}
