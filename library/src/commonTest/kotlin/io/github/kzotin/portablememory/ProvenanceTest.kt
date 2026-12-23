package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.adapters.TransferTextAdapter
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProvenanceTest {
    @Test
    fun fieldsDefaultToNilAndAreOmittedOnTheWire() {
        val line = MemCodec.line(entity("ent_1"))
        for (key in listOf("claimClass", "assertedBy", "mergedFrom")) assertFalse(key in line, key)
        assertEquals(setOf("asserted", "observed", "inferred", "merged", "imported"), ClaimClass.all)
    }

    @Test
    fun fieldsRoundTripThroughTheCodecInCanonicalOrder() {
        val entity = entity("ent_1").copy(
            claimClass = ClaimClass.MERGED, assertedBy = "system:reconciler", mergedFrom = listOf("ent_0b", "ent_0a"),
        )
        val line = MemCodec.line(entity)
        assertTrue(line.startsWith("""{"aliases":[],"assertedBy":"system:reconciler","canonicalName":"""), line)
        // The order of the list is the order of the writer.
        assertContains(line, """"mergedFrom":["ent_0b","ent_0a"]""")
        assertEquals(entity, MemCodec.decode<PortableEntity>(line))
    }

    @Test
    fun unknownClaimClassValuesArePreserved() {
        val line = MemCodec.line(entity("ent_1").copy(claimClass = "verified"))
        assertContains(line, """"claimClass":"verified"""")
        assertEquals("verified", MemCodec.decode<PortableEntity>(line).claimClass)
    }

    @Test
    fun provenanceKeysAreNativeOnEpisodesNotForeign() {
        val native = Interop.nativeKeys(MemKind.EPISODE)
        assertTrue(native.containsAll(listOf("claimClass", "assertedBy", "mergedFrom", "speaker", "contextID")))
        val episode = TransferTextAdapter.parseEpisodes("[2026-01-01] - Likes tea.", source = "gemini", now = T_NEW).single()
        assertEquals(null, Interop.extractEpisodeExt(MemCodec.line(episode)))
    }
}
