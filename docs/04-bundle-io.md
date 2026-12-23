# Bundle I/O

## Export

`export(store, dir, mode = FULL, since = null, level = L2, signingKey = null): MemManifest`

1. Read the whole store and build the data files in memory. An error of the store changes nothing on disk. Swift deletes the old bundle first.
2. Add the passthrough kinds. Skip a name that is a native kind, and refuse a name that is not a safe path.
3. Delete the old bundle parts: `items`, `audit`, `embeddings`, `provenance`, `manifest.json`, `manifest.sig`, `CHECKSUMS`. Keep all other files in the folder.
4. Create `items/` and `audit/`.
5. Write one file for each kind that has records, and `audit/tombstones.jsonl`. Write `audit/log.jsonl` unless the level is `L0`.
6. Write `CHECKSUMS`, then `manifest.json`, then `manifest.sig` if there is a key.

**Line order.** Sort episodes by `id`. Sort all other kinds by their native line, before the merge of `ext`. Keep passthrough lines in the order of the host.

**Framing.** Join lines with `\n` and end each file with `\n`. Do not write a file for a kind without records.

### Incremental export

`since` applies only when the mode is `INCREMENTAL`. A full export ignores it. A record on the cutoff itself is included.

| Kind | Filter |
|---|---|
| `episode` | `ingestionTime` |
| `fact`, `factLink` | `createdAt` |
| `resource` | `created` |
| `chunk` | Its resource is in this export |
| Tombstones, audit log | The store filters them with `since` |
| All other kinds | No filter. Always export all records. |

### Manifest

- `counts` leaves out zero values. It includes `tombstone` and `audit`.
- `files` is sorted by path.
- `coverage` is the first and last `eventTime` of the exported episodes. Omit it when there are none.
- `scopes` is the sorted set of episode `contextID` values and exported context ids. Omit it when it is empty.
- `bundleDigest` is the SHA-256 of the `CHECKSUMS` bytes.
- `capabilities`, in this order: `bitemporal`, `tombstones`, `redaction`, `evidence-pack`, `ext`, `ext:all-kinds`, `passthrough`. Add `signed` when there is a key.

`CHECKSUMS` has one line per data file: the hash, two spaces, the path. It does not list `manifest.json`, `manifest.sig` or itself.

## Evidence Pack

`exportEvidencePack(store, dir, since = null, signingKey = null): MemManifest`

- It writes `audit/log.jsonl`, `audit/tombstones.jsonl` and `provenance/edges.jsonl`.
- The level is `L3`. The mode is incremental when `since` has a value.
- `capabilities`: `evidence-pack`, `proof-of-deletion`, `audit`, `provenance`, and `signed` when there is a key.
- `counts` uses `provenanceEdge` for the edges.

## Import

`importBundle(store, dir, reembed = true, dryRun = false, trustedKeys = emptyList()): MemImportReport`

1. Read the manifest. If `trustedKeys` is not empty, verify `manifest.sig`.
2. Verify each listed file: path, size, hash. Refuse files that are not in the manifest.
3. If the bundle has embeddings, compare their dimension with the store.
4. For a dry run, return the counts from the manifest and stop.
5. Decode all tombstones and all native records.
6. Apply all tombstones. Then read `tombstonedTargetIDs()`.
7. Merge the native kinds in `MemKind.importOrder`. The Swift importer uses the same order.
8. Give the foreign kinds to `storePassthrough`. Do not change the bytes of a line.
9. Call `finalizeImport`, then `sync`.

Nothing reaches the store before steps 1 to 5 pass.
A record that fails to decode stops the import before the first write. In Swift, the records before it stay in the store.

The audit log is not imported. The host owns its own history.
When the bundle has `secretRef` records, the report warns that the secret values are not in the bundle.

### No resurrection

Skip a record when the tombstone set contains one of these ids. Add one to `skippedTombstoned`.

| Kind | Ids to check |
|---|---|
| `chunk` | `id`, `resourceID` |
| `edge` | `id`, `srcEntityID`, `dstEntityID` |
| `fact` | `id`, `episodeID` |
| `factLink` | `srcFactID`, `dstFactID` |
| `episodeLink` | `srcEpisodeID`, `dstEpisodeID` |
| `category`, `preference` | None. They have no id. |
| All other kinds | `id` |

## Validation

`validate(dir, trustedKeys = emptyList()): ValidationResult`

The validator does not throw for a bad bundle. It returns all the issues that it finds:

- A missing manifest, or a manifest that does not parse.
- A different major format version.
- A missing or invalid signature, when there are trusted keys.
- For each listed file: an unsafe path, too many bytes, a missing file, a wrong hash, a wrong byte count.
- A file in `items/`, `audit/` or `embeddings/` that the manifest does not list.
- A record of a native kind that does not decode. Report one issue per kind.
- A wrong `bundleDigest`, or a missing `CHECKSUMS` when the manifest has a digest.

The issue texts are the same as in Swift.
`ManifestDiagnostics` names each missing or wrong manifest field. `Conformance/vectors/manifest-diagnostics.json` pins its texts.

## Signatures

- The token is `ed25519:<public key hex>:<signature hex>`.
- `manifest.sig` holds the token for the exact `manifest.json` bytes, and a newline.
- A tombstone signature covers the canonical tombstone without its `signature` field.
- Verification passes only when the key in the token is in the trusted list. An empty list trusts nothing.
- A private key must have 32 bytes. The Kotlin constructor rejects other sizes. Swift fails later.
- A malformed token returns `false`. It does not throw.

## Safety

A bundle is untrusted input. Okio does not protect us from a hostile bundle, so the library does these checks:

- **Path text.** Refuse an empty path, a path that starts with `/` or `~`, and a path with `\`, `:`, `.` or `..` parts.
- **Symlinks.** Refuse an entry that is a symlink. Resolve the real path and refuse it when it is outside the bundle. Check the link before the resolve step, because a broken link has no real path.
- **Size.** Read the file size before the content. Refuse files above `maxFileBytes`.

The library also applies the size limit to `manifest.json` and `manifest.sig`. Swift does not. This closes a gap and does not reject a normal bundle.

Do not trust a file between the check and the use. The importer keeps the bytes that it hashed and decodes those same bytes. Swift reads each file two times.
This holds the native streams in memory until the import ends. Document this cost in the KDoc.
