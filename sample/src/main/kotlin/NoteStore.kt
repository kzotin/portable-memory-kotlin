import io.github.kzotin.portablememory.DerivedRefs
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.PortableMemoryStore
import io.github.kzotin.portablememory.StoreInfo
import io.github.kzotin.portablememory.Tombstone
import io.github.kzotin.portablememory.TombstoneOp
import kotlin.time.Clock
import kotlin.time.Instant

/** The memory of a small app: a list of notes. */
data class Note(val id: String, val text: String, val time: Instant)

/**
 * Connects the notes to the library. A real app reads and writes its database here.
 *
 * The app has only episodes. The defaults of [PortableMemoryStore] handle the other kinds.
 */
class NoteStore : PortableMemoryStore {
    val notes = mutableMapOf<String, Note>()
    private val foreignFields = mutableMapOf<String, String>()
    private val tombstones = mutableListOf<Tombstone>()

    fun add(id: String, text: String) {
        notes[id] = Note(id, text, Clock.System.now())
    }

    /** Deletes a note and keeps a tombstone, so that an older bundle cannot bring it back. */
    suspend fun delete(id: String) = applyTombstone(
        Tombstone(
            id = "delete-$id",
            op = TombstoneOp.DELETE,
            targetKind = "episode",
            targetID = id,
            deletedAt = Clock.System.now(),
            actor = "user",
            derived = DerivedRefs(),
        ),
    )

    override suspend fun storeInfo() = StoreInfo(generator = "note-sample/1.0")

    override suspend fun exportEpisodes() = notes.values.map { note ->
        PortableEpisode(
            id = note.id,
            eventTime = note.time,
            mentionTime = note.time,
            ingestionTime = note.time,
            sourceType = "note",
            actors = emptyList(),
            summary = note.text.take(80),
            details = note.text,
            sensitivity = "low",
            metadata = emptyMap(),
            categories = emptyList(),
            importance = 0.5,
            confidence = 1.0,
            lifecycleState = "HOT",
            extractionState = "done",
            accessCount = 0,
            pinned = false,
            vaultRefs = emptyList(),
        )
    }

    override suspend fun exportEpisodeExt() = foreignFields

    override suspend fun exportTombstones(since: Instant?) =
        tombstones.filter { since == null || it.deletedAt >= since }

    override suspend fun importEpisode(episode: PortableEpisode, ext: String?) {
        notes[episode.id] = Note(episode.id, episode.details, episode.eventTime)
        if (ext != null) foreignFields[episode.id] = ext
    }

    override suspend fun tombstonedTargetIDs() = tombstones.map { it.targetID }.toSet()

    override suspend fun applyTombstone(tombstone: Tombstone) {
        notes -= tombstone.targetID
        foreignFields -= tombstone.targetID
        tombstones += tombstone
    }
}
