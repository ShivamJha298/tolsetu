# ADR 0002: Single-site local deployment

Status: accepted. Supersedes the "hosted server" assumption in the Build Plan.

## Context
There is one weighbridge at one site. The first version was planned with a hosted server and a cabin PC, which adds hosting, TLS exposure, accounts, backups off site and a network that can fail for hours.

## Decision
- For v1 the server (Spring Boot with PostgreSQL 18) and the edge agent run on the same Windows PC in the operator cabin. Hosting is dropped from v1.
- The edge talks to the server over localhost. The edge still connects out to the server's API and keeps its own H2 outbox, so the two can be moved apart later without changing the contract.
- The outbox is trimmed: a row is deleted once the server acknowledges it (2xx), with a retention cap for rows that are not acknowledged and for dead letters (409 and 422 are never retried forever; they alert and are kept for inspection). Outages are expected to be short because the server is on the same machine; the outbox is a safety net against a server restart or crash, not a long offline store.
- The operator UI is served by the same server and opened in a browser on the cabin PC.

## Consequences
- No hosting, public TLS or cloud accounts in v1. Phase 7 becomes backups, monitoring and running both programs as Windows services.
- One machine is one failure domain. Backups of PostgreSQL to another disk or machine are mandatory before go-live (Phase 7: a restore must have been tried).
- The server must not be exposed beyond the cabin network until TLS, real login (Phase 6) and rate limiting exist. Interim Basic users and plain HTTP are acceptable only on localhost.
- The edge clock and the server clock are the same machine, but the heartbeat still reports the edge clock offset so a wrong PC clock is visible.
- Moving to a hosted server later is a deployment change plus TLS and per-device keys, not a redesign: the idempotent API (ADR 0003) and the outbox already assume an unreliable link.
