package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.ClaimClass
import io.github.kzotin.portablememory.PortableEpisode
import kotlin.time.Clock
import kotlin.time.Instant

/** One memory file of Claude. The host reads it. */
public data class ClaudeMemoryFile(val path: String, val content: String)

/**
 * Maps the memory files of Claude to episodes, one for each file. The memory is a folder with a
 * `MEMORY.md` and Markdown files for each topic. A file can start with YAML front matter.
 *
 * The front matter and the path go to `metadata` as `claude_<key>`.
 */
public object ClaudeAdapter {
    private val indexFiles = setOf("MEMORY.md", "CLAUDE.md")

    /** @param now the time of the episodes, because the files contain no time */
    public fun parseEpisodes(files: List<ClaudeMemoryFile>, now: Instant = Clock.System.now()): List<PortableEpisode> =
        files.mapNotNull { episode(it, now) }

    private fun episode(file: ClaudeMemoryFile, now: Instant): PortableEpisode? {
        val (frontMatter, body) = split(file.content)
        val text = body.trim()
        if (text.isEmpty()) return null
        val fileName = file.path.substringAfterLast('/')
        val name = frontMatter["name"] ?: fileName.removeSuffix(".md").ifEmpty { null }
        val description = frontMatter["description"]
        val type = frontMatter["metadata.type"] ?: frontMatter["type"]
        val path = file.path.ifEmpty { null }
        return adapterEpisode(
            id = name,
            text = text,
            summary = description ?: text.lineSequence().first().trim(),
            eventTime = now,
            mentionTime = now,
            ingestionTime = now,
            sourceType = "note",
            sourceID = path,
            metadata = buildMap {
                putText("claude_path", path)
                putText("claude_name", name)
                putText("claude_type", type)
                putText("claude_description", description)
                if (fileName in indexFiles) put("claude_role", "index")
            },
            // The agent wrote this note.
            claimClass = ClaimClass.ASSERTED,
            assertedBy = "agent:claude",
            categories = listOfNotNull(type),
        )
    }

    /**
     * The front matter and the text after it. A nested key becomes `parent.child`.
     *
     * This reads only `key: value` lines, which is all that the memory files use. Without a closing
     * `---` line, the whole content is text.
     */
    private fun split(content: String): Pair<Map<String, String>, String> {
        val lines = content.lines()
        val end = if (lines[0].trim() == "---") lines.drop(1).indexOfFirst { it.trim() == "---" } + 1 else 0
        if (end == 0) return emptyMap<String, String>() to content

        val values = mutableMapOf<String, String>()
        var parent: String? = null
        for (line in lines.subList(1, end)) {
            if (line.trimStart().startsWith("#") || ':' !in line) continue
            val key = line.substringBefore(':').trim()
            val value = line.substringAfter(':').trim()
            if (line[0].isWhitespace() && parent != null) {
                if (value.isNotEmpty()) values["$parent.$key"] = value
            } else if (value.isEmpty()) {
                parent = key
            } else {
                values[key] = value
                parent = null
            }
        }
        return values to lines.drop(end + 1).joinToString("\n")
    }
}
