# Adapters

An adapter maps the export of another product to portable episodes.
The first four adapters are pure functions. They do not read or write files.
Data that has no field in an episode goes to `metadata` with a prefix, for example `mem0_`.

## Common values

All four ingest adapters set these values:

`sensitivity = "low"`, `importance = 0.5`, `confidence = 0.7`, `lifecycleState = "HOT"`, `extractionState = "done"`, `accessCount = 0`, `pinned = false`.

`summary` is the first 120 code points of the text, unless a section below says otherwise.
An item without an id gets a random id with the prefix `ep_`, except in the transfer text adapter.

## Text rules

- Cut text by code point. Swift counts visible characters in four adapters, and Python counts code points. The results differ for some emoji. Kotlin follows Python.
- `String.take(120)` is wrong here. It counts UTF-16 units and can cut an emoji in half.
- Remove all Unicode white space when a rule says "trim".

## Provenance

| Adapter | `claimClass` | `assertedBy` |
|---|---|---|
| mem0 | `inferred` | `agent:mem0` |
| ChatGPT, conversation turn | `observed` | `user:owner` or `agent:chatgpt` |
| ChatGPT, saved memory | `asserted` | `agent:chatgpt` |
| Claude | `asserted` | `agent:claude` |
| Transfer text | `imported` | `agent:<source>`, or absent without a source |

## mem0

- Input: a JSON array, or an object with `results`, `memories` or `data`.
- The text is the first of `memory`, `text`, `data`. Skip an item with blank text.
- `created_at` gives the event and ingestion times. `updated_at` gives the mention time.
- `run_id` becomes `contextID`. `user_id`, `agent_id` and `actor_id` become `actors`.
- `expiration_date` can be a date without a time. Read it as midnight UTC.
- Put each unknown key in `metadata` as `mem0_<key>`. Never replace a key that exists. Skip `null`.
- Write nested values as canonical JSON.
- Keep the strings in `categories` and skip other values, as Swift does. Python drops the whole list.
- Read a time without a zone as UTC, as Python does. Swift uses the current time.
- Ignore graph `relations` at the mapping level. The unknown-key rule keeps them only when they are inside a memory item.

## ChatGPT

- Input: an array of conversations, one conversation, or an object with `conversations`.
- If there is no conversation, read the input as a list of saved memories.
- Keep turns of `user` and `assistant` with text. Skip hidden messages.
- Join the string parts with `\n`. Skip parts that are not text.
- Sort turns by `create_time`, then by node key. Turns without a time go last.
- Keep all branches of a regenerated answer.
- A JSON boolean is not a time.

## Claude

- Input: pairs of a path and the file content. One file gives one episode.
- Parse the front matter between two `---` lines with a small built-in parser. Do not add a YAML library.
- If the front matter does not end, use the whole file as the text.
- Skip a file with front matter and no text, as Swift does.
- The id is `name` from the front matter, or the file name without `.md`.
- The summary is `description`, or the first line with text, or the name.
- Add `claude_role = index` for `MEMORY.md` and `CLAUDE.md`.

## Transfer text

This adapter reads the text that assistants write when a user exports memories: `[date] - memory`.
It also writes that text with `renderText`.

- If the text has code fences, read only the fenced lines.
- Accept `-`, `–`, `—` and `:` as separators. Accept bullets and numbers at the start of a line.
- A header sets the section of the entries that follow it. An indented line continues the entry before it.
- If no line has a marker, each paragraph is one entry.
- The id is `tx_` and the first 24 hex digits of `sha256(<date> + "\n" + <content>)`. The date is `YYYY-MM-DD`, or empty.
- Two equal entries give one episode. The first one stays.
- The id does not depend on `now` or on `source`.

`Conformance/fixtures/transfer/` pins the result byte for byte.

## Open Memory Protocol

This adapter converts a whole bundle to an OMP v0.6 export and back. It reads and writes folders.

### `toOMP`

`toOMP(bundle, outDir, origin = null, exportedAt = null): OMPExportReport`

- Validate the bundle first. Stop when it has issues.
- Write `memories.jsonl`, `CHECKSUMS` and `manifest.json`.
- The order is: tombstones, then the native kinds in import order, then the foreign kinds.
- Each record becomes one memory. The body is the exact bundle line. `body_schema` names the kind.
- The identifier is `<kind>:<id>`. Kinds without an id use the `ext` key.
- `manifest.json` uses an indent of two spaces and sorted keys, as Python's `json.dumps` does.
- The default time is the `createdAt` of the bundle, so the output is repeatable.

### `fromOMP`

`fromOMP(ompDir, outBundle, generator = null): OMPImportReport`

- Verify `CHECKSUMS` when the file exists.
- Apply tombstones first.
- A memory with a known `body_schema` becomes its native record again, with its foreign fields.
- Any other memory becomes an episode. Its full OMP object stays in `ext.omp`, so a later export can restore it.
- A kind name comes from untrusted input and becomes a file name. Accept only `^[A-Za-z][A-Za-z0-9_-]{0,63}$`.
- An internal in-memory store holds all kinds during the conversion.

Kotlin differs from Python in two cases:

- **A body of a foreign kind that is not one line.** Python writes it as it is, and the bundle then has a broken line. Kotlin writes JSON on one line. It keeps any other text, or an empty body, as an episode and gives a warning.
- **A `media_type` that is not a string.** Python fails or copies it to `manifest.json`. Kotlin leaves it out of `media_types`. The memory itself keeps it.

### Checksum of a memory

Join these values, each with a newline after it: `identifier`, `version` if present, `created_at`, `updated_at` if present, `media_type`. Then add the body. The result is `sha256:<hex>`.
Write numbers and booleans in the form of Python's `str()`, for example `1.5` and `True`.

`Conformance/fixtures/omp/sample-1.2/` pins the export byte for byte.
