# TolSetu

A Dharam Kanta (truck weighbridge) logging system. It reads the weight from a digital weight indicator, records each truck's two weighings (empty and loaded, in either order), pairs them into a ticket with a net weight, and keeps an audited record. Plan: [docs/TolSetu_Build_Plan.md](docs/TolSetu_Build_Plan.md). Decisions: [docs/adr](docs/adr).

Status: Phase 1 (edge stability detector), Phase 2a (server capture ingestion) and Phase 2b (ticket pairing, plate correction, cancel, stale report) are built. The edge-to-server outbox (3), real hardware (4), camera (5) and the UI (6) are not.

## Architecture

```mermaid
flowchart LR
    IND["Weight indicator<br/>(read only)"] -. "serial, Phase 4" .-> EDGE
    CAM["IP camera"] -. "snapshot, Phase 5" .-> EDGE
    subgraph PC["Cabin PC (one site, one machine)"]
        EDGE["Edge agent<br/>stability detector (built)<br/>H2 outbox (Phase 3)"]
        SRV["Server (Spring Boot)<br/>capture ingestion (built)<br/>tickets (2b)"]
        DB[("PostgreSQL 18")]
        EDGE -. "POST /api/v1/captures<br/>X-API-Key, Phase 3" .-> SRV
        SRV --> DB
    end
    OP["Operator browser"] -. "UI, Phase 6" .-> SRV
```

Dashed lines are not built yet. Two independent Gradle builds share no code: `server/` and `edge-agent/`. They agree on the capture JSON through golden files, not a shared module.

## Run it (server, dev profile)

Needs JDK 25 (Gradle finds it through the toolchain) and a native PostgreSQL 18 with a `tolsetu` database and role. Docker is only needed for the tests.

```powershell
$env:TOLSETU_DB_PASSWORD = "..."
$env:TOLSETU_DEV_EDGE_KEY = "<at least 32 random characters>"
$env:TOLSETU_OPERATOR_PASSWORD = "..."
$env:TOLSETU_ADMIN_PASSWORD = "..."
cd server
$env:SPRING_PROFILES_ACTIVE = "dev"
.\gradlew.bat bootRun
```

Flyway applies the migrations on start. Try it with the Postman collection in `docs/postman/` (variables only, no secrets in the file).

## Test it

```powershell
cd server;     .\gradlew.bat build    # Docker must be running (Testcontainers, postgres:18)
cd edge-agent; .\gradlew.bat build
```

`build` runs the tests, the ArchUnit architecture rules, `spotlessCheck` and the JaCoCo coverage gate. `.\gradlew.bat spotlessApply` fixes formatting. Reports: `build/reports/tests` and `build/reports/jacoco`.

## API (server, `/api/v1`)

| Endpoint | Who | What |
|---|---|---|
| `POST /captures` | edge key | Idempotent capture ingestion: 201 new, 200 repeat, 409 same event id with other content. |
| `GET /captures`, `GET /captures/{eventId}` | operator, admin | Read captures (`linked=false` lists those waiting for a plate). |
| `POST /captures/{eventId}/confirm` | operator, admin | Pair a capture into a ticket by plate: 201 when linked, 200 when already confirmed for the same plate. The first capture opens the ticket, the second closes it ([ADR 0004](docs/adr/0004-ticket-pairing-concurrency.md)). |
| `GET /tickets`, `GET /tickets/{id}` | operator, admin | List (dates are Asia/Kolkata days, filters `vehicle`, `status`, sort whitelist, page size at most 100) and detail with captures and audit rows. Net weight only for CLOSED tickets. |
| `PATCH /tickets/{id}/vehicle` | operator, admin | Correct the plate of an OPEN or CLOSED ticket; needs `reason` and the `version` you saw; writes an audit row. |
| `POST /tickets/{id}/cancel` | admin | Cancel an OPEN or CLOSED ticket (needs `reason` and `version`; the captures are consumed for good). |
| `GET /tickets/stale?olderThan=PT12H` | admin | Report OPEN tickets older than the given age (default `tolsetu.tickets.stale-after`, 24 hours). Reports only; nothing is cancelled. |

Postman: [docs/postman](docs/postman). No endpoint can change a weight.

## Environment variables

| Variable | Used by | Meaning |
|---|---|---|
| `TOLSETU_DB_PASSWORD` | server, dev profile | Password of the `tolsetu` PostgreSQL role. Required in dev. Never hardcode it. |
| `TOLSETU_DEV_EDGE_KEY` | server, dev profile | Optional. At least 32 characters. Its SHA-256 is stored for the dev weighbridge so the edge or Postman can call the API. Never logged. |
| `TOLSETU_DEV_WEIGHBRIDGE_CODE` | server, dev profile | Code of the dev weighbridge. Default `WB1`. |
| `TOLSETU_OPERATOR_PASSWORD` | server | Password of the interim `operator` user (HTTP Basic). Blank means the user does not exist. |
| `TOLSETU_ADMIN_PASSWORD` | server | Password of the interim `admin` user. Blank means the user does not exist. |
| `SPRING_PROFILES_ACTIVE` | server | `dev` for local work. `prod` switches the console log to JSON; the production datasource and deployment settings are not defined yet. |

## Security notes

- **Edge keys:** a 32-byte random key per device, sent in `X-API-Key`, stored only as a SHA-256 hash, revocable. The weighbridge comes from the key, never from the request body. Issue production keys with SQL; there is no endpoint for it.
- **UI login is interim:** HTTP Basic with two env-var users until the real login in Phase 6. No users exist unless their password variable is set.
- **Not done yet:** TLS and rate limiting. With the server on the cabin PC the edge talks over localhost; see ADR 0002 before exposing the server to a network.
- **Input limits:** request bodies over 8 KB are rejected with 413; `source_frame` is capped at 200 characters; weights are integer kg in 1 to 200000; no silent type coercion.
- **Errors** are RFC 9457 problem details and never contain SQL, stack traces or secrets. Every response has an `X-Request-Id`, repeated as `requestId` in problem bodies and in the logs.
- **Logs never contain** keys, key hashes, passwords or payload hashes. Tests capture the log at DEBUG and check this.
- **The indicator is never written to.** Its frame format is unknown until real samples exist, and nothing in the code invents one.
- Captured weights cannot be edited (database trigger); corrections go through audited, append-only records.
