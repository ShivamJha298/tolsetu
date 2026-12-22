package com.tolsetu.server.capture;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Body of {@code POST /api/v1/captures}. There is deliberately no weighbridge field: the weighbridge comes from the
 * edge API key, and anything extra in the body is ignored. {@code capturedAt} is text (ISO-8601 with an offset) so
 * a JSON number can never be mistaken for an instant.
 * <p>
 * No Bean Validation annotations: every rule (required fields, ranges, formats, the V1 CHECK limits, encoding) lives
 * in {@code CaptureIngestionService} and {@code CaptureFacts.normalize}, in one place with the constants it shares
 * with the hash, so all problems of a request are reported together as one 422.
 */
public record CaptureRequest(UUID eventId, Integer weightKg, String capturedAt, String plateDetected,
		BigDecimal plateConfidence, String sourceFrame) {
}
