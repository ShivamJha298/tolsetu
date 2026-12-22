# TolSetu

Dharam Kanta (truck weighbridge) logging system. Full plan: docs/TolSetu_Build_Plan.md

## Layout (monorepo: one git repo, two independent Gradle builds)
- server/      Spring Boot 4.2.0, Java 25, Gradle Groovy, PostgreSQL 18, Flyway. Package com.tolsetu.server
- edge-agent/  Spring Boot (no web server) on the cabin PC: serial, camera, H2 outbox. Package com.tolsetu.edge
- docs/        Plans and decisions
Each project has its own gradlew. Keep two independent builds; share the capture JSON contract through golden-file tests in both, not a shared module, unless several shared types appear.

## Commands
Run inside server/ or edge-agent/: ./gradlew build | ./gradlew test | ./gradlew bootRun
Windows: .\gradlew.bat ... Docker must be running for server tests (Testcontainers).

## Domain rules
- Weights are integer kg. Timestamps are stored in UTC, shown in Asia/Kolkata.
- Capture only a stable reading; require return to empty before the next capture.
- net = abs(first - second); trucks may arrive empty or loaded.
- Ingestion is idempotent by event UUID.
- Captured weights are never edited (DB trigger enforces it). Corrections are audited with a reason.
- Vehicle numbers are normalised once (uppercase, no spaces or hyphens) before storage; DB enforces ^[A-Z0-9]{6,15}$.
- vehicle_no may be corrected while a ticket is OPEN or CLOSED, with a mandatory audit_log row written by the app, and never when CANCELLED.
- audit_log is append-only (DB trigger).
- Net weight is derived from linked captures (ticket_summary view), never stored.
- Stability: Reading.at drives window logic; the injected Clock is used only by tick() for staleness. After CAPTURED, even across FAULT or restart, require a sustained return to empty before re-arming.
- Schema source of truth: the Flyway migrations in server/src/main/resources/db/migration. docs/schema/V1__init.sql is the V1 copy (a test pins them byte-for-byte). V1 is never edited; changes go in V2 and later.
- Never write to the weight indicator.
- The indicator's frame format is UNKNOWN until real samples exist. Do not invent it.

## Code rules
- Package by feature. Constructor injection. DTOs at the API, never entities.
- Validate input; errors as ProblemDetail.
- Schema changes only through new Flyway migrations; ddl-auto=validate.
- Inject Clock and serial source so logic is testable without hardware.
- Tests required for parser, state machine, pairing and idempotency.
- No Lombok. Prefer records for immutable data.
- No secrets in code or git. Dev DB password comes from the TOLSETU_DB_PASSWORD environment variable; never hardcode it.
- Do not add dependencies without saying why.
- Work one phase at a time; plan first and wait for approval. Run ./gradlew build before saying done.
