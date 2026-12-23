# Conformance and tests

## Target levels

| Level | What the library must show |
|---|---|
| L0 | Its exports pass the Kotlin validator and the Python validator. |
| L1 | Export, import and export again give the same data bytes. A second import changes nothing. |
| L2 | A tombstone blocks its target for every kind with an id, also when an old bundle still has the record. |
| L3 | Audit trail, Evidence Pack, and signed tombstones work. |

The library proves the bundle part of L2. A host app must also prove that a deleted item is gone from its own search, cache and replicas.

## Shared test data

Copy `Conformance/` unchanged from the primary spec repository. Do not edit a fixture to make a test pass.

| Data | Test |
|---|---|
| `vectors/canonical-json.json` | Every case gives the same text and hash. |
| `vectors/manifest-diagnostics.json` | Every case gives the same issues. |
| `vectors/signed.mem`, `signing-test-key.json` | The signature verifies. One changed byte makes it fail. |
| `fixtures/sample.mem` (1.0) | Validate, import. |
| `fixtures/sample-1.1.mem`, `sample-1.2.mem` | Validate, import, export with the same data files and `CHECKSUMS`. |
| `fixtures/minimal-1.2.mem` | Validate, import, export with the same data files. |
| `fixtures/transfer/` | The transfer text adapter gives the same `episode.jsonl`. |
| `fixtures/omp/sample-1.2/` | `toOMP` gives the same three files. `fromOMP` gives the same streams. |

Do not compare `manifest.json` between SDKs after a new export. It contains the export time and the generator name.
Do not compare signature bytes. Different Ed25519 libraries can give different valid signatures.

## Swift test map

Each of the 100 Swift tests has a Kotlin test. Most keep the Swift name without the `test` prefix, so that a reader can compare the two suites.
Some Kotlin suites need real files or the shared fixtures, so the split is different:

| Swift suite | Tests | Kotlin suite |
|---|---|---|
| `PortableMemoryTests` | 18 | `PortableMemoryTest`, `SigningTest`, `TimestampsTest`, `RealFilesTest`, `InteropTest`, `FixtureTest` |
| `OMPAdapterTests` | 16 | `OMPAdapterTest` |
| `TransferTextAdapterTests` | 14 | `TransferTextAdapterTest`, `TransferFixtureTest` |
| `AdapterTests` | 12 | `AdapterTest` |
| `ManifestV11Tests` | 12 | `ManifestV11Test`, `FixtureTest`, `TransferFixtureTest` |
| `ProvenanceTests` | 8 | `ProvenanceTest`, `AdapterTest`, `TransferTextAdapterTest`, `FixtureTest` |
| `ExtAllKindsTests` | 6 | `InteropTest`, `FixtureTest` |
| `CoverageTests` | 5 | `CoverageTest` |
| `ConformanceVectorsTests` | 3 | `ConformanceVectorsTest` |
| `ManifestDiagnosticsTests` | 3 | `FixtureTest` |
| `MinimalBundleTests` | 3 | `FixtureTest` |

## Extra Kotlin tests

- **Numbers:** the rows of the number table, random doubles, and values near powers of two. A fixed list of expected texts comes from the Python SDK.
- **Order:** keys and ids with characters above U+FFFF.
- **Text cuts:** an emoji at position 120.
- **Strict parsing:** trailing commas, unquoted words, a boolean in a number field, `1.5` in an integer field.
- **Dates:** each accepted and rejected form in [Canonical JSON](03-canonical-json.md#timestamps).
- **Schemas:** each record that the library writes passes its JSON Schema. Each data class has the same fields as its schema.
- **Safety:** a symlinked file, a broken symlink, a symlinked parent folder, an oversized manifest, an unsafe passthrough name.

## Where the tests run

Most tests use Okio's `FakeFileSystem`. The symlink, size and fixture tests use real files.

## CI

The Python check starts with step 4 of the [roadmap](07-roadmap.md), when Kotlin can write a bundle.
After a planned change of the public API, run `./gradlew updateKotlinAbi` and commit `library/api/`.

| Job | Work |
|---|---|
| JVM | Build and test on Java 17 and on the latest Java that Gradle supports. |
| Python check | Kotlin writes sample bundles. `mem validate` from the pinned Python SDK checks them. |
| Fixtures | `sha256sum -c CHECKSUMS` on each bundle. A check shows that the copied folders match the pinned commit. |
| API | The public API matches the committed API file. |
| Sample | The sample runs. The API docs and a local Maven publish build. |

Before each release, start an Android emulator with API 26 and run `scripts/android_smoke.sh`. It runs the sample: export, sign, verify, import, delete.
