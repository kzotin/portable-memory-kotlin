package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.InMemoryStore
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.time.Instant

/** An in-memory store that also has an audit log and records the calls that change it. */
internal open class TestStore(info: StoreInfo = StoreInfo("test/1.0", 1, "test-embed", 8)) : InMemoryStore(info) {
    val audit = mutableListOf<PortableAuditRecord>()

    /** The names of the calls that change the store, in order. */
    val writes = mutableListOf<String>()

    override fun put(record: PortableRecord, foreign: String?) {
        writes += record.kind.wireName
        super.put(record, foreign)
    }

    override suspend fun applyTombstone(tombstone: Tombstone) {
        writes += "tombstone"
        super.applyTombstone(tombstone)
    }

    override suspend fun storePassthrough(kind: String, lines: List<String>) {
        writes += kind
        super.storePassthrough(kind, lines)
    }

    override suspend fun exportAuditLog(since: Instant?) = audit.filter { since == null || it.ts >= since }

    fun seed(record: PortableRecord, foreign: String? = null) = super.put(record, foreign)
}

internal val T_OLD = Instant.parse("2024-01-01T00:00:00Z")
internal val CUTOFF = Instant.parse("2025-01-01T00:00:00Z")
internal val T_NEW = Instant.parse("2026-01-01T00:00:00Z")

internal fun episode(id: String, summary: String = "s", time: Instant = T_NEW, contextID: String? = null) = PortableEpisode(
    id = id, eventTime = time, mentionTime = time, ingestionTime = time, sourceType = "note", actors = listOf("a"),
    summary = summary, details = summary, sensitivity = "low", metadata = mapOf("k" to "v"), contextID = contextID,
    categories = listOf("c"), importance = 0.5, confidence = 0.7, lifecycleState = "HOT", extractionState = "done",
    accessCount = 1, pinned = true, vaultRefs = listOf("vault_1"),
)

internal fun entity(id: String, aliases: List<String> = emptyList()) = PortableEntity(
    id = id, type = "person", canonicalName = id, aliases = aliases, summary = "", sensitivity = "low", updatedAt = T_NEW,
)

internal fun edge(id: String, src: String, dst: String) = PortableEdge(
    id = id, srcEntityID = src, dstEntityID = dst, edgeType = "knows", tValidFrom = T_NEW, ingestionTime = T_NEW,
    confidence = 0.9, evidenceEpisodeIDs = listOf("ep_1"),
)

internal fun context(id: String) = PortableContext(id = id, label = id, archived = false, createdAt = T_NEW)

internal fun tombstone(id: String, target: String, kind: String = "episode", op: TombstoneOp = TombstoneOp.DELETE, time: Instant = T_NEW) =
    Tombstone(
        id = id, op = op, targetKind = kind, targetID = target, deletedAt = time, reason = "erasure", actor = "user",
        derived = DerivedRefs(),
    )

internal fun auditRecord(target: String, time: Instant = T_NEW) =
    PortableAuditRecord(ts = time, actor = "user", op = "delete", targetID = target, reason = "erasure")

/** One record of each kind. */
internal val oneOfEachKind: List<PortableRecord> = listOf(
    episode("ep_1"),
    entity("ent_1", listOf("A")),
    edge("edge_1", "ent_1", "ent_1"),
    PortableFact(
        id = "fact_1", episodeID = "ep_1", subject = "Ada", predicate = "leads", obj = "X", text = "Ada leads X",
        tValidFrom = T_NEW, confidence = 0.9, importance = 0.5, createdAt = T_NEW,
    ),
    PortableFactLink("fact_1", "fact_1", "refines", T_NEW),
    PortableEpisodeLink("ep_1", "ep_1", "related", 0.5),
    PortableResource("res_1", "file:///x", "text/plain", "sha256:ab", "t", "s", T_NEW, T_NEW),
    PortableChunk("chunk_1", "res_1", 0, "chunk text", "low"),
    PortableCore(id = "human", content = "profile", charBudget = 100, version = 1),
    PortableProcedure(
        id = "proc_1", name = "n", triggerPattern = "p", steps = listOf("a"), successCount = 1, failureCount = 0, enabled = true,
    ),
    context("ctx_1"),
    PortableCommunity("com_1", "l", "s", listOf("ent_1")),
    PortableCategory("prefs", "d"),
    PortablePreference("theme", "dark"),
    PortableSecretRef(
        id = "sec_1", label = "api key", sensitivity = "high", category = "cred", preview = "…last4",
        encryptionMetadata = "aes-256-gcm", createdAt = T_NEW,
    ),
)

internal fun fullStore() = TestStore().apply {
    oneOfEachKind.forEach { seed(it) }
    tombstones += tombstone("tomb_1", "ep_gone")
}

/** Bundles in memory. */
internal class Bundles {
    val files = FakeFileSystem()
    val exporter = BundleExporter(files)
    val importer = BundleImporter(files)
    val validator = BundleValidator(files)

    fun dir(name: String): Path = "/bundles".toPath() / name

    suspend fun export(store: PortableMemoryStore, name: String = "a.mem"): Path = dir(name).also { exporter.export(store, it) }

    fun text(path: Path): String = files.read(path) { readUtf8() }

    fun write(path: Path, text: String) {
        files.createDirectories(path.parent!!)
        files.write(path) { writeUtf8(text) }
    }

    fun editManifest(dir: Path, edit: (MemManifest) -> MemManifest) {
        val path = dir / "manifest.json"
        write(path, MemCodec.line(edit(MemCodec.decode<MemManifest>(text(path)))))
    }

    /** Replaces a data file, and makes the manifest and CHECKSUMS agree with it. */
    fun replaceData(dir: Path, name: String, text: String) {
        write(dir / name, text)
        editManifest(dir) { manifest ->
            val entries = manifest.files.filter { it.path != name } + MemFileEntry(name, Hashing.sha256Hex(text), text.encodeToByteArray().size.toLong())
            val checksums = entries.joinToString("") { "${it.sha256}  ${it.path}\n" }
            write(dir / "CHECKSUMS", checksums)
            manifest.copy(files = entries, bundleDigest = Hashing.sha256Hex(checksums))
        }
    }
}

/** The data files and CHECKSUMS of a bundle: all that must be equal after a second export. */
internal fun dataFiles(files: FileSystem, dir: Path): Map<String, String> = files.listRecursively(dir)
    .filter { files.metadata(it).isRegularFile && it.name != "manifest.json" && it.name != "manifest.sig" }
    .associate { it.relativeTo(dir).toString() to files.read(it) { readUtf8() } }
