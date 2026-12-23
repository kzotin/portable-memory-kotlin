package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.adapters.TransferTextAdapter
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/** The shared text in Conformance/fixtures/transfer. */
class TransferFixtureTest {
    private val folder = Repository.fixtures / "transfer"
    private val text = Repository.text(folder / "sample-export.txt")
    private val now = Instant.fromEpochSeconds(1_700_000_000)
    private val episodes = TransferTextAdapter.parseEpisodes(text, "chatgpt", now)
    private val byLine = episodes.associateBy { it.metadata.getValue("transfer_line").toInt() }

    private fun line(number: Int) = byLine.getValue(number)

    @Test
    fun fixtureParityWithPython() = runTest {
        val bundles = Bundles()
        val store = TestStore().apply { episodes.forEach { seed(it) } }
        val dir = bundles.dir("transfer.mem")
        val manifest = bundles.exporter.export(store, dir)
        assertEquals(Repository.text(folder / "expected-episode.jsonl"), bundles.text(dir / "items/episode.jsonl"))
        // The Swift and Python suites have the same digest.
        assertEquals("be44b49f145a94b934dab2283f569f0cb9559da3de25d53bfe3962b0cac75f42", manifest.bundleDigest)
        assertEquals(MemCoverage(now, Instant.parse("2026-03-01T00:00:00Z")), manifest.coverage)
        assertEquals(null, manifest.scopes)
    }

    @Test
    fun sampleShapeAndIdentity() {
        assertEquals(11, episodes.size)
        assertTrue(episodes.all { it.id.startsWith("tx_") && it.id.length == 27 })
        assertTrue(episodes.all { it.sourceType == "note" && it.speaker == null && it.ingestionTime == now })
        assertTrue(episodes.all { it.metadata["transfer_source"] == "chatgpt" })
    }

    @Test
    fun datesSeparatorsAndRawPreservation() {
        assertEquals(Instant.parse("2025-11-03T00:00:00Z"), line(1).eventTime)
        assertEquals("Prefers concise answers: code first, explanation second.", line(1).details)
        assertTrue(line(2).details.startsWith("Works as Director"))
        assertTrue(line(3).details.startsWith("Leads \"Portable Memory\""))
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), line(4).eventTime)
        assertEquals("Jan 2026", line(4).metadata["transfer_date_raw"])
        assertEquals(now, line(5).eventTime)
        assertEquals("date unknown", line(5).metadata["transfer_date_raw"])
        assertContains(line(5).details, "Київ")
        assertEquals("2026-02-02", line(8).metadata["transfer_date_raw"])
    }

    @Test
    fun bulletsNumbersHeadersAndContinuations() {
        assertEquals("Prefers metric units and 24-hour time.", line(6).details)
        assertEquals("Has a dog named Bit.", line(7).details)
        assertEquals("Tone: direct, no filler, no emoji.\nException: emoji are fine in casual chats.", line(11).details)
        assertEquals("Tone: direct, no filler, no emoji.", line(11).summary)
        assertEquals(listOf("Communication preferences"), line(13).categories)
        assertEquals(listOf("INSTRUCTIONS"), line(16).categories)
        assertEquals(emptyList(), line(1).categories)
        assertFalse(10 in byLine || 15 in byLine, "a header is not an entry")
    }

    @Test
    fun proseOutsideFenceIgnoredAndDuplicatesCollapse() {
        assertFalse(episodes.any { "everything I have stored" in it.details })
        assertFalse(17 in byLine)
    }

    @Test
    fun idsAreDeterministicAndIndependentOfNow() {
        assertEquals(episodes.map { it.id }, TransferTextAdapter.parseEpisodes(text, now = T_NEW).map { it.id })
    }

    @Test
    fun renderRoundTrip() {
        val rendered = TransferTextAdapter.renderText(episodes)
        assertTrue(rendered.startsWith("[2025-11-03] - Prefers concise answers: code first, explanation second.\n"))
        val again = TransferTextAdapter.parseEpisodes(rendered, now = now)
        assertEquals(episodes.map { it.details }, again.map { it.details })
        // An entry without a date gets one from the text, and with it a new id.
        val dated = episodes.filter { it.eventTime != now }.map { it.id }
        assertTrue(again.map { it.id }.containsAll(dated))
    }
}
