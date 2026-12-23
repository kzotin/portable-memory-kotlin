# Canonical JSON

Checksums cover exact bytes. One different byte breaks parity with the other SDKs.
Spec §1.1 gives the rules. This document says how the Kotlin library applies them.

## Pipeline

- **Write:** record → `JsonValue` → canonical text → UTF-8 bytes.
- **Read:** bytes → strict parser → `JsonValue` → record.

One writer produces every byte: native records, `ext`, the manifest, and signed tombstones.
`kotlinx-serialization-json` parses the text. It never writes the final text.
An internal codec, `TreeCodec`, maps records to and from `JsonValue`. The kotlinx codec does not fit: it lets a quoted `"5"` fill a number field.

## `JsonValue`

`JsonValue` is a sealed type with these cases: null, boolean, `Long`, `ULong`, `Double`, string, array, object.

The reader picks the first case that fits a number token:

1. An integer token in the `Long` range becomes `Long`.
2. An integer token up to 2^64−1 becomes `ULong`.
3. All other number tokens become `Double`.

A whole `Double` can fill an integer field. The reader accepts `1.0` and `1e2`. It rejects `1.5`.
An integer token can fill a `Double` field.
A boolean never fills a number field, and a number never fills a boolean field.

## Strings and keys

- Escape only `"`, `\`, and U+0000 to U+001F.
- Use the short escapes `\b`, `\t`, `\n`, `\f`, `\r`. Use lowercase `\u00xx` for the other control characters.
- Do not escape `/`, U+007F, U+2028, or any non-ASCII character.
- Sort object keys by Unicode code point, at every level.

Kotlin compares strings by UTF-16 unit. This gives a wrong order for characters above U+FFFF.
The library has one code point comparator. All sorts use it: keys, lines, ids, paths, and scopes.

## Numbers

| Input | Output |
|---|---|
| `Long`, `ULong` | Decimal digits |
| `-0.0` | `0` |
| Whole double below 1e16 in size | Decimal digits, no point |
| Double with a decimal exponent from −4 to 15 | Decimal form: `0.7`, `0.0001` |
| Any other double | Exponent form: `1e-05`, `1.5e-07`, `1e+16` |
| NaN, infinity | An exception |

In exponent form, write the sign and at least two exponent digits.

**Shortest digits.** `Double.toString()` is not safe. Before Java 19 it can return more digits than necessary, and Android has the same risk.
The JVM implementation uses this method:

1. Convert the absolute value to an exact `BigDecimal`.
2. For each length from 1 to 17 digits, round it with `HALF_EVEN`, `DOWN` and `UP`, in this order.
3. Keep the candidates that convert back to the same double.
4. At the first length with a candidate, take the closest one. On a tie, keep the earlier one.

All three rounding modes are necessary. `HALF_EVEN` alone can miss a shorter form near powers of two.

A prototype of these rules ran against both SDKs with 406,211 values: random values, and values at and near every power of two.
Python matched on all values. Swift differed on 11, for the reason in the table below.

## Timestamps

**Write:** UTC, whole seconds, literal `Z`. Remove the fraction and round down, also before 1970.

**Read:** accept these forms:

- `2026-06-30T00:00:00Z`, also with a lowercase `z`.
- An offset: `+02:00` or `+0200`.
- A fraction of a second with any number of digits.

Reject a missing time zone, missing seconds, a space in place of `T`, and dates that do not exist.

## Foreign fields (`ext`)

- The native keys of a record are the names in its serializer descriptor. Optional keys count too.
- Every other key on the line is foreign. The importer gives the foreign keys to the host as one canonical JSON object.
- On export, a foreign key never replaces a native key.
- An `ext` text that is not a JSON object is an error. Swift ignores it, and the data is lost.
- The key for the `ext` map is the record `id`.
- `factLink`, `episodeLink`, `preference` and `category` have no id. Use the SHA-256 of their canonical native line without the newline.

## Strict parsing

Test that the reader rejects trailing commas, comments, and unquoted text.
The kotlinx parser accepts some text that is not JSON. `JsonReader` rejects these cases itself:

- An unquoted word that is not a number, `true`, `false` or `null`, for example `tru`, `01` or `NaN`.
- A raw control character in a string.
- A number that is too large for a double, for example `1e999`.

The nesting limit is 512 levels, as in Swift.

## Known differences

The shared vectors do not cover these cases. The other sources disagree on them.

| Case | Spec | Swift | Python | Kotlin |
|---|---|---|---|---|
| `0.00001` | `0.00001` | `1e-05` | `1e-05` | `1e-05` (D3) |
| `0.0000001` | `1e-7` | `1e-07` | `1e-07` | `1e-07` (D3) |
| Whole double between 2^53 and 1e16 in a record field | digits | exponent form | digits | digits |
| `-0.0` in a record field | `0` | `-0` | `0` | `0` |
| Optional native key with `null`, not on an episode | not allowed | kept in `ext` | dropped | dropped |
| February 30 | not valid | becomes March 2 | rejected | rejected |
| Timestamp without a zone | not valid | rejected | read as UTC | rejected |
| Trailing comma | not valid | accepted | rejected | rejected |
