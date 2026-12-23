package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.JsonWriter
import kotlinx.serialization.descriptors.elementNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConformanceVectorsTest {
    @Test
    fun canonicalJSONVectors() {
        val vectors = Repository.json(Repository.vectors / "canonical-json.json")["vectors"].items!!
        assertTrue(vectors.size >= 26)
        for (vector in vectors) {
            val fields = vector.fields!!
            val name = fields["name"].text
            val line = MemCodec.line(fields.getValue("input"))
            assertEquals(fields["canonical"].text, line, name)
            assertEquals(fields["sha256"].text, Hashing.sha256Hex(line), name)
        }
    }

    @Test
    fun numbersMatchThePythonSDK() {
        val lines = checkNotNull(javaClass.getResource("/numbers.txt")).readText().lines().filter { it.isNotEmpty() && it[0] != '#' }
        assertTrue(lines.size >= 4000)
        for (line in lines) {
            val (bits, expected) = line.split(" ")
            assertEquals(expected, JsonWriter.number(Double.fromBits(bits.toULong(16).toLong())), bits)
        }
    }

    @Test
    fun recordsHaveTheFieldsOfTheirSchemas() {
        val others = mapOf(
            "manifest" to MemManifest.serializer().descriptor,
            "tombstone" to Tombstone.serializer().descriptor,
            "log" to PortableAuditRecord.serializer().descriptor,
        )
        val descriptors = MemKind.entries.associate { it.wireName to it.serializer.descriptor } + others
        for ((name, descriptor) in descriptors) {
            val schema = Repository.json(Repository.root / "Schemas/$name.schema.json")
            assertEquals(schema["properties"].fields!!.keys, descriptor.elementNames.toSet(), name)
            val required = (0 until descriptor.elementsCount).filterNot(descriptor::isElementOptional).map(descriptor::getElementName)
            assertEquals(schema["required"].items!!.map { it.text }.toSet(), required.toSet<String?>(), "$name: required")
        }
    }
}
