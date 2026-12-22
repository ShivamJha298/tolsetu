# TolSetu: Build Plan

Java 25, Spring Boot 4.2.0, Gradle, PostgreSQL. Version facts checked on 15 Dec 2026.

## 1. Requirements and assumptions

**Does:** reads weight from a digital weight indicator over USB/serial, reads the number plate from a camera, stores weight + plate + date/time, and exchanges data both ways between the weighbridge and the server.

**Assumed, please correct:**
- One weighbridge now, more possible later.
- Single site: the server and the edge agent run on the same Windows PC in the operator cabin. Hosting is dropped from v1 (docs/adr/0002-single-site-local-deployment.md).
- Indicator model and frame format are unknown.
- The indicator is read only. Nothing is written to it.

## 2. Architecture

```
Load cells -> Junction box -> Indicator
                                 | RS-232 to USB cable (virtual COM port)
IP camera --LAN snapshot/RTSP--> EDGE AGENT (cabin PC) -- local H2 outbox
                                 |  ^
                 HTTPS events    v  |  commands (edge always connects out)
                              SPRING BOOT SERVER -- PostgreSQL + photo storage
                                 |  ^
                      SSE live   v  |  REST actions
                              Operator / admin UI
```

| Direction | Data | Mechanism |
|---|---|---|
| Edge to server | Captures, photos | HTTPS, retried until acknowledged |
| Edge to server | Live weight, health | Heartbeat every 1-2 s, not stored |
| Server to edge | "Capture now", config | Edge long-polls |
| Server to UI | Live weight, new captures | Server-Sent Events |
| UI to server | Confirm, correct, cancel | REST |

**USB cable check:** an RS-232 to USB converter shows up as a COM port. If the indicator has its own USB socket, confirm what it does: it may not present a serial port at all.

## 3. Where and how data is stored

| Data | Where | Why |
|---|---|---|
| Unsent captures | H2 file on the cabin PC | Survives internet loss and restarts |
| Tickets, captures, audit | PostgreSQL on the server | System of record |
| Photos | Disk folder first, object storage (S3/GCS) later | Keep the database small; store only the key |
| Live weight | Memory only | No long-term value |

## 4. Database choice

| | PostgreSQL | MySQL | MongoDB |
|---|---|---|---|
| Fits tickets, captures, audit | Yes | Yes | Workable |
| Constraints between records | Strong (FK, CHECK, partial unique index) | Good (no partial indexes) | Mostly in application code |
| Reports (daily tonnage, per vehicle) | SQL | SQL | Aggregation pipeline |
| Raw device payloads | JSONB | JSON | Native |

**Use PostgreSQL 18** (latest 18.x). MySQL would also work. MongoDB can be used, and it does support transactions, but this data is relational and its integrity matters for money, so I would not make it the system of record.

## 5. Data model (Flyway `V1__init.sql`)

Authoritative files: `docs/schema/V1__init.sql` and `docs/schema/V1_smoke_test.sql`. Verified on PostgreSQL 18 through Testcontainers (`V1SchemaSmokeTest`): all 14 expected rejections fire, net weight = 15000, and the migration is byte-identical to the docs copy. V1 is never edited; later changes go in V2 and above.

Design rules:
- `weight_capture` rows are immutable facts (a trigger rejects edits and deletes; only `photo_key` may be set later). `source_frame` is nullable until Phase 4.
- A ticket points at captures through `ticket_capture` (position 1 or 2; a capture can belong to only one ticket). Net weight is derived in the `ticket_summary` view, never stored, so a correction cannot silently change a number that already printed.
- A CLOSED ticket must have two linked captures (deferred constraint trigger, checked at commit). Cancelling a closed ticket keeps `closed_at`.
- Vehicle numbers are normalised once in the application (uppercase, no spaces or hyphens); the database enforces `^[A-Z0-9]{6,15}$`.
- `payload_hash` (SHA-256 of the immutable fields, photo key excluded) decides 200 vs 409 on a repeated event id.
- `weighing_ticket.version` is the JPA `@Version` for concurrent closes; the partial unique index allows one OPEN ticket per vehicle per weighbridge.
- Stale tickets: `ix_open_ticket_age` supports a sweep that lists OPEN tickets older than N hours. An admin close or cancel needs a reason and writes `audit_log`.

