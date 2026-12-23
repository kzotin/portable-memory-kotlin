package io.github.kzotin.portablememory

import kotlinx.serialization.SerializationStrategy
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

/** SHA-256 hashes as lowercase hex. */
public object Hashing {
    public fun sha256Hex(bytes: ByteString): String = bytes.sha256().hex()

    /** The hash of the UTF-8 bytes of [text]. */
    public fun sha256Hex(text: String): String = sha256Hex(text.encodeUtf8())

    /**
     * The usual key of an embedding cache entry: the hash of the model, a zero byte, and the text.
     * A deletion uses it to find and remove the cache entries of the deleted content (spec §5).
     */
    public fun embeddingCacheKey(model: String, text: String): String =
        sha256Hex(Buffer().writeUtf8(model).writeByte(0).writeUtf8(text).readByteString())
}

/** A record that carries a hash of its own canonical JSON. The hash field is empty during the hash. */
public interface PortableHashable<T : PortableHashable<T>> {
    public val contentHash: String

    /** Returns a copy with another [contentHash]. A data class can use `copy`. */
    public fun copyWithContentHash(contentHash: String): T
}

/** Returns a copy with the correct `contentHash`, in the form `sha256:<hex>`. */
public fun <T : PortableHashable<T>> T.withContentHash(serializer: SerializationStrategy<T>): T =
    copyWithContentHash("sha256:" + Hashing.sha256Hex(MemCodec.line(serializer, copyWithContentHash(""))))

public fun <T : PortableHashable<T>> T.contentHashMatches(serializer: SerializationStrategy<T>): Boolean =
    withContentHash(serializer).contentHash == contentHash
