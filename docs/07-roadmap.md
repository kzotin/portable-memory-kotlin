# Roadmap

Do the steps in this order. Start a step only when the step before it is done.

- [x] **1. Write the specs.** These documents.
- [x] **2. Set up the project.** Git, the Gradle wrapper, the multiplatform build with a JVM target, CI, and the MIT license. Copy `Spec/`, `Schemas/` and `Conformance/` with the MacPaw notice.
  *Done when CI builds an empty library and checks the copied folders.*
- [x] **3. Build the core.** `JsonValue`, the canonical writer, the reader, timestamps, hashes, records, `Interop`.
  *Done when all canonical JSON vectors and the number tests pass.*
- [ ] **4. Build bundle I/O.** The store interface, path safety, exporter, importer, validator, manifest diagnostics.
  *Done when the 1.0, 1.1, 1.2 and minimal fixtures pass, and Python validates a Kotlin bundle.*
- [ ] **5. Add trust features.** Signatures, tombstone rules for all kinds, the Evidence Pack.
  *Done when `signed.mem` verifies, a changed copy fails, and the L2 tests pass.*
- [ ] **6. Add the ingest adapters.** Transfer text first, because it has a byte fixture. Then mem0, ChatGPT and Claude.
  *Done when the transfer fixture matches and the 26 adapter tests pass.*
- [ ] **7. Add the Open Memory Protocol adapter.**
  *Done when its fixture matches in both directions and its 16 tests pass.*
- [ ] **8. Prepare 0.1.0.** API docs, a README, a sample store, the changelog, the publish setup, the Android smoke test.
  *Done when a local Maven publish works in a sample project.*

## Needs the owner's approval

- Publish to Maven Central or push to a public repository.
- Report the number difference (decision D3) to MacPaw.
- Ask MacPaw to list this library in `IMPLEMENTATIONS.md`.

## Risks

| Risk | Action |
|---|---|
| The primary spec changes. RFC-0004 proposes format 1.3. | Stay on the pinned commits. Move the pins on purpose, one change at a time. |
| MacPaw changes the number form. | One function holds the rule. Change it and its tests. |
| Okio types are part of the public API. | Accept it. Follow Okio 3.x and check the binary API in CI. |
| The OMP draft changes after v0.6. | The adapter names its version. Support a new draft only when the Swift SDK does. |
| Large bundles use much memory. | Keep the 256 MiB file limit. Consider streaming after 0.1.0. |
