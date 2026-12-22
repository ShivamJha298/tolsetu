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

> Plan Phase 2 in server. First define and document the canonical payload_hash form (exact fields, order, integer formatting, ISO-8601 UTC timestamps with fixed precision) and pin it with a golden file before any hash code. Then: JPA entities and repositories matching V1__init.sql (including ticket_capture and a read-only mapping for ticket_summary); POST /api/v1/captures with idempotency by payload hash (same eventId and hash returns 200, different hash 409, photo key excluded from the hash); POST /api/v1/captures/{eventId}/confirm that normalises the plate (uppercase, strip spaces and hyphens), then opens a ticket or attaches as position 2 and closes it, under optimistic locking; API-key filter for the edge device; an admin cancel and close-with-reason path that writes audit_log; a stale-open-ticket sweep. Out-of-range weight returns 422. Plate correction on OPEN or CLOSED tickets writes an audit_log row in the same transaction. Testcontainers tests for duplicates, concurrent cancel versus link, pairing in both orders, one-open-ticket, concurrent confirms, and cancel of a closed ticket. Records for DTOs, ProblemDetail for errors.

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
