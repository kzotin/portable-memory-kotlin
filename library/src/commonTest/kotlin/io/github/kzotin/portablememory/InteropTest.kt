package io.github.kzotin.portablememory

import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class InteropTest {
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
