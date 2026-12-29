# ADR 0004: Ticket pairing, locking and retries

Status: accepted

## Context
A ticket is two confirmed captures of one vehicle: the operator confirms a capture with a plate (`POST /api/v1/captures/{eventId}/confirm`); the first confirm opens a ticket, the second closes it. Several operators, retries and the edge can act at the same moment, and the database (V1) already holds the final guards: `ux_open_ticket` (one OPEN ticket per plate and weighbridge), `(ticket_id, seq)` primary key, `capture_id` UNIQUE, a guard trigger that accepts a link only while the ticket is OPEN, and a deferred trigger that requires exactly two links for CLOSED.

## Decision
- **One transaction per attempt, READ COMMITTED.** Do not raise the isolation: the re-check after a lock wait depends on it, and at REPEATABLE READ the same statement fails with 40001.
- **Lock order, always:** capture row (`FOR NO KEY UPDATE`), then the OPEN ticket row (`SELECT ... FOR UPDATE`), then the link insert, then the audit insert. Cancel and plate correction lock only the ticket (optimistic `@Version` update), so they cannot form a cycle with confirm.
- **Write order inside confirm:** insert link seq 2 and flush, then close the ticket and flush. The guard trigger rejects a link on a ticket that is no longer OPEN, so the order is not interchangeable. Explicit flushes keep it that way (Hibernate would otherwise run inserts before updates by itself).
- **Retries sit outside the transaction.** `ConfirmService` has no transaction and repeats `ConfirmAttempt` (one transaction each) up to 3 more times when it loses a race: unique violation on `ux_open_ticket`, `ticket_capture_pkey` or `ticket_capture_capture_id_key`, deadlock (40P01) or serialization failure (40001). Exhaustion is 409 `concurrent-update`, never 500. The unique constraints stay the final arbiter; the retry lets the loser see the winner's committed rows.
- **Error map.** 23505 on the three constraints above: retry in confirm; in a plate correction `ux_open_ticket` is 409 `vehicle-open-ticket-exists`. 40P01 and 40001: retry in confirm, 409 `concurrent-update` elsewhere. P0001 from the link guard: 409 `ticket-not-open` (a backstop: with the row lock a confirm that waited behind a cancel re-checks the row and opens a new ticket instead). A stale `@Version` is 409 `ticket-version-conflict`. Any other constraint violation still reaches the safety net (409 or 422 plus an ERROR log), which tests assert never fires for valid requests.
- **Audit rows share the transaction of the change.** `AuditService.record` has `MANDATORY` propagation, so it cannot write outside the caller's transaction; if it fails the ticket change rolls back.
- **Cancelling consumes the captures for good** (`capture_id` is UNIQUE and links freeze). A wrong plate is fixed with the audited correction, not by cancelling.
- Not audited: confirm (the links are immutable facts and `audit_log` requires a reason). Not in 2b: admin close, photo upload, auto-cancel (the stale endpoint only reports).

## Consequences
- Dropping a lock does not change the final data (the constraints and the retry still make it right), so the lock tests look at which statement a blocked backend is waiting in (`pg_stat_activity`) instead of at the outcome.
- Enforced by tests: `ConfirmPairingTest`, `ConcurrentConfirmTest`, `TicketLockTest`, `ConfirmRetryTest`, `CancelVersusLinkRaceTest`, `TicketLifecycleTest`, `PairingErrorsTest`, and the SQL invariants every ticket test checks afterwards. Mutation checks (drop either row lock, swap the link and close flush, drop the retry, ignore the client version, loosen the cancel authorisation, `<=` at the stale cutoff, drop the out-of-order check, audit propagation) were shown to fail named tests.
- A capture older than the first capture of an OPEN ticket is refused (409 `capture-out-of-order`). If delayed uploads make that common, links can be re-ordered while the ticket is OPEN (the guard trigger allows it); that is not built.
