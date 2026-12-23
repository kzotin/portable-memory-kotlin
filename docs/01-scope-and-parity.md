# Scope and parity

## In scope

- The 15 native record kinds, tombstones, and the audit record.
- The manifest with the format 1.1 and 1.2 fields.
- Full and incremental export, import, validation, and the Evidence Pack.
- Foreign fields (`ext`) on every kind, and verbatim passthrough of foreign kinds.
- Ed25519 signatures for bundles and tombstones.
- Five adapters: mem0, ChatGPT, Claude, transfer text, and Open Memory Protocol.

## Out of scope

- A command line and the mem0 writer. Only the Python SDK has them.
- RFC-0001 (scopes and visibility) and RFC-0004 (digest-addressed tombstones). Both are proposals for format 1.3.
- Inline embeddings. The exporter writes `embeddingsIncluded: false`, as the Swift SDK does.
- Storage. The host app owns its database and its search indexes.

## API map

Type names stay the same as in Swift, unless this table shows a change.

| Swift | Kotlin | Notes |
|---|---|---|
| `MemFormat`, `MemKind`, `ExportMode`, `ConformanceLevel` | same | Enum entries are `EPISODE`, `FACT_LINK`, `L2`. Each entry holds its JSON name. |
| `MemKind.importOrder` | `MemKind.importOrder` | Parents come before children. |
| `MemFileEntry`, `MemCoverage`, `MemManifest` | same | Data classes. |
| `BundlePath.isSafe`, `safeURL` | `BundlePath.isSafe`, `safePath` | `safePath` takes a `FileSystem`. |
| `MemCodec.encoder`, `decoder`, `line` | `MemCodec.encode`, `decode`, `line` | One object, no configuration. |
| `MemLimits.maxFileBytes` (global variable) | `maxFileBytes` parameter | The default is `MemLimits.DEFAULT_MAX_FILE_BYTES` (256 MiB). A parameter avoids global state. |
| `Hashing.sha256Hex`, `embeddingCacheKey` | same | |
| `PortableHashable` | `PortableHashable<T>` | The interface needs one copy function, because the records are immutable. |
| `PortableSigningKey`, `PortableVerifyingKey`, `PortableSigning` | same | `PortableSigningKey.generate()` makes a new key |
| `Tombstone.signed(by:)`, `signatureIsValid(trusted:)` | `signedBy(key)`, `signatureIsValid(trusted)` | |
| `Tombstone`, `TombstoneOp`, `DerivedRefs`, `PortableAuditRecord` | same | `DerivedRefs.merge` becomes `plus` and returns a new value. |
| `JSONValue` | `JsonValue` | A sealed type. See [Canonical JSON](03-canonical-json.md). |
| `Interop` | `Interop` | Same functions: `nativeKeys`, `extractExt`, `mergeExt`, `extKey`, and the episode variants. |
| `PortableIdentified` | same | An interface with `id`. |
| `StoreInfo`, `PortableMemoryStore` | same | `suspend` functions with default bodies. |
| `BundleExporter.export`, `exportEvidencePack` | same | |
| `BundleImporter.importBundle`, `MemImportReport` | same | |
| `MemImportError` | `MemImportException` | A sealed class with the same four cases. |
| `BundleValidator.validate`, `Result` | same | `Result` becomes `ValidationResult`. This avoids a clash with `kotlin.Result`. |
| `ClaimClass` | same | String constants. The set stays open. |
| `Mem0Adapter`, `OpenAIAdapter`, `ClaudeAdapter`, `TransferTextAdapter`, `OMPAdapter` | same | |
| `OMPExportReport`, `OMPImportReport` | same | |
| `OMPAdapterError` | `OMPAdapterException` | A sealed class with the same seven cases. |

## Record rules

- Each record is a `@Serializable` data class. Its properties are read-only.
- A property has the same name as its JSON key, for example `contextID` and `tValidFrom`.
- One property is different: the JSON key `object` of a fact is the Kotlin property `obj`. `object` is a Kotlin keyword.
- Fields such as `sourceType` and `sensitivity` are plain strings. A foreign value must survive.
- An absent optional field is `null` in Kotlin. The writer omits it from the JSON.
- A required field that is missing or `null` makes the record fail to decode.
- Instants use `kotlin.time.Instant`.

The files in `Schemas/` define the fields of each record. A test compares each data class with its schema.
