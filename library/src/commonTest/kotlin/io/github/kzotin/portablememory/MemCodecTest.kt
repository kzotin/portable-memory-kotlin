package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.CodePointOrder
import io.github.kzotin.portablememory.internal.JsonWriter
import io.github.kzotin.portablememory.internal.codePointCount
import io.github.kzotin.portablememory.internal.takeCodePoints
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MemCodecTest {
    private val chunk = PortableChunk("chunk_1", "res_1", 3, "text", "low")
    private val link = PortableEpisodeLink("ep_1", "ep_2", "similar", 1.0)

    private fun canonical(json: String) = MemCodec.line(MemCodec.parse(json))

    @Test
    fun recordsAreCanonicalAndOmitAbsentFields() {
        assertEquals("""{"id":"chunk_1","position":3,"resourceID":"res_1","sensitivity":"low","text":"text"}""", MemCodec.line(chunk))
        assertEquals("""{"dstEpisodeID":"ep_2","linkType":"similar","srcEpisodeID":"ep_1","weight":1}""", MemCodec.line(link))
    }

    @Test
    fun integerFieldsAcceptWholeNumbersOnly() {
        fun position(token: String) =
            MemCodec.decode<PortableChunk>("""{"id":"c","position":$token,"resourceID":"r","sensitivity":"low","text":"t"}""").position
        assertEquals(3, position("3"))
        assertEquals(3, position("3.0"))
        assertEquals(100, position("1e2"))
        assertEquals(Long.MAX_VALUE, position("9223372036854775807"))
        for (token in listOf("1.5", "true", "\"3\"", "9223372036854775808", "1e19", "[]", "null")) {
            assertFailsWith<SerializationException>(token) { position(token) }
        }
    }

    @Test
    fun otherFieldsRejectTheWrongType() {
        fun link(src: String, weight: String) =
            MemCodec.decode<PortableEpisodeLink>("""{"srcEpisodeID":$src,"dstEpisodeID":"b","linkType":"l","weight":$weight}""")
        assertEquals(2.0, link("\"a\"", "2").weight)
        assertFailsWith<SerializationException> { link("5", "2") }
        assertFailsWith<SerializationException> { link("\"a\"", "\"2\"") }
        assertFailsWith<SerializationException> { link("\"a\"", "false") }
        assertFailsWith<SerializationException> { MemCodec.decode<ExportMode>("\"partial\"") }
    }

    @Test
    fun aMissingRequiredFieldFailsAndANullOptionalFieldIsAbsent() {
        assertFailsWith<SerializationException> { MemCodec.decode<PortableChunk>("""{"id":"c"}""") }
        val json = """{"id":"chunk_1","position":3,"resourceID":"res_1","sensitivity":"low","text":"text","contextPrefix":null}"""
        assertEquals(chunk, MemCodec.decode<PortableChunk>(json))
        assertEquals(null, Interop.extractExt(MemKind.CHUNK, json), "a null native field is not foreign")
    }

    @Test
    fun parsingIsStrict() {
        val invalid = listOf(
            "", "tru", "NaN", "+1", ".5", "1.", "01", "-", "1e", "1e999", "'x'", "{a:1}", "[1,]", "{\"a\":1,}", "[1 2]",
            "{} x", "//c\n1", "\"a\tb\"", "\"\\x\"", "\"open", "[", "\uFEFF{}",
        )
        for (json in invalid) assertFailsWith<SerializationException>("accepted: $json") { MemCodec.parse(json) }
        assertEquals("""{"a":[1,"\t[",null]}""", canonical(" { \"a\" : [ 1.0 , \"\\t[\" , null ] } "))
    }

    @Test
    fun nestingDepthIsLimited() {
        canonical("[".repeat(512) + "]".repeat(512))
        assertFailsWith<SerializationException> { MemCodec.parse("[".repeat(100_000) + "]".repeat(100_000)) }
    }

    @Test
    fun numbersThatAreNotFiniteAreRefused() {
        assertFailsWith<IllegalArgumentException> { MemCodec.line(link.copy(weight = Double.NaN)) }
        assertFailsWith<IllegalArgumentException> { MemCodec.line(link.copy(weight = Double.POSITIVE_INFINITY)) }
    }

    @Test
    fun keysAndIdsSortByCodePoint() {
        // U+FF5E is one UTF-16 unit. U+1F600 is two smaller units, but a larger code point.
        assertEquals("""{"z":1,"é":2,"～":3,"😀":4}""", canonical("""{"😀":4,"～":3,"é":2,"z":1}"""))
        assertEquals(listOf("", "a", "a😀", "ab", "～", "😀").sortedWith(CodePointOrder), listOf("", "a", "ab", "a😀", "～", "😀"))
    }

    @Test
    fun textIsCutByCodePoint() {
        assertEquals("a😀", "a😀b".takeCodePoints(2))
        assertEquals("a😀b", "a😀b".takeCodePoints(9))
        assertEquals(3, "a😀b".codePointCount())
    }

    @Test
    fun stringsEscapeOnlyWhatTheFormatRequires() {
        assertEquals("\"a/\u007F\u2028é\"", canonical("\"a\\/\\u007f\\u2028\\u00e9\""))
        assertEquals("\"\\b\\t\\n\\f\\r\\u0000\\u001f\\\"\\\\\"", canonical("\"\\b\\t\\n\\f\\r\\u0000\\u001F\\\"\\\\\""))
    }

    @Test
    fun indentedFormMatchesPython() {
        val value = MemCodec.parse("""{"b":[1,{"c":"é"}],"a":{},"d":[]}""")
        assertEquals("{\n  \"a\": {},\n  \"b\": [\n    1,\n    {\n      \"c\": \"é\"\n    }\n  ],\n  \"d\": []\n}", JsonWriter.writeIndented(value))
    }

    @Test
    fun hashesMatchKnownValues() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Hashing.sha256Hex("abc"))
        assertEquals(Hashing.sha256Hex("m\u0000text"), Hashing.embeddingCacheKey("m", "text"))
    }

    @Test
    fun contentHashCoversTheRecordWithoutTheHash() {
        val note = HashedNote("text").withContentHash(HashedNote.serializer())
        assertEquals("sha256:" + Hashing.sha256Hex("""{"body":"text","contentHash":""}"""), note.contentHash)
        assertTrue(note.contentHashMatches(HashedNote.serializer()))
        assertTrue(!note.copy(body = "other").contentHashMatches(HashedNote.serializer()))
    }
}

@kotlinx.serialization.Serializable
private data class HashedNote(val body: String, override val contentHash: String = "") : PortableHashable<HashedNote> {
    override fun copyWithContentHash(contentHash: String) = copy(contentHash = contentHash)
}