A capture arrives with no ticket. It is attached when the plate is confirmed: an open ticket for that vehicle gets it as position 2 and closes, otherwise a new ticket opens with it as position 1. This works whether the truck arrives empty or loaded, and a misread plate cannot silently create records.

## 6. API contract (v1)

| Method and path | Caller | Notes |
|---|---|---|
| `POST /api/v1/captures` | Edge | New: 201. Same eventId and same payload hash: 200. Same eventId, different hash: 409 (photo key is excluded from the hash) |
| `PUT /api/v1/captures/{eventId}/photo` | Edge | Safe to repeat |
| `POST /api/v1/edge/heartbeat` | Edge | Live weight and health |
| `GET /api/v1/edge/commands` | Edge | Long-poll |
| `POST /api/v1/captures/{eventId}/confirm` | UI | `{vehicleNo}`; opens or closes a ticket |
| `GET /api/v1/tickets`, `/tickets/{id}` | UI | Filter by date and vehicle, paged |
| `POST /api/v1/tickets/{id}/cancel` | Admin | Reason required, audited |
| `GET /api/v1/stream` | UI | SSE |

Security: HTTPS only, one revocable API key per edge device, user login with OPERATOR and ADMIN roles, secrets in environment variables.

## 7. Create the projects with Spring Initializr

Open https://start.spring.io and generate **two** projects.

Common settings: Gradle - Groovy, Java, Spring Boot 4.2.0, Group `com.tolsetu`, Packaging Jar, Java 25.

| Artifact | Dependencies to add |
|---|---|
| `server` | Spring Web, Spring Data JPA, PostgreSQL Driver, Flyway Migration, Validation, Spring Security, Spring Boot Actuator, Testcontainers |
| `edge-agent` | JDBC API, H2 Database, Validation (outbound calls use the JDK `HttpClient`; no web starter) |

Then:
1. Click **Generate** for each; a zip downloads.
2. Unzip both into one folder:
   ```
   tolsetu/
     server/
     edge-agent/
     CLAUDE.md
   ```
3. Add the serial library to `edge-agent/build.gradle` (add it by hand):
   ```groovy
   implementation 'com.fazecast:jSerialComm:2.11.4'
   ```
4. In IntelliJ: **File > Open** the `server` folder, then link `edge-agent/build.gradle` as a second Gradle project from the Gradle tool window. Set the Gradle JVM to 25.
5. Run `./gradlew build` in each (`gradlew.bat build` on Windows). Testcontainers needs Docker running.

Check which JSON library Boot 4 resolves with `./gradlew dependencies` before adding one; the agent needs JSON only for the capture payload.

If you already have TolSetu code in IntelliJ, do not overwrite it. Generate into a new folder and merge.

### Packaging

| Goal | Command (run inside the project) |
|---|---|
| Runnable server or agent | `./gradlew bootJar` (output in `build/libs/`) |
| Source zip of the whole repo | `git archive --format=zip -o tolsetu.zip HEAD` |

`git archive` includes only committed files, so build output stays out. Keep secrets out of git. On the cabin PC, run the agent jar as a Windows service so it restarts after reboot.

## 8. Claude Code CLI in IntelliJ

1. Install the CLI.
   - Windows PowerShell: `irm https://claude.ai/install.ps1 | iex`
   - macOS / Linux / WSL: `curl -fsSL https://claude.ai/install.sh | bash`
2. In IntelliJ: **Settings > Plugins > Marketplace**, install **Claude Code**, restart.
3. In the IDE terminal: `cd` to `tolsetu`, run `git init`, commit the generated projects, then run `claude` and log in.
4. Put `CLAUDE.md` in `tolsetu/` before the first prompt.
5. Use manual approval for edits. On Windows, turn off **Accept connections from all network interfaces** under **Settings > Tools > Claude Code** and restart.
6. For each phase: plan mode (Shift+Tab), review the plan, approve, run tests, commit.

## 9. Roadmap

