package io.github.kzotin.portablememory

import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SigningTest {
    private val bundles = Bundles()
    private val key = PortableSigningKey.generate()
    private val other = PortableSigningKey.generate()
    private val data = "data".encodeUtf8()

    private suspend fun signedBundle(): Path =
        bundles.dir("signed.mem").also { bundles.exporter.export(fullStore(), it, signingKey = key) }

    private suspend fun assertRefused(dir: Path, trusted: PortableSigningKey) {
        val store = TestStore()
        assertFailsWith<MemImportException.SignatureInvalid> {
            bundles.importer.importBundle(store, dir, trustedKeys = listOf(trusted.verifyingKey))
        }
        assertEquals(emptyList(), store.writes)
    }

    @Test
    fun manifestSigningVerifiesAndRejectsUntrusted() = runTest {
        val dir = signedBundle()
        val manifest = bundles.validator.validate(dir, listOf(other.verifyingKey, key.verifyingKey)).also { assertTrue(it.ok) }.manifest!!
        assertEquals("signed", manifest.capabilities.last())
        assertEquals(1, bundles.importer.importBundle(TestStore(), dir, trustedKeys = listOf(key.verifyingKey)).applied["episode"])

        assertFalse(bundles.validator.validate(dir, listOf(other.verifyingKey)).ok)
        assertRefused(dir, other)
        assertTrue(bundles.validator.validate(dir).ok, "without trusted keys, a signature is not necessary")
    }

    @Test
    fun manifestSignatureRejectsManifestTamper() = runTest {
        val dir = signedBundle()
        bundles.write(dir / "manifest.json", bundles.text(dir / "manifest.json") + " ")
        assertTrue(bundles.validator.validate(dir).ok)
        assertEquals(
            listOf("manifest signature invalid or not signed by a trusted key"),
            bundles.validator.validate(dir, listOf(key.verifyingKey)).issues,
        )
        assertRefused(dir, key)
    }

    @Test
    fun aMissingSignatureIsRefused() = runTest {
        val dir = signedBundle()
        bundles.files.delete(dir / "manifest.sig")
        assertContains(bundles.validator.validate(dir, listOf(key.verifyingKey)).issues, "manifest.sig missing (signature required)")
        assertRefused(dir, key)
    }

    @Test
    fun evidencePacksCanBeSigned() = runTest {
        val dir = bundles.dir("evidence.mem")
        assertContains(bundles.exporter.exportEvidencePack(fullStore(), dir, signingKey = key).capabilities, "signed")
        assertTrue(bundles.validator.validate(dir, listOf(key.verifyingKey)).ok)
    }

    @Test
    fun tombstoneSignatureRoundTrip() {
        val unsigned = tombstone("tb_s", "ep_z")
        val signed = unsigned.signedBy(key)
        assertTrue(signed.signatureIsValid(listOf(key.verifyingKey)))
        assertTrue(MemCodec.decode<Tombstone>(MemCodec.line(signed)).signatureIsValid(listOf(key.verifyingKey)))
        assertTrue(signed.signedBy(other).signatureIsValid(listOf(other.verifyingKey)), "a new signature replaces the old one")
        assertFalse(signed.signatureIsValid(listOf(other.verifyingKey)))
        assertFalse(signed.signatureIsValid(emptyList()))
        assertFalse(signed.copy(targetID = "ep_other").signatureIsValid(listOf(key.verifyingKey)))
        assertFalse(unsigned.signatureIsValid(listOf(key.verifyingKey)))
    }

    @Test
    fun malformedTokensDoNotVerify() {
        val trusted = listOf(key.verifyingKey)
        val token = PortableSigning.detachedToken(data, key)
        assertTrue(PortableSigning.verify(token, data, trusted))
        val (_, publicKey, signature) = token.split(":")
        val wrong = listOf(
            "", "ed25519", "ed25519:$publicKey", "$token:00", "rsa:$publicKey:$signature", "ed25519:$publicKey:", "ed25519:$publicKey:0",
            "ed25519:$publicKey:zz", "ed25519:$publicKey:${signature.dropLast(2)}", "ed25519:$publicKey:${"0".repeat(128)}",
        )
        for (text in wrong) assertFalse(PortableSigning.verify(text, data, trusted), text)
        // A trusted key that is not a point on the curve, and one of the wrong size.
        for (bytes in listOf(ByteString.of(*ByteArray(32) { -1 }), ByteString.of(1))) {
            val bad = PortableVerifyingKey(bytes)
            assertFalse(PortableSigning.verify("ed25519:${bad.hex}:$signature", data, listOf(bad)))
        }
    }

    @Test
    fun privateKeysHave32BytesAndStayOutOfLogs() {
        assertFailsWith<IllegalArgumentException> { PortableSigningKey(ByteString.of(1, 2, 3)) }
        assertFalse(key.rawRepresentation.hex() in key.toString())
        assertEquals(key.verifyingKey, PortableSigningKey(key.rawRepresentation).verifyingKey)
    }

    @Test
    fun aTombstoneBlocksEveryKindWithAnID() = runTest {
        val all = bundles.export(fullStore(), "all.mem")
        for (record in oneOfEachKind.filterIsInstance<PortableIdentified>()) {
            val target = TestStore().apply { applyTombstone(tombstone("tomb_x", record.id, record.kind.wireName)) }
            bundles.importer.importBundle(target, all)
            assertFalse(record.id in target.ids(record.kind), record.id)
            for (kind in MemKind.entries) {
                for (line in target.records[kind]?.values.orEmpty().map { it.nativeLine() }) {
                    // Evidence lists and similar fields can name a deleted record. A link cannot.
                    val links = listOf("episodeID", "resourceID", "srcEntityID", "dstEntityID", "srcFactID", "dstFactID", "srcEpisodeID", "dstEpisodeID")
                    assertFalse(links.any { "\"$it\":\"${record.id}\"" in line }, "${record.id}: $line")
                }
            }
        }
    }
}
