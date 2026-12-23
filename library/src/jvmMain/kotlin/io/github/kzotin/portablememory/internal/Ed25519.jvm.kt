package io.github.kzotin.portablememory.internal

import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom

internal actual val ed25519: Ed25519 = BouncyCastleEd25519

private object BouncyCastleEd25519 : Ed25519 {
    override fun generatePrivateKey(): ByteString = Ed25519PrivateKeyParameters(SecureRandom()).encoded.toByteString()

    override fun publicKey(privateKey: ByteString): ByteString =
        Ed25519PrivateKeyParameters(privateKey.toByteArray()).generatePublicKey().encoded.toByteString()

    override fun sign(data: ByteString, privateKey: ByteString): ByteString {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKey.toByteArray()))
        signer.update(data.toByteArray(), 0, data.size)
        return signer.generateSignature().toByteString()
    }

    override fun verify(signature: ByteString, data: ByteString, publicKey: ByteString): Boolean {
        val key = try {
            Ed25519PublicKeyParameters(publicKey.toByteArray())
        } catch (_: IllegalArgumentException) {
            return false
        }
        val signer = Ed25519Signer()
        signer.init(false, key)
        signer.update(data.toByteArray(), 0, data.size)
        return signer.verifySignature(signature.toByteArray())
    }
}
