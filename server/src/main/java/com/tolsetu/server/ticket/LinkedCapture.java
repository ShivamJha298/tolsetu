package com.tolsetu.server.ticket;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One capture of a ticket, in position {@code seq} (1 = first weighing, 2 = second). */
public record LinkedCapture(int seq, UUID eventId, int weightKg, Instant capturedAt, String plateDetected,
		BigDecimal plateConfidence, String photoKey) {
}
