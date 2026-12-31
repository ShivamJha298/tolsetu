package com.tolsetu.server.ticket;

import java.time.Instant;
import java.util.List;

import com.tolsetu.server.audit.AuditEntry;

/** A ticket with its captures and audit rows. {@code version} is what a correction or cancel must send back. */
public record TicketView(long id, long weighbridgeId, String vehicleNo, String status, Instant openedAt,
		Instant closedAt, Instant cancelledAt, long version, Integer firstWeightKg, Integer secondWeightKg,
		Integer netWeightKg, List<LinkedCapture> captures, List<AuditEntry> audit) {
}
