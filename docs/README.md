# Portable Memory for Kotlin: specification

This folder specifies a Kotlin library that reads and writes `.mem` bundles.
The library has feature parity with the Swift SDK and writes the same data bytes.

**Primary spec:** https://github.com/MacPaw/portable-memory/blob/main/Spec/portable-memory-spec.md

Status: version 0.1.0 is ready, but not published. The [roadmap](07-roadmap.md) shows the steps and what needs an approval.

## Sources

| Source | Role | Pinned at |
|---|---|---|
| [MacPaw/portable-memory](https://github.com/MacPaw/portable-memory) | Primary spec, schemas, fixtures, Python SDK | commit `3ab2b41` |
| [MacPaw/portable-memory-swift](https://github.com/MacPaw/portable-memory-swift) | Parity reference | commit `704d067` (0.5.0 plus the unreleased manifest diagnostics) |

The on-disk format is **1.2.0**. The library also reads 1.0 and 1.1 bundles.

## Documents

1. [Scope and parity](01-scope-and-parity.md): what the library includes, and the Kotlin name of each Swift API.
2. [Architecture](02-architecture.md): modules, dependencies, platform code, API rules.
3. [Canonical JSON](03-canonical-json.md): how the library parses and writes JSON.
4. [Bundle I/O](04-bundle-io.md): export, import, validation, signatures, safety.
5. [Adapters](05-adapters.md): mem0, ChatGPT, Claude, transfer text, Open Memory Protocol.
6. [Conformance and tests](06-conformance-and-tests.md): fixtures, test map, CI.
7. [Roadmap](07-roadmap.md): the order of work, and when each step is done.

## Decisions

| # | Decision | Reason |
|---|---|---|
| D1 | A Kotlin Multiplatform project that ships only the JVM target first. | Android and servers can use it now. A later native target does not break the API. |
| D2 | The Maven group is `io.github.kzotin`. The package is `io.github.kzotin.portablememory`. | The project owner controls this name. |
| D3 | Small numbers use the form of the two SDKs (`1e-05`), not the form of the spec (`0.00001`). | The goal is byte parity with the SDKs. |
| D4 | Okio is a core dependency for files and SHA-256. | It works in common code and has an in-memory file system for tests. |

## Which source wins

Use this order when two sources disagree:

1. The shared conformance vectors and fixtures.
2. The primary spec, except where decision D3 applies.
3. The behavior that both SDKs share.
4. The Python SDK for text and number details. Python writes the shared fixtures.

Each known disagreement has an entry in [Canonical JSON](03-canonical-json.md#known-differences) or [Adapters](05-adapters.md#text-rules).
