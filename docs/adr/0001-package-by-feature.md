# ADR 0001: Package by feature

Status: accepted

## Context
Both projects are small, but the server will grow ticket, audit, photo and report code. A layer-first layout (all controllers together, all repositories together) spreads one change across many packages and lets any controller reach any repository.

## Decision
- Code is grouped by feature under `com.tolsetu.server` (`capture`, `ticket`, `audit`) and `com.tolsetu.edge` (`stability`, later `outbox`, `serial`, `camera`). Each feature holds its own controller, service, repository, entities and DTOs.
- Two cross-cutting packages: `common` (shared web basics: problem details, filters, request id, plate normaliser, clock) and `security`. Neither may depend on a feature; `security` may not depend on a business feature either.
- Controllers are package-private, depend on services and DTOs only, never on repositories or entities. DTOs are records, never entities. Dependencies are injected through constructors.
- Features may not form cycles.

## Consequences
- A feature can be read, changed and deleted as a unit.
- The rules are enforced, not just agreed: `ArchitectureTest` in both builds (no cycles between feature packages; controllers never touch repositories or entities and depend only on services, DTOs and the shared basics; `common` depends on no feature; `security` depends on no business feature; no field injection; controllers are package-private). A violation fails `build`.
- Sharing between features goes through a service of the owning feature or through `common`. Moving something into `common` must not pull a feature dependency with it.
