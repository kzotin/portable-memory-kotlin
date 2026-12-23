# Architecture

## Project layout

```text
portable-memory-kotlin/
  docs/                    these documents
  Spec/  Schemas/  Conformance/   unchanged copies from the primary spec repository
  library/
    src/commonMain/        format, codec, records, bundle I/O, adapters
    src/commonTest/        most tests, on Okio's in-memory file system
    src/jvmMain/           the platform code
    src/jvmTest/           tests on real files, vectors, schemas
  sample/                  a small app with its own store
  scripts/                 the Python check and the Android smoke test
```

The Maven artifact is `io.github.kzotin:portable-memory`.
The JVM jar has Java 17 bytecode and runs on Android 8 (API 26) and later.

## Packages

| Package | Content |
|---|---|
| `io.github.kzotin.portablememory` | Public API: format, records, store, exporter, importer, validator, signing |
| `….portablememory.adapters` | The five adapters |
| `….portablememory.internal` | Codec internals and platform code. Not public. |

## Dependencies

| Library | Version | Use |
|---|---|---|
| Okio | 3.19.0 | Files, paths, SHA-256, hex, UTF-8 |
| kotlinx-serialization | 1.13.0 | `core`: the record serializers, part of the public API. `json`: the JSON parser. |
| Bouncy Castle `bcprov-jdk18on` | 1.87 | Ed25519, JVM only |

Test dependencies: `kotlin-test`, `kotlinx-coroutines-test`, `okio-fakefilesystem`, and a JSON Schema validator.
The build uses Kotlin 2.5.0 and Gradle 9.9.4. Dokka 2.3.1 makes the API docs. The Vanniktech plugin 0.37.0 does the Maven publish.

**Why Bouncy Castle.** The format carries raw 32-byte keys. The Java API has no direct way to get the public key from a raw private key. Bouncy Castle has one, and it also works on old Android versions.

**No coroutines dependency.** `suspend` needs only the Kotlin standard library. The library starts no threads and picks no dispatcher.

## Platform code

Three small `internal expect` declarations hold all the platform code:

| Declaration | JVM implementation |
|---|---|
| The system file system | `FileSystem.SYSTEM` |
| Ed25519: new key, public key, sign, verify | Bouncy Castle |
| The shortest digits of a double | `BigDecimal`, see [Canonical JSON](03-canonical-json.md#numbers) |

A new target needs only these three parts.

## API rules

- The public API uses Kotlin, Okio and kotlinx-serialization types only. It uses no `java.*` type.
- `BundleExporter`, `BundleImporter` and `BundleValidator` take a `FileSystem`. The default is the system file system.
- `BundleExporter` takes a `Clock`. Swift always uses the current time. The parameter makes tests repeatable.
- The adapters that use the current time take a `now` parameter with a default value.
- The project uses Kotlin's explicit API mode and a check of the binary API in CI.

```kotlin
class MyStore : PortableMemoryStore {
    override suspend fun exportEpisodes(): List<PortableEpisode> = TODO("map your rows")
    override suspend fun importEpisode(episode: PortableEpisode, ext: String?) { /* upsert by id */ }
}

val manifest = BundleExporter().export(MyStore(), "me.mem".toPath())
val report = BundleImporter().importBundle(MyStore(), "me.mem".toPath())
val result = BundleValidator().validate("me.mem".toPath())
```

## The store interface

`PortableMemoryStore` separates the format from the storage of the host.

- Each function has a default: an empty read or a write that does nothing.
- A host overrides only the kinds that it has.
- `exportExt(EPISODE)` calls `exportEpisodeExt()` by default. All other kinds return an empty map.
- `applyTombstone` must remove the target and all that comes from it. For `redact`, it must also purge the content text.
- `tombstonedTargetIDs` must include each id that `applyTombstone` received.
- `finalizeImport` lets the host build its search indexes again. It returns the number of episodes that the host embedded.
- `sync` lets the host update a replica.

## Blocking and threads

File calls block the current thread. The KDoc tells the host to call export and import from an I/O dispatcher.
The three bundle classes hold no mutable state, so many coroutines can share one instance.
