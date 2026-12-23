package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.ClaimClass
import io.github.kzotin.portablememory.Hashing
import io.github.kzotin.portablememory.PortableEpisode
import io.github.kzotin.portablememory.internal.Timestamps
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Reads and writes the text that assistants use to move memories: one `[date] - memory` line for
 * each memory. The user asks one assistant for the text, and pastes it into the other one.
 *
 * The same text always gives the same ids, so a second paste adds nothing. The Swift and Python
 * SDKs follow the same rules, and `Conformance/fixtures/transfer/` pins the result.
 *
 * The parser accepts:
 * - Text with code fences. It reads only the fenced lines.
 * - `-`, `–`, `—` or `:` after the date, and lines without a date.
 * - Bullets and numbers at the start of a line.
 * - Headers such as `## Projects`, `**Projects**`, `Projects:` or `PROJECTS`. They name a section.
 * - Indented lines. They continue the entry before them.
 * - Text without any of these. Each paragraph is one entry.
 */
public object TransferTextAdapter {
    private const val SEPARATORS = "-–—:"
    private const val INDENT = "  "
    private val bullet = Regex("(?:[-*•–—]|\\(?[0-9]{1,3}[.)]) ")
    private val isoDate = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    private val isoTime = Regex("${isoDate.pattern}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")
    private val whiteSpace = Regex("\\s+")
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val fullMonths = listOf(
        "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december",
    )

    /** One memory in the text. [line] counts from 1, and [date] is the original text. */
    private class Entry(val line: Int, val section: String?, val date: String?, val content: String)

    /**
     * @param source the assistant that wrote the text, for example `chatgpt`
     * @param now the import time, and the time of entries without a date
     */
    public fun parseEpisodes(text: String, source: String? = null, now: Instant = Clock.System.now()): List<PortableEpisode> =
        entries(bodyLines(text)).map { episode(it, source, now) }.distinctBy { it.id }

    /**
     * Writes one `[YYYY-MM-DD] - memory` line for each episode, and indents its other lines.
     *
     * @param groupBySection adds a `## Section` header for each first category. The import prompts
     *   of the assistants ask for a list without groups.
     */
    public fun renderText(episodes: List<PortableEpisode>, groupBySection: Boolean = false): String {
        val blocks = if (groupBySection) {
            episodes.groupBy { it.categories.firstOrNull().orEmpty() }.map { (section, members) ->
                (if (section.isEmpty()) emptyList() else listOf("## $section")) + members.flatMap(::render)
            }
        } else {
            listOf(episodes.flatMap(::render))
        }
        val text = blocks.joinToString("\n\n") { it.joinToString("\n") }
        return if (text.isEmpty()) "" else text + "\n"
    }

    private fun render(episode: PortableEpisode): List<String> {
        val text = episode.details.ifEmpty { episode.summary }
        if (text.isBlank()) return emptyList()
        val lines = text.split('\n')
        return listOf("[${date(episode.eventTime)}] - ${lines[0]}") + lines.drop(1).map { INDENT + it }
    }

    private fun date(time: Instant): String = Timestamps.format(time).substringBefore('T')

    private fun episode(entry: Entry, source: String?, now: Instant): PortableEpisode {
        val parsed = entry.date?.let(::parseDate)
        val dateKey = parsed?.let(::date).orEmpty()
        val time = parsed ?: now
        return adapterEpisode(
            id = "tx_" + Hashing.sha256Hex(dateKey + "\n" + entry.content).take(24),
            text = entry.content,
            summary = entry.content.substringBefore('\n'),
            eventTime = time,
            mentionTime = time,
            ingestionTime = now,
            sourceType = "note",
            sourceID = null,
            metadata = buildMap {
                put("transfer_line", entry.line.toString())
                putText("transfer_source", source)
                putText("transfer_date_raw", entry.date)
                putText("transfer_section", entry.section)
            },
            claimClass = ClaimClass.IMPORTED,
            assertedBy = if (source.isNullOrEmpty()) null else "agent:$source",
            categories = listOfNotNull(entry.section),
        )
    }

    /** The lines in code fences, or all lines when there is no fence. */
    private fun bodyLines(text: String): List<String> {
        val lines = text.lines()
        var fences = 0
        val fenced = lines.filter { line ->
            val isFence = line.trim().startsWith("```")
            if (isFence) fences++
            !isFence && fences % 2 == 1
        }
        return if (fences > 0) fenced else lines
    }

    private fun entries(lines: List<String>): List<Entry> {
        if (lines.none(::isMarker)) return paragraphs(lines)
        val entries = mutableListOf<Entry>()
        var section: String? = null
        var canContinue = false
        for ((i, line) in lines.withIndex()) {
            val trimmed = line.trim()
            if (canContinue && trimmed.isNotEmpty() && (line[0] == ' ' || line[0] == '\t')) {
                val last = entries.removeLast()
                entries += Entry(last.line, last.section, last.date, last.content + "\n" + trimmed)
                continue
            }
            canContinue = false
            if (trimmed.isEmpty()) continue
            val text = withoutBullet(trimmed)
            val header = if (text == null) header(trimmed) else null
            if (header != null) {
                section = header
                continue
            }
            val (date, content) = splitDate(text ?: trimmed)
            if (content.isEmpty()) continue
            entries += Entry(i + 1, section, date, content)
            canContinue = true
        }
        return entries
    }

