package io.github.kzotin.portablememory

import io.github.kzotin.portablememory.internal.ed25519
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8

/**
 * An Ed25519 private key.
 *
 * The checksums of a bundle show damage, but anyone can calculate them again after a change. A
 * signature shows who made the bundle. Send the [verifyingKey] to the receiver on another channel.
 *
 * @throws IllegalArgumentException when the key does not have 32 bytes
 */
public class PortableSigningKey(public val rawRepresentation: ByteString) {
    init {
        require(rawRepresentation.size == 32) { "an Ed25519 private key has 32 bytes, not ${rawRepresentation.size}" }
    }

    public val verifyingKey: PortableVerifyingKey by lazy { PortableVerifyingKey(ed25519.publicKey(rawRepresentation)) }

    /** Does not show the private key, so a log cannot contain it. */
    override fun toString(): String = "PortableSigningKey(${verifyingKey.hex})"

    public companion object {
        /** Makes a new random key. */
        public fun generate(): PortableSigningKey = PortableSigningKey(ed25519.generatePrivateKey())
    }
}

/** An Ed25519 public key of 32 bytes. Bytes that are not a key verify no signature. */
public data class PortableVerifyingKey(val rawRepresentation: ByteString) {
    public val hex: String get() = rawRepresentation.hex()
}

/**
 * Signatures as text: `ed25519:<public key hex>:<signature hex>` (spec §7).
 *
 * The token has the public key, so a receiver with several trusted keys can find the right one.
 */
public object PortableSigning {
    public fun detachedToken(data: ByteString, key: PortableSigningKey): String =
        "ed25519:${key.verifyingKey.hex}:${ed25519.sign(data, key.rawRepresentation).hex()}"

    /**
     * Whether [token] is a signature of [data] by one of the [trusted] keys. An empty list trusts
     * no key. A malformed token gives `false`.
     */
    public fun verify(token: String, data: ByteString, trusted: Collection<PortableVerifyingKey>): Boolean {
        val parts = token.split(':')
        if (parts.size != 3 || parts[0] != "ed25519") return false
        val (key, signature) = try {
            parts[1].decodeHex() to parts[2].decodeHex()
        } catch (_: IllegalArgumentException) {
            return false
        }
        return PortableVerifyingKey(key) in trusted && ed25519.verify(signature, data, key)
    }
}

/** This tombstone with a signature. The signature covers all other fields. */
public fun Tombstone.signedBy(key: PortableSigningKey): Tombstone =
    copy(signature = PortableSigning.detachedToken(signedBytes(), key))

/** Whether one of the [trusted] keys signed this tombstone and nothing changed after that. */
public fun Tombstone.signatureIsValid(trusted: Collection<PortableVerifyingKey>): Boolean =
    signature != null && PortableSigning.verify(signature, signedBytes(), trusted)

private fun Tombstone.signedBytes(): ByteString = MemCodec.line(copy(signature = null)).encodeUtf8()
