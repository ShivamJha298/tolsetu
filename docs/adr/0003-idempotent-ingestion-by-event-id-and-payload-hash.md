# ADR 0003: Idempotent ingestion by event id and payload hash

Status: accepted

## Context
The edge sends each capture at least once: it retries after a network error, a timeout or a restart, and it cannot know whether the first attempt reached the database. A retry must never create a second capture, and a reused event id carrying different content must never be accepted silently.

## Decision
- Every capture has an `event_id` (UUID) created by the edge when the reading settles. It is the idempotency key (primary key of `weight_capture`).
- The server computes `payload_hash` (SHA-256 over a canonical text, [docs/payload-hash-v1.md](../payload-hash-v1.md)); the edge sends none. Hashed: `weighbridge_id`, `weight_kg`, `captured_at`, `plate_detected`, `plate_confidence`, `source_frame`, all after normalisation. Not hashed: `event_id`, `photo_key`, `payload_hash`, and **`received_at`** (it differs on every retry and would turn each retry into a conflict). `weighbridge_id` is hashed and comes from the API key, so the same event id from another weighbridge is a conflict.
- Ingestion is `INSERT ... ON CONFLICT (event_id) DO NOTHING`, then a comparison of the stored hash: one row inserted gives 201; no row and an equal hash gives 200; no row and a different hash gives 409. It must run at READ COMMITTED, and the transaction contains only this insert (no ticket logic).
- Invalid content is 422 and malformed JSON is 400, both decided before the database; a safety net maps any leftover constraint error to 409 or 422 and logs it as an error, and tests assert it never fires for validation cases.
- Edge contract (Phase 3): 2xx means done; 401 and 403 alert and retry; 5xx and network errors retry with backoff; **409 and 422 are dead letters**: alert, keep the row, never retry forever.
- The hash form is versioned (`v1` first line). Once rows exist it can never be corrected (a trigger blocks it), so a change means a new version, not an edit.

## Consequences
- Retries are safe at any time, including concurrently: 24 threads sending one event produce exactly one row and one 201.
- A bug that changes the canonical form would turn good retries into 409s. It is pinned by vectors computed independently with `sha256sum` (`payload-hash-v1-vectors.json`) and by a test that recomputes the hash from the stored columns.
- Enforced by tests: `PayloadHashTest`, `CaptureIngestionTest`, `CaptureIdempotencyConcurrencyTest`. Mutation checks (adding `received_at` to the hash, removing `ON CONFLICT`) were shown to fail named tests.
