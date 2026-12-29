package com.tolsetu.server.ticket;

import java.time.Instant;

/** A row of the ticket list. {@code netWeightKg} is present only for CLOSED tickets (the view derives it). */
public record TicketListItem(long id, long weighbridgeId, String vehicleNo, String status, Instant openedAt,
		Instant closedAt, Instant cancelledAt, Integer firstWeightKg, Integer secondWeightKg, Integer netWeightKg) {

	static TicketListItem of(TicketSummary t) {
		return new TicketListItem(t.getId(), t.getWeighbridgeId(), t.getVehicleNo(), t.getStatus(), t.getOpenedAt(),
				t.getClosedAt(), t.getCancelledAt(), t.getFirstWeightKg(), t.getSecondWeightKg(), t.getNetWeightKg());
	}

}
