package io.github.kzotin.portablememory.adapters

import io.github.kzotin.portablememory.T_NEW
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant

class AdapterTest {
    private val conversation = """
        {
          "title": "Trip planning", "conversation_id": "conv_1", "create_time": 1700000000.0,
          "mapping": {
            "root": {"id": "root", "message": null, "parent": null, "children": ["a"]},
            "a": {"message": {"id": "m_sys", "author": {"role": "system"},
              "content": {"content_type": "text", "parts": [""]}, "create_time": null}},
            "c": {"message": {"id": "m_asst", "author": {"role": "assistant"},
              "content": {"content_type": "text", "parts": ["Sure! Here is a plan..."]},
              "metadata": {"model_slug": "gpt-4o"}, "create_time": 1700000200.0}},
            "b": {"message": {"id": "m_user", "author": {"role": "user"},
              "content": {"content_type": "text", "parts": ["Plan a trip to Kyoto"]}, "create_time": 1700000100.0}},
            "d": {"message": {"id": "m_hidden", "author": {"role": "assistant"},
              "content": {"content_type": "text", "parts": ["hidden"]},
              "metadata": {"is_visually_hidden_from_conversation": true}, "create_time": 1700000300.0}}
          }
        }
    """

    private fun openAI(json: String) = OpenAIAdapter.parseEpisodes(json, T_NEW)
    private fun mem0(json: String) = Mem0Adapter.parseEpisodes(json, T_NEW)
    private fun claude(path: String, content: String) = ClaudeAdapter.parseEpisodes(listOf(ClaudeMemoryFile(path, content)), T_NEW)

    // ChatGPT

    @Test
    fun openAIConversationsExport() {
        val (user, assistant) = openAI("[$conversation]").also { assertEquals(listOf("m_user", "m_asst"), it.map { e -> e.id }) }
        assertEquals("chat", user.sourceType)
        assertEquals("conv_1", user.contextID)
        assertEquals("user", user.speaker)
        assertEquals("Plan a trip to Kyoto", user.details)
        assertEquals(Instant.fromEpochSeconds(1_700_000_100), user.eventTime)
        assertEquals("observed" to "user:owner", user.claimClass to user.assertedBy)
        assertEquals(
            mapOf(
                "openai_conversation_id" to "conv_1", "openai_conversation_title" to "Trip planning", "openai_message_id" to "m_user",
                "openai_role" to "user", "openai_create_time" to "2023-11-14T22:15:00Z",
            ),
            user.metadata,
        )
        assertEquals("gpt-4o", assistant.metadata["openai_model"])
        assertEquals("observed" to "agent:chatgpt", assistant.claimClass to assistant.assertedBy)
    }

    @Test
    fun openAIAcceptsSingleConversation() {
        assertEquals(2, openAI(conversation).size)
        assertEquals(2, openAI("""{"conversations":[$conversation,{"title":"no mapping"}]}""").size)
    }

    @Test
    fun openAISavedMemoriesFallback() {
        val (first, second) = openAI("""["I prefer metric units.", {"id": "mem_2", "memory": "Lives in Kyiv."}, " ", 5]""")
        assertTrue(Regex("ep_[0-9a-f]{16}").matches(first.id), first.id)
        assertEquals("note", first.sourceType)
        assertEquals("memory", first.metadata["openai_source"])
        assertEquals("asserted" to "agent:chatgpt", first.claimClass to first.assertedBy)
        assertEquals("mem_2" to "Lives in Kyiv.", second.id to second.details)
        assertEquals(T_NEW, second.eventTime)
    }

    @Test
    fun openAIEmptyAndGarbage() {
        for (json in listOf("[]", "{}", "5", """{"conversations":[]}""", """[{"mapping":{"a":5,"b":{"message":{"author":5}}}}]""")) {
            assertEquals(emptyList(), openAI(json), json)
        }
        assertFailsWith<SerializationException> { openAI("not JSON") }
    }

    @Test
    fun openAIMultimodalPartsKeepTextOnly() {
        val episodes = openAI(
            """{"conversation_id":"c","mapping":{"n":{"message":{"id":"m1","author":{"role":"user"},"content":
            {"content_type":"multimodal_text","parts":["look at this",{"content_type":"image_asset_pointer"}]},"create_time":1700000100.5}}}}""",
        )
        assertEquals("look at this", episodes.single().details)
        assertEquals(Instant.fromEpochMilliseconds(1_700_000_100_500), episodes.single().eventTime)
    }

    @Test
    fun openAIRegenerationBranchesAreAllKept() {
        fun node(id: String, role: String, time: String) =
            """"$id":{"message":{"id":"m_$id","author":{"role":"$role"},"content":{"parts":["$id"]},"create_time":$time}}"""
        val nodes = listOf(
            node("z", "assistant", "null"), node("y", "assistant", "true"), node("v2", "assistant", "3.0"),
            node("v1", "assistant", "2.0"), node("u", "user", "0"),
        )
        val episodes = openAI("""{"conversation_id":"c","current_node":"v2","mapping":{${nodes.joinToString()}}}""")
        assertEquals(listOf("m_u", "m_v1", "m_v2", "m_y", "m_z"), episodes.map { it.id })
        assertEquals(Instant.fromEpochSeconds(0), episodes[0].eventTime)
        assertEquals(T_NEW, episodes[3].eventTime, "true is not a time")
    }

    // Claude

