# Portable Memory for Kotlin

> [!WARNING]
> This project is experimental. It is not battle-tested, and we do not recommend it for production use.
> The implementation replicates [Portable Memory for Swift](https://github.com/MacPaw/portable-memory-swift).

This library reads and writes `.mem` bundles, the [Portable Memory](https://github.com/MacPaw/portable-memory) format.
A bundle moves the memory of an AI assistant from one app to another.
The library has feature parity with the [Swift SDK](https://github.com/MacPaw/portable-memory-swift) and writes the same data bytes.

It runs on Java 17 or later, and on Android 8 (API 26) or later. It supports format 1.2 and also reads 1.0 and 1.1 bundles.

This is an independent project. MacPaw does not maintain it.

## Install

Version 0.1.0 is not on Maven Central yet. To try it, publish it to your local Maven repository:

```sh
./gradlew :library:publishToMavenLocal
```

Then add `mavenLocal()` to your repositories, and this dependency:

```kotlin
implementation("io.github.kzotin:portable-memory:0.1.0")
```

## Use

Your app implements `PortableMemoryStore`. Override only the kinds of record that your app has.
[`NoteStore.kt`](sample/src/main/kotlin/NoteStore.kt) is a complete example.

```kotlin
val folder = "/path/to/backup.mem".toPath()

// Export and sign.
val key = PortableSigningKey.generate()
BundleExporter().export(store, folder, signingKey = key)

// Check a bundle.
val result = BundleValidator().validate(folder, trustedKeys = listOf(key.verifyingKey))
if (!result.ok) println(result.issues)

// Import. The importer checks every file before the first write to the store.
BundleImporter().importBundle(otherStore, folder, trustedKeys = listOf(key.verifyingKey))
```

- `importBundle` refuses a bundle without a valid signature only when you pass `trustedKeys`.
- File calls block the thread. Call the library from an I/O dispatcher.
- The importer applies tombstones first, so an old bundle cannot bring a deleted record back.
- Fields and kinds that your app does not know arrive as `ext` and passthrough lines. Store them, and the next export returns them.

Run the sample with `./gradlew :sample:run`.

## Import from other systems

| Source | Adapter |
|---|---|
| mem0 | `Mem0Adapter.parseEpisodes` |
| ChatGPT data export | `OpenAIAdapter.parseEpisodes` |
| Claude memory files | `ClaudeAdapter.parseEpisodes` |
| Memory text that an assistant prints | `TransferTextAdapter.parseEpisodes`, `renderText` |
| Open Memory Protocol v0.6 | `OMPAdapter().fromOMP`, `toOMP` |

## Develop

```sh
./gradlew build checkKotlinAbi          # build, test, check the public API
./gradlew updateKotlinAbi               # accept a planned change of the public API
./gradlew :library:dokkaGenerate        # API docs in library/build/dokka/html
scripts/android_smoke.sh                # run the sample on a connected Android device
```

[`docs/`](docs/README.md) has the specification: the scope, the JSON rules, the tests and the roadmap.
`Spec/`, `Schemas/` and `Conformance/` are unchanged copies from MacPaw. See [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

The license is [MIT](LICENSE).
