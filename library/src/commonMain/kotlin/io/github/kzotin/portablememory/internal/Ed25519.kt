package io.github.kzotin.portablememory.internal

import okio.ByteString

/** Ed25519 with raw keys: 32 bytes for a key, 64 bytes for a signature. */
internal interface Ed25519 {
    fun generatePrivateKey(): ByteString
    fun publicKey(privateKey: ByteString): ByteString
    fun sign(data: ByteString, privateKey: ByteString): ByteString

    /** Returns `false` for a wrong signature, and also for bytes that are not a key or a signature. */
    fun verify(signature: ByteString, data: ByteString, publicKey: ByteString): Boolean
}

internal expect val ed25519: Ed25519
