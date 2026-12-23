package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.PortableEpisode
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class TransferTextAdapterTest {
    private val now = Instant.fromEpochSeconds(1_700_000_000)

    private fun parse(text: String) = TransferTextAdapter.parseEpisodes(text, now = now)
    private fun List<PortableEpisode>.byLine() = associateBy { it.metadata.getValue("transfer_line").toInt() }

    @Test
    fun plainTextWithoutFenceAndColonSeparator() {
        val episodes = parse("[2026-01-01] - a\n[2026-01-02]: b\n[2026-01-03]c\n")
        assertEquals(listOf("a", "b", "c"), episodes.map { it.details })
        assertEquals(List(3) { Instant.parse("2026-01-0${it + 1}T00:00:00Z") }, episodes.map { it.eventTime })
    }

    @Test
    fun proseParagraphMode() {
        val episodes = parse("You are a senior engineer who prefers\nterse answers.\n\n\nYou live in Kyiv and work on memory systems.\n")
        assertEquals(
            listOf("You are a senior engineer who prefers\nterse answers.", "You live in Kyiv and work on memory systems."),
            episodes.map { it.details },
        )
        assertEquals(setOf(1, 5), episodes.byLine().keys)
        assertTrue(episodes.all { it.eventTime == now })
    }

    @Test
    fun headerVariants() {
        val episodes = parse("## Projects\n[2026-01-01] - a\n**Tools**:\n- b\nPreferences:\n1. c\nGOALS\n2026-03-03 - d\n(2) e\n")
        assertEquals(listOf("a", "b", "c", "d", "e"), episodes.map { it.details })
        assertEquals(listOf("Projects", "Tools", "Preferences", "GOALS", "GOALS"), episodes.map { it.categories.single() })
    }

    @Test
    fun linesThatLookLikeHeadersButAreNot() {
        val episodes = parse("- Favorite editor: Vim\nTone: direct, no filler\n[2026-01-01] - Uses: Python, Swift\n")
        assertEquals(listOf("Favorite editor: Vim", "Tone: direct, no filler", "Uses: Python, Swift"), episodes.map { it.details })
        assertTrue(episodes.all { it.categories.isEmpty() })
    }

    @Test
    fun monthNameAndPartialDates() {
        val cases = listOf(
            "March 3rd, 2026" to "2026-03-03T00:00:00Z", "3 March 2026" to "2026-03-03T00:00:00Z", "Sept 2025" to "2025-09-01T00:00:00Z",
            "2024" to "2024-01-01T00:00:00Z", "2025-06" to "2025-06-01T00:00:00Z", "2026-01-15T10:20:30Z" to "2026-01-15T10:20:30Z",
            "2026-02-30" to null, "yesterday" to null, "" to null,
        )
        val episodes = parse(cases.withIndex().joinToString("\n") { (i, case) -> "[${case.first}] - memory $i" })
        for ((i, case) in cases.withIndex()) {
            assertEquals(case.second?.let(Instant::parse) ?: now, episodes[i].eventTime, case.first)
            assertEquals(case.first.ifEmpty { null }, episodes[i].metadata["transfer_date_raw"])
        }
        assertNotEquals(episodes[0].id, episodes[1].id)
    }

    @Test
    fun emptyAndNoise() {
        for (text in listOf("", "```\n```\n", "[2026-01-01]\n\n   \n")) assertEquals(emptyList(), parse(text), text)
        assertEquals("only", parse("Here you go:\n```\n- only\n```\n").single().details)
    }

    @Test
    fun transferTextIsImportedAndAssertedByTheExportingAssistant() {
        val episode = TransferTextAdapter.parseEpisodes("[2026-01-01] - Likes tea.", source = "gemini", now = now).single()
        assertEquals("imported" to "agent:gemini", episode.claimClass to episode.assertedBy)
        assertEquals("imported" to null, parse("[2026-01-01] - Likes tea.").single().let { it.claimClass to it.assertedBy })
    }

    @Test
    fun renderGroupedBySectionAndEmpty() {
        val episodes = parse("[2026-01-01] - a\n## One\n[2026-01-02] - b\n   more\n## Two\n[2026-01-03] - c\n## One\n[2026-01-04] - d\n")
        assertEquals(
            "[2026-01-01] - a\n\n## One\n[2026-01-02] - b\n  more\n[2026-01-04] - d\n\n## Two\n[2026-01-03] - c\n",
            TransferTextAdapter.renderText(episodes, groupBySection = true),
        )
        assertEquals("", TransferTextAdapter.renderText(emptyList()))
        assertContains(TransferTextAdapter.renderText(episodes), "[2026-01-02] - b\n  more\n[2026-01-03]")
    }
}
