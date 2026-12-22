# Phase 1: stability state machine

Code: `edge-agent/src/main/java/com/tolsetu/edge/stability/` (`StabilityDetector`, `StabilityConfig`, `Reading`,
`CaptureEvent`, `StabilityState`). No hardware and no frame parser: the indicator's frame format is unknown.

## Types

| Type | Meaning |
|---|---|
| `Reading(int weightKg, Instant at, Boolean deviceStable)` | One sample. `deviceStable`: `null` = unknown (never treated as false), `false` = the indicator says unstable. |
| `CaptureEvent(UUID eventId, int weightKg, Instant capturedAt)` | Exactly one per occupancy. Weight is the median of the window; `capturedAt` is the last reading's `at` (the moment the window closed). |
| `StabilityState` | `EMPTY`, `SETTLING`, `CAPTURED`, `FAULT`. Whether the detector may capture is a separate **armed** flag. |

## Clock rules

* `Reading.at` drives every window, dropout and return-to-empty decision.
* The injected `Clock` is used for staleness only: `onReading` records when a valid reading was received,
  `tick()` compares that with the clock.
* Both are driven by a manual clock in the tests; there are no sleeps.

## Classification and window

* **Empty:** `weightKg <= emptyThresholdKg`. **Occupied:** above it. (A weight equal to the threshold is empty.)
* **Window:** readings are kept while `max - min <= toleranceKg` over the whole window. A reading that would make the
  range exceed the tolerance restarts the window from that reading (a range of exactly `toleranceKg` is kept).
* **Settled:** `last.at - first.at >= settleDuration`.
* **Unstable device flag:** a reading with `deviceStable == false` clears the window. It never joins a window.
* **Median:** sorted weights; for an even count the floored mean of the two middle values.
* **Invalid input** is ignored and does not refresh staleness: negative weight, weight above `maxWeightKg`,
  timestamp older than the last accepted reading (equal timestamps are accepted). One WARN per run of ignored
  readings, never one per reading.

## Configuration (`tolsetu.edge.stability`)

| Key | Rule |
|---|---|
| `empty-threshold-kg` | `>= 0` |
| `tolerance-kg` | `>= 0` |
| `settle-duration` | `> 0` |
| `return-to-empty-duration` | `> 0` and `>= dropout-grace` |
| `dropout-grace` | `> 0` and `< settle-duration` |
| `stale-timeout` | `> 0` |
| `max-weight-kg` | default 200000; `> empty-threshold-kg` and `<= 200000` (the schema CHECK) |

The values in `application.yaml` are placeholders until real indicator data exists. There is no `armOnStartup`.

## Transition table

"occupied" and "empty" are as defined above. `armed` is false at startup.

| State (armed) | Input | Action | Next state (armed) |
|---|---|---|---|
| EMPTY (no) | occupied | reset the empty timer, warn once per episode | EMPTY (no) |
| EMPTY (no) | empty | start the empty timer if not running; once it spans `returnToEmptyDuration`: **arm** | EMPTY (no, then yes) |
| EMPTY (yes) | empty | nothing | EMPTY (yes) |
| EMPTY (yes) | occupied | start a window with this reading (empty window if `deviceStable == false`) | SETTLING (yes) |
| SETTLING | occupied, `deviceStable == false` | clear the window, clear the dropout timer | SETTLING |
| SETTLING | occupied, range would exceed `toleranceKg` | restart the window from this reading | SETTLING |
| SETTLING | occupied, otherwise | append; if the window spans `>= settleDuration`: **emit one CaptureEvent**, unarm | CAPTURED (no) |
| SETTLING | empty, shorter than `dropoutGrace` | ignored (window kept) | SETTLING |
| SETTLING | empty, `>= dropoutGrace` since the first empty reading | clear the window | EMPTY (yes) |
| CAPTURED (no) | occupied | reset the empty timer; warn once per episode if the weight differs by more than `toleranceKg` from the captured weight | CAPTURED (no) |
| CAPTURED (no) | empty | start the empty timer if not running; once it spans `returnToEmptyDuration`: **arm** | CAPTURED (no), then EMPTY (yes) |
| any except FAULT | `tick()`, no valid reading for `staleTimeout` | clear the window and both timers; remember the situation | FAULT |
| FAULT | `tick()` | nothing | FAULT |
| FAULT | next valid reading | clear both timers (silent time never counts); resume the remembered situation, then handle the reading | see below |

What FAULT remembers: from CAPTURED it resumes as **CAPTURED (unarmed)**; from unarmed EMPTY it resumes as
**EMPTY (unarmed)**; from armed EMPTY or SETTLING it resumes as **EMPTY (armed)** and starts a fresh window if the
weight is occupied. A truck parked through a cable blip is therefore never captured twice.

## `tick()` contract

* Never emits an event.
* Moves to FAULT when `clock.instant() - lastReceivedAt >= staleTimeout`. `lastReceivedAt` is set from the clock by
  each **valid** reading; invalid readings do not refresh it. The construction time counts as the first
  received time, so a detector that never gets a reading enters FAULT.
* Does nothing in FAULT; calling it repeatedly is harmless.
* Not yet scheduled by any component. Phase 3/4 calls it periodically, for example every `staleTimeout / 4`.
* `onReading` and `tick()` are synchronized because different threads will call them.

## Complexity

`onReading` is O(1) amortised. A capture sorts the window once: O(n log n) in the number of readings in one settle
window (settle duration x indicator update rate). Memory is O(n).

## Assumptions

* The thresholds in `application.yaml` are guesses; the indicator's update rate and weight resolution are unknown.
* `capturedAt` marks when the window closed, not when it opened.
* A truck that brakes on the scale and moves by more than the tolerance restarts the window.

## Carry-forward

* **`Reading.at` must be stamped from the same `Clock`** that is injected into the detector (and used by `tick()`).
  A source clock that steps backwards makes later readings look out of order: they are ignored with one warning
  and the detector goes to FAULT until time catches up.
* **The indicator must be in continuous output mode.** A mode that sends a frame only on a button press or a
  stable weight starves the detector (`tick()` would report FAULT). Verify with the raw frames in Phase 4.
* **Phase 3 persists each `CaptureEvent` to the outbox synchronously before continuing.** The detector has already
  unarmed itself when the event is returned; a crash between emitting and persisting would lose the capture.
