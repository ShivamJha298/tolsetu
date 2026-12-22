package com.tolsetu.server.capture;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Read model of a capture for the UI. {@code ticketId} is null until the capture is confirmed into a ticket. */
public record CaptureView(UUID eventId, long weighbridgeId, int weightKg, Instant capturedAt, Instant receivedAt,
		String plateDetected, BigDecimal plateConfidence, String photoKey, Long ticketId) {
}