    private fun paragraphs(lines: List<String>): List<Entry> {
        val entries = mutableListOf<Entry>()
        val paragraph = mutableListOf<String>()
        for ((i, line) in (lines + "").withIndex()) {
            if (line.isNotBlank()) {
                paragraph += line.trim()
            } else if (paragraph.isNotEmpty()) {
                entries += Entry(i + 1 - paragraph.size, null, null, paragraph.joinToString("\n"))
                paragraph.clear()
            }
        }
        return entries
    }

    private fun isMarker(line: String): Boolean {
        val text = line.trim()
        return text.isNotEmpty() &&
            (withoutBullet(text) != null || text.startsWith("[") || header(text) != null || splitISODate(text) != null)
    }

    /** The text after a bullet or a number, or `null` when there is none. */
    private fun withoutBullet(text: String): String? = bullet.matchAt(text, 0)?.let { text.substring(it.range.last).trimStart() }

    /** The name of a section, or `null` when the line is not a header. */
    private fun header(text: String): String? {
        if (text.startsWith("[")) return null
        if (text.startsWith("#")) return text.trimStart('#').trim().ifEmpty { null }
        if (text.startsWith("**")) {
            val bold = text.trimEnd(':').trim()
            if (!bold.endsWith("**") || bold.length <= 4) return null
            return bold.substring(2, bold.length - 2).trim().trimEnd(':').trim().ifEmpty { null }
        }
        if (listOf(" - ", " – ", " — ").any { it in text } || splitISODate(text) != null) return null
        val words = text.split(whiteSpace).size
        if (text.endsWith(":") && words <= 8) return text.dropLast(1).trim().ifEmpty { null }
        val letters = text.filter { it.isLetter() }
        return if (letters.length >= 3 && words <= 6 && letters.all { it.isUpperCase() }) text else null
    }

    /** Splits `[date] - memory`. The date is `null` when there is none. */
    private fun splitDate(text: String): Pair<String?, String> {
        if (!text.startsWith("[")) return splitISODate(text) ?: (null to text)
        val end = text.indexOf(']')
        if (end < 0) return null to text
        return text.substring(1, end).trim().ifEmpty { null } to withoutSeparator(text.substring(end + 1).trim())
    }

    /** Splits `2026-01-15 - memory` and `2026-01-15: memory`. The date can have a time. */
    private fun splitISODate(text: String): Pair<String, String>? {
        if (!isoDate.matchesAt(text, 0)) return null
        val token = text.substringBefore(' ')
        val rest = text.substringAfter(' ', "").trim()
        return when {
            token.last() in SEPARATORS -> token.dropLast(1) to rest
            rest.isNotEmpty() && rest[0] in SEPARATORS -> token to withoutSeparator(rest)
            else -> null
        }
    }

    private fun withoutSeparator(text: String): String =
        if (text.isNotEmpty() && text[0] in SEPARATORS) text.drop(1).trim() else text

    /**
     * Reads `YYYY-MM-DD` with or without a time, `YYYY-MM`, `YYYY`, `March 2026`, `March 3rd, 2026`
     * and `3 March 2026`. Returns `null` for other text and for a date that does not exist.
     */
    private fun parseDate(text: String): Instant? {
        if (isoTime.matches(text)) Timestamps.parse(text)?.let { return it }
        if (isoDate.matchesAt(text, 0)) return day(text.take(4), text.substring(5, 7).toInt(), text.substring(8, 10))
        if (Regex("[0-9]{4}-[0-9]{2}").matches(text)) return day(text.take(4), text.drop(5).toInt(), "1")
        val words = text.replace(',', ' ').trim().split(whiteSpace)
        return when (words.size) {
            1 -> day(words[0], 1, "1").takeIf { words[0] == text }
            2 -> day(words[1], month(words[0]), "1")
            3 -> month(words[0])?.let { day(words[2], it, words[1]) } ?: day(words[2], month(words[1]), words[0])
            else -> null
        }
    }

    private fun month(name: String): Int? {
        val lower = name.lowercase()
        if (lower == "sept") return 9
        return (months.indexOf(lower).takeIf { it >= 0 } ?: fullMonths.indexOf(lower).takeIf { it >= 0 })?.plus(1)
    }

    private fun day(year: String, month: Int?, day: String): Instant? {
        val digits = Regex("([0-9]{1,2})(?:st|nd|rd|th)?").matchEntire(day.lowercase())?.groupValues?.get(1)
        if (month == null || digits == null || !Regex("[0-9]{4}").matches(year)) return null
        return Timestamps.utc(year.toInt(), month, digits.toInt())?.let { Instant.fromEpochSeconds(it) }
    }
}
