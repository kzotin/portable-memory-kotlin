package io.github.kzotin.portablememory

import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.elementNames

/**
 * Foreign fields: the keys of a record that its kind does not define (RFC-0002).
 *
 * The importer gives them to the host as `ext`, one canonical JSON object. The exporter puts
 * them back. So a bundle of another vendor loses nothing.
 */
public object Interop {
    /** The JSON keys that [kind] defines, optional ones included. All other keys are foreign. */
    public fun nativeKeys(kind: MemKind): Set<String> = kind.serializer.descriptor.elementNames.toSet()

    /** The foreign keys of an episode line as canonical JSON, or `null` when there are none. */
    public fun extractEpisodeExt(line: String): String? = extractExt(MemKind.EPISODE, line)

    /** The foreign keys of a [kind] line as canonical JSON, or `null` when there are none. */
    public fun extractExt(kind: MemKind, line: String): String? {
        val native = nativeKeys(kind)
        val foreign = MemCodec.parseObjectOrNull(line).orEmpty().filterKeys { it !in native }
        return if (foreign.isEmpty()) null else MemCodec.line(JsonValue.Object(foreign))
    }

    /** [mergeExt] under its format 1.0 name. */
    public fun mergeEpisodeExt(nativeJson: String, ext: String?): String = mergeExt(nativeJson, ext)

    /**
     * Adds the foreign keys of [ext] to a native line. A foreign key never replaces a native key.
     *
     * @throws SerializationException when [ext] is not a JSON object. To skip it would lose data.
     */
    public fun mergeExt(nativeJson: String, ext: String?): String {
        if (ext == null) return nativeJson
        val foreign = MemCodec.parse(ext).fields ?: throw SerializationException("ext must be a JSON object")
        if (foreign.isEmpty()) return nativeJson
        val native = MemCodec.parse(nativeJson).fields ?: throw SerializationException("a record must be a JSON object")
        return MemCodec.line(JsonValue.Object(foreign + native))
    }

    /**
     * The key of a record's `ext`: its id, or the SHA-256 of [nativeLine] for a kind without an id.
     * [nativeLine] is the canonical line of the record, without foreign fields and newline.
     */
    public fun extKey(record: PortableRecord, nativeLine: String): String =
        (record as? PortableIdentified)?.id?.takeIf { it.isNotEmpty() } ?: Hashing.sha256Hex(nativeLine)
}
