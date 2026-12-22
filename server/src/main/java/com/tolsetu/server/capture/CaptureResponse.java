package com.tolsetu.server.capture;

import java.time.Instant;
import java.util.UUID;

/** Acknowledgement for an ingested capture; identical for a first send (201) and a repeat (200). */
public record CaptureResponse(UUID eventId, Instant receivedAt) {
}