| Phase | Deliverable | Done when |
|---|---|---|
| 1. Edge core | Stability state machine with `tick()`, simulated reading source (no parser: frame format unknown) | JUnit tests pass for empty, moving, settled, repeat truck, stale feed, FAULT memory, restart |
| 2. Server core | Flyway schema, capture ingestion, confirm and pairing | Testcontainers tests pass, including duplicates |
| 3. Edge to server | H2 outbox, retry, heartbeat, commands | No loss or duplicates after a network cut and after a process kill mid-write |
| 4. Real hardware | jSerialComm adapter, parser for your indicator | Readings match the indicator display; bad-frame and unplug tests pass |
| 5. Camera and ANPR | Snapshot, plate recognition, manual override | Accuracy measured on your own truck photos |
| 6. UI and security | SSE screen, login, roles, reports | Operator completes a full two-pass weighing |
| 7. Deploy | Backups, monitoring, Windows service (hosting dropped from v1, see ADR 0002) | Restore from backup has been tried |

Phase 4 can move earlier once you have raw frames.

## 10. What to collect from the site

- Indicator brand, model, port type, manual.
- 20-30 raw frames from PuTTY with the displayed weight for each.
- Cabin PC operating system, internet reliability.
- Camera model and whether it gives a snapshot URL or RTSP; night lighting.
- Who confirms plates, and what the printed slip must show.

## References

- Claude Code with JetBrains: https://code.claude.com/docs/en/jetbrains
- Claude Code setup: https://code.claude.com/docs/en/setup
- jSerialComm: https://central.sonatype.com/artifact/com.fazecast/jSerialComm
- PostgreSQL releases: https://www.postgresql.org/docs/release/

## 11. Review decisions and open risks

Decided:
- Java 25 for both projects and the cabin PC runtime. PostgreSQL 18 (19 is available but just released).
- Two independent Gradle builds. Share the capture JSON contract with golden-file tests in both projects; revisit a shared module only if several shared types appear.
- Phase 1 consumes plain `Reading` values. No frame parser until real frames exist.

Open risks (none verified yet, treat as to-do):
- **Indicator format unknown.** Get the raw frames and site details (section 10) in parallel with Phases 1-3; Phase 4 depends on them.
- **Legal metrology.** Weighbridges used for billing are regulated in India. Confirm with the local Legal Metrology office what the slip may show and that the indicator display stays the legal reading.
- **Power loss at the cabin.** Plan a UPS and clean shutdown; the Phase 3 test must kill the process mid-write, not only cut the network.
- **Clock skew.** `captured_at` comes from the cabin PC. Enforce NTP and have the server record skew from heartbeats (`received_at` is already stored).
- **Photos and plates are personal data.** Decide who sees them, retention period, upload size and type limits before Phase 5.

Schema rules settled after the second review:
- Plate correction: `vehicle_no` may be edited while a ticket is OPEN or CLOSED, with a mandatory `audit_log` row written by the app. Never when CANCELLED. Weights are never edited.
- Cancelling a ticket permanently consumes its linked captures (`capture_id` is UNIQUE, links freeze). Use cancel only for stale or abandoned tickets, not for plate mistakes.
- `audit_log` is append-only (trigger). Reports must still filter `ticket_summary` by status. From V2 the view's `net_weight_kg` is NULL unless the ticket is CLOSED, so cancelled tickets cannot leak a net weight into billing reports (first and second weights stay visible).
- `weight_kg` is capped at 200000 as a backstop. The API must reject out-of-range values with 422 and the edge must park such events instead of retrying forever.
- `payload_hash` is computed by the server only; the edge sends no hash. Its canonical form (exact field list and order, integer formatting, ISO-8601 UTC timestamps with fixed millisecond precision) is defined in `docs/payload-hash-v1.md` before any hash code, and a golden file in the server pins it. `received_at` and `photo_key` are not hashed. The capture JSON contract is still pinned by golden files in both projects (Phase 3).
- The link guard locks the ticket row (`FOR SHARE`); Phase 2 adds a concurrent cancel-versus-link test.

Carry-forward to Phase 3 (edge outbox):
- Server responses to `POST /api/v1/captures`: 2xx means done. 401 and 403 mean a key problem: alert, keep the row, retry later. 5xx and network errors: retry with backoff.
- A 409 (same event id, different payload) is a **dead letter**: alert, keep the row, never retry it forever. The same applies to 422 (the edge must park an event the server will never accept).
- The heartbeat reports the edge clock offset, so a wrong cabin PC clock is visible on the server (`captured_at` comes from that clock).
