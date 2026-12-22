# TolSetu: Claude Code prompts (v2, after review)

Run `claude` from the repo root (tolsetu/). Use plan mode (Shift+Tab) and manual edit approval, not auto mode. Paste one prompt at a time. Review the plan, approve, run the build, commit.

Layout: `server/`, `edge-agent/`, `docs/` (this file, the build plan, `docs/schema/`). Two independent Gradle builds, Java 25.

## Prompt 0: baseline (both projects)

> Read CLAUDE.md and docs/TolSetu_Build_Plan.md. Plan these changes only, then wait for approval. Run as two plans: (a) items 1 and 5, then (b) items 2, 3 and 4, with item 6 after each.
> 1. Repo root: add .gitignore covering build/, .gradle/, .idea/, *.iml, *.mv.db, *.trace.db, .env, *.env, .env.*, /data/, /photos/, .claude/settings.local.json. Keep the per-project Initializr ignores. If a root .gitignore already exists, do not overwrite it: report the differences.
> 2. server: pin postgres to 18 in TestcontainersConfiguration only (compose.yaml is no longer used for dev); replace application.yaml with open-in-view=false, ddl-auto=validate, jdbc time_zone UTC, flyway enabled, actuator exposing health and info only. Also: remove the spring-boot-docker-compose dependency and compose.yaml's use. The dev database is a native PostgreSQL 18 on localhost:5432, db tolsetu, user tolsetu. Add src/main/resources/application-dev.yaml with spring.datasource.url=jdbc:postgresql://localhost:5432/tolsetu, username=tolsetu, password=${TOLSETU_DB_PASSWORD}. Never hardcode the password. Tests keep using Testcontainers (postgres:18). State in the plan how the dev profile is activated (spring.profiles.active=dev) and that TOLSETU_DB_PASSWORD comes from the environment.
> 3. server: copy docs/schema/V1__init.sql unchanged to src/main/resources/db/migration/V1__init.sql. Add a Testcontainers test on postgres:18 that applies it and asserts everything in docs/schema/V1_smoke_test.sql: every EXPECT-ERROR case fails with an error and every 'must succeed' case succeeds. Tests reset data with TRUNCATE ... CASCADE, because row triggers block DELETE on weight_capture and audit_log. Also assert that ticket_summary returns net_weight_kg = 15000 for the 27000/12000 ticket.
> 4. server: permit /actuator/health only; everything else authenticated. Keep it minimal; real auth is Phase 2.
> 5. edge-agent: read its build.gradle; run ./gradlew dependencies and tell me which JSON library resolves under Boot 4 before adding anything; add com.fazecast:jSerialComm:2.11.4; no web server (spring.main.web-application-type=none); use the JDK HttpClient for outbound calls; confirm the Java 25 toolchain.
> 6. Run ./gradlew build in both projects and report results.

## Prompt 1: Phase 1 (edge-agent only, no hardware)