    @Test
    fun claudeMemoryFiles() {
        val episodes = ClaudeAdapter.parseEpisodes(
            listOf(
                ClaudeMemoryFile("memory/MEMORY.md", "# Memory index\n- project-x: launch\n"),
                ClaudeMemoryFile(
                    "memory/project-x.md",
                    "---\nname: project-x\ndescription: X launch plan\nmetadata:\n  type: project\n---\nShip X on Pi Day. Owner: Ada.\n",
                ),
                ClaudeMemoryFile("memory/empty.md", "---\n---\n   \n"),
            ),
        )
        assertEquals(listOf("MEMORY", "project-x"), episodes.map { it.id })
        assertEquals("index", episodes[0].metadata["claude_role"])
        assertEquals("# Memory index", episodes[0].summary)
        val project = episodes[1]
        assertEquals("X launch plan", project.summary)
        assertEquals("Ship X on Pi Day. Owner: Ada.", project.details)
        assertEquals(listOf("project"), project.categories)
        assertEquals("asserted" to "agent:claude", project.claimClass to project.assertedBy)
        assertEquals(
            mapOf(
                "claude_path" to "memory/project-x.md", "claude_name" to "project-x", "claude_type" to "project",
                "claude_description" to "X launch plan",
            ),
            project.metadata,
        )
    }

    @Test
    fun claudeNoFrontmatter() {
        val episode = claude("notes.md", "Just a plain note.").single()
        assertEquals(listOf("notes", "Just a plain note.", "Just a plain note."), listOf(episode.id, episode.summary, episode.details))
        assertEquals(emptyList(), episode.categories)
    }

    @Test
    fun claudeUnclosedFrontmatterFallsBackToWholeContent() {
        assertContains(claude("broken.md", "---\nname: broken\nno closing fence").single().details, "name: broken")
    }

    @Test
    fun claudeAcceptsWindowsLineEndsAndEmptyFiles() {
        val episode = claude("a.md", "---\r\nname: b\r\n---\r\none\r\ntwo\r\n").single()
        assertEquals("b" to "one\ntwo", episode.id to episode.details)
        assertEquals(emptyList(), claude("a.md", ""))
    }

    // mem0

    @Test
    fun mem0AdapterMapsExportLosslessly() {
        val (first, second) = mem0(
            """{"results":[
              {"id":"m1","memory":"User prefers dark mode","user_id":"ivan",
               "categories":["preferences"],"created_at":"2026-05-01T10:00:00.000Z","metadata":{"app":"editor"}},
              {"id":"m2","memory":"Assistant scheduled the demo","role":"assistant",
               "agent_id":"asst","run_id":"sess7","created_at":"2026-05-02T12:00:00Z"}]}""",
        )
        assertEquals("User prefers dark mode" to "text", first.details to first.sourceType)
        assertEquals(listOf("ivan"), first.actors)
        assertEquals(listOf("preferences"), first.categories)
        assertEquals("m1" to "editor", first.metadata["mem0_id"] to first.metadata["app"])
        assertEquals("inferred" to "agent:mem0", first.claimClass to first.assertedBy)
        assertEquals(listOf("assistant", "chat", "sess7"), listOf(second.speaker, second.sourceType, second.contextID))
    }

    @Test
    fun mem0DocShapedExport() {
        val (first, second) = mem0(
            """{"count": 2, "next": null, "results": [
              {"id": "f4cbdb08", "memory": "Alex is planning a trip to San Francisco",
               "created_at": "2024-01-15T10:30:45.123456+00:00", "updated_at": "2024-07-01T12:00:00Z",
               "user_id": "alex", "attributed_to": "alex", "expiration_date": "2024-08-01",
               "immutable": true, "score": 0.42, "memory_type": "procedural_memory",
               "metadata": {"nested": {"score": 0.7}, "nothing": null}, "categories": ["travel"]},
              {"id": "0e5b8f0f", "memory": "Prefers window seats", "created_at": "2024-07-01T12:00:00Z", "expiration_date": null}]}""",
        )
        assertEquals(Instant.parse("2024-01-15T10:30:45.123456Z"), first.eventTime)
        assertEquals(Instant.parse("2024-07-01T12:00:00Z"), first.mentionTime)
        assertEquals(Instant.parse("2024-08-01T00:00:00Z"), first.expirationDate)
        assertEquals(
            mapOf(
                "nested" to """{"score":0.7}""", "mem0_id" to "f4cbdb08", "mem0_user_id" to "alex", "mem0_attributed_to" to "alex",
                "mem0_created_at" to "2024-01-15T10:30:45.123456+00:00", "mem0_updated_at" to "2024-07-01T12:00:00Z",
                "mem0_expiration_date" to "2024-08-01", "mem0_immutable" to "1", "mem0_score" to "0.42",
                "mem0_memory_type" to "procedural_memory",
            ),
            first.metadata,
        )
        assertEquals(null, second.expirationDate)
        assertEquals(setOf("mem0_id", "mem0_created_at"), second.metadata.keys)
    }

    @Test
    fun mem0SweepNeverOverwritesUserMetadata() {
        val episode = mem0("""[{"id":"m1","memory":"hi","score":0.9,"metadata":{"mem0_score":"user-owned"}}]""").single()
        assertEquals("user-owned", episode.metadata["mem0_score"])
        assertEquals(T_NEW, episode.eventTime)
    }

    @Test
    fun mem0GraphRelationsAreIgnoredGracefully() {
        val json = """{"results":[{"id":"m1","memory":"hi"}],"relations":[{"source":"alex","relationship":"lives_in","destination":"sf"}]}"""
        assertEquals("hi", mem0(json).single().details)
    }

    @Test
    fun mem0SkipsItemsWithoutText() {
        assertEquals(listOf("a"), mem0("""[5,{"id":"x"},{"memory":"  "},{"text":"a"}]""").map { it.details })
    }

    @Test
    fun summariesDoNotCutAnEmoji() {
        val text = "x".repeat(119) + "😀😀"
        assertEquals("x".repeat(119) + "😀", mem0("""[{"memory":"$text"}]""").single().summary)
    }
}
