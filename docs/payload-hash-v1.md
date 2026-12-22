# payload_hash, canonical form v1

`weight_capture.payload_hash` is the SHA-256 of a canonical text built from the *stored* values of a capture.
It decides what a repeated `POST /api/v1/captures` for the same `eventId` means: same hash gives 200, different
hash gives 409. **The server computes it; the edge sends no hash.** The V1 trigger forbids changing a stored hash,
so this form cannot be corrected later: change it only by introducing a v2 with its own documentation.

Code: `server/src/main/java/com/tolsetu/server/capture/hash/CaptureFacts.java`.
Vectors: `server/src/test/resources/payload-hash-v1-vectors.json` (canonical text and hash, computed with
`sha256sum`, independent of the Java code).

## What is hashed

Exactly these six values, in this order:

| # | Name | Source | Stored form |
|---|---|---|---|
| 1 | `weighbridge_id` | the edge API key, never the body | decimal integer |
| 2 | `weight_kg` | body | decimal integer, no sign, no leading zeros |
| 3 | `captured_at` | body | UTC, `uuuu-MM-dd'T'HH:mm:ss.SSS'Z'`, always 3 fraction digits |
| 4 | `plate_detected` | body | normalised plate, or null |
| 5 | `plate_confidence` | body | decimal with exactly 3 fraction digits, or null |
| 6 | `source_frame` | body | lowercase hex of the UTF-8 bytes, or null |

Not hashed: `event_id` (it is the key being compared), `received_at` (server time, different on every retry:
hashing it would make every retry a 409), `photo_key` (set later), `payload_hash` itself.
`weighbridge_id` is hashed so that the same event id sent with another weighbridge's key is a 409, not a 200.

## Normalisation before hashing

The hash covers what is stored, so two requests that store the same facts hash the same.

* `captured_at`: converted to UTC and truncated (not rounded) to milliseconds. Offsets such as `+05:30` are accepted
  on input. Must lie in 2000-01-01 .. 2100-01-01.
* `plate_detected`: only ASCII letters, digits, spaces and hyphens are considered; spaces and hyphens are removed and
  letters uppercased (`Locale.ROOT`). If the result does not match `^[A-Z0-9]{6,15}$` the stored value is NULL
  (the edge cannot fix a bad read). Anything with other characters is NULL too.
* `plate_confidence`: 0 to 1 with at most 3 decimals (trailing zeros allowed: `0.87` equals `0.870`). More decimals
  are rejected with 422, because PostgreSQL would silently round and the hash would no longer match the stored value.
* `source_frame`: 1 to 200 characters; must be well-formed Unicode (no unpaired surrogates) and contain no NUL.
  An empty string is rejected, so "empty" and "null" never both exist.

## Canonical text

UTF-8, lines separated by `\n`, and **every line, including the last, ends with `\n`**:

```
v1
weighbridge_id=<n>
weight_kg=<n>
captured_at=<timestamp>
plate_detected=<plate or ~>
plate_confidence=<d.ddd or ~>
source_frame=<hex or ~>
```

* `~` is the null marker. It cannot occur in any value (plates match `[A-Z0-9]+`, numbers and hex have no `~`),
  so null can never be confused with a value.
* Free text is hex-encoded, so no value can contain a newline or `=` and forge another line.
* The hash is `SHA-256` over the UTF-8 bytes of the canonical text, written as 64 lowercase hex characters
  (this matches the V1 CHECK `^[0-9a-f]{64}$`).

## Example

Input: weighbridge 1, 27000 kg, `2026-01-01T15:30:00.123987+05:30`, plate `mh-12 ab 1234`, confidence `0.87`,
frame `TEST-FRAME-1`.

```
v1
weighbridge_id=1
weight_kg=27000
captured_at=2026-01-01T10:00:00.123Z
plate_detected=MH12AB1234
plate_confidence=0.870
source_frame=544553542d4652414d452d31
```

The expected hashes for this and the other cases are in the vectors file. Changing any line of any vector is a
change of the contract and needs a new version.