> Read CLAUDE.md. Plan Phase 1 in edge-agent only (package com.tolsetu.edge), then wait for approval.
>
> Types: record `Reading(int weightKg, Instant at, Boolean deviceStable)` (deviceStable: null means unknown, e.g. the source has no flag, and is never treated as false; false means the indicator itself says unstable, which clears the window and the reading never joins one); record `CaptureEvent(UUID eventId, int weightKg, Instant capturedAt)`. No frame parser: the format is unknown.
>
> `StabilityDetector`: states EMPTY, SETTLING, CAPTURED, FAULT. Methods `Optional<CaptureEvent> onReading(Reading)` and `void tick()`. Config record (externalized under tolsetu.edge.stability): emptyThresholdKg, toleranceKg, settleDuration, returnToEmptyDuration, dropoutGrace, staleTimeout, maxWeightKg (default 200000, the schema CHECK). Validation rejects: negative threshold or tolerance; non-positive durations; dropoutGrace >= settleDuration; returnToEmptyDuration < dropoutGrace; maxWeightKg <= emptyThresholdKg or > 200000. There is no armOnStartup.
>
> Clock rules (state them in the class Javadoc): reading timestamps (`Reading.at`) drive all window and debounce logic. The injected Clock is used only by `tick()` to decide staleness (now minus the time the last reading was received). Tests drive both with a manual clock; no sleeps.
>
> Rules:
> 1. EMPTY to SETTLING when weight is above emptyThresholdKg and the detector is armed. A weight equal to emptyThresholdKg counts as empty.
> 2. In SETTLING keep a window whose range (max - min) must stay <= toleranceKg. A reading that would push the range above it restarts the window from that reading (not a distance from the first reading: readings at first-tol and first+tol must restart it). A reading with deviceStable == false clears the window. Empty readings (<= emptyThresholdKg) shorter than dropoutGrace, measured from the first empty reading, are ignored; a dropout of dropoutGrace or longer returns to EMPTY (armed) and clears the window.
> 3. When the window spans settleDuration (>=), emit exactly one CaptureEvent (random UUID, median kg, with the floored mean of the two middle values for an even count; capturedAt = last reading's `at`) and go to CAPTURED, unarmed.
> 4. CAPTURED emits nothing, even if the weight changes a lot (a second truck without passing through empty is ignored; log a warning once per episode). The detector is unarmed until readings stay at or below emptyThresholdKg for returnToEmptyDuration of consecutive empty readings (an occupied reading resets the timer), then EMPTY and armed.
> 5. `tick()`: if no valid reading for staleTimeout, go to FAULT, emit nothing, clear the window. FAULT must remember whether the detector was unarmed (came from CAPTURED or unarmed startup). Entering FAULT and recovering from it both clear the empty timer and the dropout timer, so silent time never counts toward returnToEmptyDuration or dropoutGrace. After FAULT, the next valid reading re-enters correctly: still unarmed until a sustained return to empty; if it was armed, EMPTY or SETTLING by weight. A truck parked through a cable blip must NOT produce a second capture.
> 6. The detector always starts unarmed (no configuration switch), so a truck already on the scale at application start is not captured until it leaves and the scale has been empty for returnToEmptyDuration; a manual-capture path is a later phase.
> 7. Invalid readings are ignored, do not change state and do not refresh staleness: negative weights, weights above maxWeightKg, and a timestamp older than the last accepted one (an equal timestamp is accepted). Log one warning per run of ignored readings, never one per reading. dropoutGrace is the brief empty-reading tolerance while SETTLING; returnToEmptyDuration is the sustained-empty time needed to re-arm after CAPTURED; they are different settings. capturedAt is the time the window closed.
>
> Also: `SimulatedIndicator` (scripted Reading source: ramp up, hold with jitter, drift, drive off, double truck, silence, restart with truck present, deviceStable flag flapping).
>
> Tests (JUnit 5 + AssertJ, manual clock): empty stays empty; clean settle emits one event; jitter within tolerance settles; drift restarts the window; readings at first-tol and first+tol restart the window (range rule); partial entry then truck leaves emits nothing; sitting on the scale emits one event only; second truck after sustained empty emits a second; second truck without passing through empty emits nothing; single dropout shorter than dropoutGrace does not reset; longer dropout resets; stale feed goes to FAULT via tick() and recovers; FAULT while CAPTURED then same truck does not re-capture; FAULT while SETTLING recovers to the right state; FAULT recovery resets the empty and dropout timers (silent time never counts); startup with a truck present never captures it until it leaves; deviceStable=false clears the window and null is never treated as false; negative, above-maxWeightKg and out-of-order readings ignored and do not refresh staleness; one warning per run of ignored readings (1,000 invalid readings give 1 warning); config validation rules; boundary values for every threshold and duration; a seeded randomized invariant test (at most one CaptureEvent per occupancy episode, and every event has span >= settleDuration and range <= toleranceKg).
>
> Deliver docs/phase1-state-machine.md (state transition table including arming, and a Carry-forward section: Reading.at stamped from the same Clock; the indicator must be in continuous output mode, verified with raw frames in Phase 4; Phase 3 persists each CaptureEvent to the outbox synchronously before continuing), run ./gradlew test, and report results, complexity, and any assumption you made.

## Prompt 2: Phase 2 (server core)

Phase 2 is split in two. **2a is built and reviewed; only 2b remains.**

**2a, done (do not redo):** V2 migration (edge_api_key, ix_audit_ticket, ticket_summary net weight NULL unless CLOSED); canonical payload_hash v1 (docs/payload-hash-v1.md, vectors in server/src/test/resources/payload-hash-v1-vectors.json; server computes it, received_at excluded, weighbridge_id included); POST /api/v1/captures (201 new, 200 same hash, 409 different hash; INSERT ... ON CONFLICT DO NOTHING; 422 for invalid content, 400 for malformed JSON, 413 over 8 KB; source_frame at most 200 characters); GET /api/v1/captures/{eventId} and GET /api/v1/captures?linked=; API-key auth for the edge (X-API-Key, key stored as SHA-256); interim HTTP Basic users OPERATOR and ADMIN from environment variables for the UI endpoints; RFC 9457 problem details with urn:tolsetu:problem:* types; all entities and repositories (mapping only); request ids (X-Request-Id, in logs and in every problem body); ArchUnit rules, Spotless and a JaCoCo gate in both builds.

**2b, to do (plan first, wait for approval):**

> Plan Phase 2b in server. Same rules as 2a: package by feature, DTOs as records, ProblemDetail for every error, nothing about a ticket in the capture ingestion transaction, no edits to V1 or V2 (a V3 only if a plan item proves it necessary, and then say why).
> 1. POST /api/v1/captures/{eventId}/confirm {vehicleNo} (OPERATOR or ADMIN): normalise the plate once (ASCII check first, strip spaces and hyphens, uppercase with Locale.ROOT, ^[A-Z0-9]{6,15}$, else 422). Load the capture (404). If it is already linked: same plate gives an idempotent 200, another plate gives 409. Otherwise lock the weighbridge's OPEN ticket for that plate with SELECT ... FOR UPDATE; none found: insert an OPEN ticket and link seq 1; found: insert link seq 2 first (the guard trigger needs the ticket OPEN), then set CLOSED. Keep @Version on the ticket and rely on the unique constraints (ux_open_ticket, (ticket_id, seq), capture_id) as the final arbiter; retry up to 3 times on unique violation, deadlock (40P01) or serialization failure (40001), then 409 concurrent-update, never 500. opened_at is the first capture's captured_at and closed_at the second's; attaching a capture older than the ticket's first capture is a 409 capture-out-of-order. Net weight comes only from ticket_summary.
> 2. GET /api/v1/tickets (paged; date range interpreted in Asia/Kolkata; vehicle and status filters; sort whitelist; page size capped) and GET /api/v1/tickets/{id} (captures and audit rows). Reports filter by status: only CLOSED tickets have a net weight.
> 3. PATCH /api/v1/tickets/{id}/vehicle {vehicleNo, reason, version}: OPEN or CLOSED only (CANCELLED is 409); same value is a no-op with no audit row; a plate that collides with another OPEN ticket of the weighbridge is 409 vehicle-open-ticket-exists; stale version is 409 ticket-version-conflict; the ticket update and the audit_log row (action VEHICLE_CORRECTED, actor = authenticated username) share one transaction.
> 4. POST /api/v1/tickets/{id}/cancel {reason, version} (ADMIN only): allowed on OPEN or CLOSED, keeps closed_at, writes audit_log (action CANCELLED). Cancelling consumes the linked captures permanently; document that plate mistakes use the correction path. Cancel racing a link: if the link commits first the versioned cancel matches 0 rows (409); if the cancel commits first the guard trigger rejects the link (map P0001 to 409 ticket-not-open).
> 5. GET /api/v1/tickets/stale?olderThan= (ADMIN): report only, from ix_open_ticket_age, with tolsetu.tickets.stale-after as the default. No auto-cancel.
>
> Not in 2b: no admin close-with-reason (impossible under V1: CLOSED needs exactly two links), no photo PUT (Phase 5), no auto-cancel, no heartbeat or commands (Phase 3), no SSE (Phase 6).
>
> Tests (Testcontainers postgres:18, MutableClock): ConfirmPairingTest (empty-then-loaded and loaded-then-empty both net 15000, plate variants, re-confirm idempotent, other plate 409, unknown 404, third capture starts a new ticket, out of order 409); ConcurrentConfirmTest (two captures same plate gives one CLOSED ticket with 2 links, three give one CLOSED and one OPEN, same capture confirmed twice concurrently gives one ticket, same capture with two plates gives one winner and one 409; SQL invariants after each run); CancelVersusLinkRaceTest (deterministic with a test-held transaction and latches, plus a randomized loop); TicketLifecycleTest (correction audit old/new/reason/actor, CANCELLED 409 with no audit row, collision 409, stale version 409, audit failure rolls the ticket update back, cancel of closed keeps closed_at, double cancel 409, reason required, no endpoint edits a weight); StaleTicketSweepTest (exact cutoff boundary, CLOSED excluded); SecurityMatrixTest extended to every new endpoint x {none, edge key, OPERATOR, ADMIN}. Before reporting, run mutation checks and show each makes a named test fail: drop the row lock, swap the flush order of link and close, drop the unique-violation retry. Extend docs/postman with the new requests.

## Prompt 3: Phase 3 (edge to server)

> Plan Phase 3: H2 outbox in edge-agent, retry with backoff, idempotent resend, heartbeat (include edge clock for skew), command long-poll. Share the capture JSON contract through golden-file tests in both projects. Tests: network cut mid-send, and killing the process mid-write, each checking nothing is lost or duplicated.

## Prompt 4: Phase 4 (real hardware), only after you have raw frames

> Here are raw serial frames from the indicator with the weight shown on its display for each: [paste 20-30 lines, including empty scale, truck moving and truck settled]. Write a FrameParser for exactly this format with tests built from these lines, including bad-frame handling. Check whether the indicator sends its own stability flag and map it to Reading.deviceStable. Add a jSerialComm source with reconnect and read timeout behind an interface so the detector never touches the port.

## Parallel track: site information (do not wait for Phase 3)

Raw frames from PuTTY with the displayed weight for each; indicator brand, model and port settings; update rate; camera model and snapshot/RTSP details; cabin PC OS and internet reliability; what the printed slip must show; confirm with the local Legal Metrology office what the software may display.

## Habits
- One phase per commit series; review the diff in IntelliJ before approving.
- Manual-approval mode for edits (JetBrains: auto mode can edit IDE config files).
- If a prompt is too big, ask for the plan first and split it.
