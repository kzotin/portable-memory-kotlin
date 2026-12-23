package io.github.kzotin.portablememory

import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class InteropTest {
    @Test
    fun extKeyIsTheIDOrTheSHA256OfTheCanonicalNativeLine() {
        fun key(record: PortableRecord) = Interop.extKey(record, record.nativeLine())
        assertEquals("ent_1", key(entity("ent_1")))
        val link = PortableFactLink("f1", "f2", "refines", T_NEW)
        assertEquals(Hashing.sha256Hex(MemCodec.line(link)), key(link))
        assertEquals(Hashing.sha256Hex("""{"key":"theme","value":"dark"}"""), key(PortablePreference("theme", "dark")))
    }

    @Test
    fun extractExtIsNilForNativeOnlyLinesAndCanonicalOtherwise() {
        val line = MemCodec.line(entity("ent_1", listOf("A")))
        assertEquals(null, Interop.extractExt(MemKind.ENTITY, line))
        val foreign = """{"x-vendor": {"tags": ["b", "a"], "score": 0.70}, "x-rank": 3, """ + line.drop(1)
        assertEquals("""{"x-rank":3,"x-vendor":{"score":0.7,"tags":["b","a"]}}""", Interop.extractExt(MemKind.ENTITY, foreign))
        assertTrue(""""id":"ent_1"""" in Interop.mergeExt(line, """{"id":"HIJACK","x-a":1}"""))
    }

    @Test
    fun extPreservesFull64BitIntegers() {
        val ext = """{"big":9223372036854775808,"huge":18446744073709551615,"small":7}"""
        assertEquals(ext, Interop.mergeExt("{}", ext))
    }

    @Test
    fun mergeKeepsNativeKeysAndCanonicalOrder() {
        assertEquals("""{"a":1,"b":2,"z":0.92}""", Interop.mergeExt("""{"b":2}""", """{"z":0.92,"b":9,"a":1.0}"""))
        assertEquals("""{"b":2}""", Interop.mergeExt("""{"b":2}""", null))
        assertEquals("""{"b":2}""", Interop.mergeExt("""{"b":2}""", "{}"))
    }

    @Test
    fun aBrokenExtIsAnErrorAndNotASilentLoss() {
        assertFailsWith<SerializationException> { Interop.mergeExt("{}", "[1]") }
        assertFailsWith<SerializationException> { Interop.mergeExt("{}", "{") }
    }

    @Test
    fun everyKindHasASerializerAndAPlaceInTheImportOrder() {
        assertEquals(15, MemKind.entries.size)
        assertEquals(MemKind.entries.toSet(), MemKind.importOrder.toSet())
        assertEquals(15, MemKind.importOrder.size)
        for (kind in MemKind.entries) {
            assertEquals(kind, MemKind.fromWireName(kind.wireName))
            assertEquals("\"${kind.wireName}\"", MemCodec.line(kind))
            assertTrue(Interop.nativeKeys(kind).isNotEmpty())
        }
        assertTrue("object" in Interop.nativeKeys(MemKind.FACT))
    }

    @Test
    fun derivedRefsAdd() {
        val sum = DerivedRefs(factIDs = listOf("f1"), episodeLinkCount = 1) + DerivedRefs(factIDs = listOf("f2"), episodeLinkCount = 2)
        assertEquals(DerivedRefs(factIDs = listOf("f1", "f2"), episodeLinkCount = 3), sum)
    }
}
