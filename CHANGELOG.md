# Changelog

## 0.1.0 (not released)

The first version. It has feature parity with version 0.5.0 of the Swift SDK, plus the manifest diagnostics that Swift has not released yet.

- Export, import and validate `.mem` bundles of format 1.2. Read format 1.0 and 1.1.
- Keep the foreign fields of every kind, and the records of foreign kinds.
- Sign and verify bundles and tombstones with Ed25519.
- Write an Evidence Pack.
- Convert from mem0, ChatGPT, Claude and transfer text. Convert to and from the Open Memory Protocol v0.6.

[Canonical JSON](docs/03-canonical-json.md#known-differences) and [Adapters](docs/05-adapters.md) list the known differences from the Swift and Python SDKs.
