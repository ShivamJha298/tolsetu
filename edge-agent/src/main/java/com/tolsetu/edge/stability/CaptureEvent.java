package com.tolsetu.edge.stability;

import java.time.Instant;
import java.util.UUID;

/**
 * A stable weight that was captured exactly once for one occupancy of the scale.
 *
 * @param eventId    random id; the server ingests idempotently by this id
 * @param weightKg   median weight of the stable window, in whole kilograms
 * @param capturedAt timestamp of the last reading of the window (the moment the window closed)
 */
public record CaptureEvent(UUID eventId, int weightKg, Instant capturedAt) {
}
