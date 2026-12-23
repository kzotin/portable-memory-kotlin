package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.JsonWriter
import kotlinx.serialization.descriptors.elementNames
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConformanceVectorsTest {
    private val keyFile = Repository.json(Repository.vectors / "signing-test-key.json")
    private val testKey = PortableSigningKey(keyFile["privateKeyHex"].text!!.decodeHex())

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
    fun signedFixtureVerifiesAndRejects() {
        val bundle = Repository.vectors / "signed.mem"
        assertTrue(BundleValidator().validate(bundle, listOf(testKey.verifyingKey)).ok)
        assertFalse(BundleValidator().validate(bundle, listOf(PortableSigningKey.generate().verifyingKey)).ok)
    }

    @Test
    fun signedFixtureSignVerifyRoundTrip() {
        val bundle = Repository.vectors / "signed.mem"
        assertEquals(keyFile["publicKeyHex"].text, testKey.verifyingKey.hex)
        val manifest = Repository.read(bundle / "manifest.json")
        assertTrue(PortableSigning.verify(PortableSigning.detachedToken(manifest, testKey), manifest, listOf(testKey.verifyingKey)))
        // One changed byte makes the signature of the fixture fail.
        val token = Repository.text(bundle / "manifest.sig").trim()
        assertTrue(PortableSigning.verify(token, manifest, listOf(testKey.verifyingKey)))
        val changed = manifest.toByteArray().also { it[0] = (it[0] + 1).toByte() }.toByteString()
        assertFalse(PortableSigning.verify(token, changed, listOf(testKey.verifyingKey)))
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
