package com.tolsetu.server.ticket;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.tolsetu.server.common.ApiProblemException;
import com.tolsetu.server.common.SqlErrors;

/**
 * One attempt to pair a capture into a ticket: exactly one transaction (READ COMMITTED; do not raise the isolation,
 * the re-check after a lock wait depends on it). {@link ConfirmService} repeats it from outside when it loses a race.
 * <p>
 * Lock order, always: capture row, then ticket row, then the link insert. Cancel and plate correction lock only the
 * ticket, so they cannot form a cycle with this.
 */
@Component
public class ConfirmAttempt {

	public record Outcome(long ticketId, boolean created) {
	}

	private record CaptureRow(long weighbridgeId, Instant capturedAt) {
	}

	private record LinkRow(long ticketId, String vehicleNo, String status) {
	}

	private final JdbcClient jdbc;

	private final WeighingTicketRepository tickets;

	private final TicketCaptureRepository links;

	ConfirmAttempt(JdbcClient jdbc, WeighingTicketRepository tickets, TicketCaptureRepository links) {
		this.jdbc = jdbc;
		this.tickets = tickets;
		this.links = links;
	}

	@Transactional
	public Outcome run(UUID eventId, String vehicleNo) {
		// 1. Lock the capture row. A row lock fires no triggers, so the immutability guard is untouched.
		CaptureRow capture = jdbc
			.sql("SELECT weighbridge_id, captured_at FROM weight_capture WHERE event_id = :id FOR NO KEY UPDATE")
			.param("id", eventId)
			.query((rs, n) -> new CaptureRow(rs.getLong(1), rs.getObject(2, OffsetDateTime.class).toInstant()))
			.optional()
			.orElseThrow(() -> new ApiProblemException(HttpStatus.NOT_FOUND, "not-found",
					"No capture with this eventId"));

		// 2. Already linked: the same plate is an idempotent repeat, anything else is a conflict.
		Optional<LinkRow> existing = jdbc.sql("""
				SELECT k.ticket_id, t.vehicle_no, t.status
				FROM ticket_capture k JOIN weighing_ticket t ON t.id = k.ticket_id
				WHERE k.capture_id = :id
				""")
			.param("id", eventId)
			.query((rs, n) -> new LinkRow(rs.getLong(1), rs.getString(2), rs.getString(3)))
			.optional();
		if (existing.isPresent()) {
			LinkRow link = existing.get();
			if (TicketStatus.CANCELLED.name().equals(link.status())) {
				throw new ApiProblemException(HttpStatus.CONFLICT, "capture-consumed",
						"This capture belonged to a cancelled ticket and cannot be used again");
			}
			if (link.vehicleNo().equals(vehicleNo)) {
				return new Outcome(link.ticketId(), false);
			}
			throw new ApiProblemException(HttpStatus.CONFLICT, "capture-already-linked",
					"This capture is already confirmed for another vehicle");
		}

		// 3. Lock the weighbridge's OPEN ticket for this plate (FOR UPDATE).
		Optional<WeighingTicket> open = tickets.lockOpen(capture.weighbridgeId(), vehicleNo);
		if (open.isEmpty()) {
			// 4. First weighing: new OPEN ticket, then link 1.
			WeighingTicket ticket = tickets
				.saveAndFlush(WeighingTicket.open(capture.weighbridgeId(), vehicleNo, capture.capturedAt()));
			link(ticket.getId(), (short) 1, eventId);
			return new Outcome(ticket.getId(), true);
		}

		// 5. Second weighing.
		WeighingTicket ticket = open.get();
		List<Instant> firsts = jdbc.sql("""
				SELECT c.captured_at FROM ticket_capture k JOIN weight_capture c ON c.event_id = k.capture_id
				WHERE k.ticket_id = :t ORDER BY k.seq
				""")
			.param("t", ticket.getId())
			.query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant())
			.list();
		if (firsts.size() > 1) {
			throw new IllegalStateException("OPEN ticket " + ticket.getId() + " has " + firsts.size() + " links");
		}
		if (!firsts.isEmpty() && capture.capturedAt().isBefore(firsts.get(0))) {
			throw new ApiProblemException(HttpStatus.CONFLICT, "capture-out-of-order",
					"This capture is older than the first capture of the open ticket");
		}
		short seq = (short) (firsts.size() + 1);
		// The link goes first and is flushed: the guard trigger accepts a link only while the ticket is OPEN.
		link(ticket.getId(), seq, eventId);
		if (seq == 2) {
			ticket.close(capture.capturedAt());
			tickets.saveAndFlush(ticket);
		}
		return new Outcome(ticket.getId(), true);
	}

	private void link(long ticketId, short seq, UUID eventId) {
		try {
			links.saveAndFlush(TicketCapture.of(ticketId, seq, eventId));
		}
		catch (RuntimeException ex) {
			if (SqlErrors.RAISE_EXCEPTION.equals(SqlErrors.state(ex))) {
				// the guard trigger: the ticket is not OPEN any more (backstop; the row lock normally prevents this)
				throw new ApiProblemException(HttpStatus.CONFLICT, "ticket-not-open",
						"The ticket is no longer open, so no capture can be added to it");
			}
			throw ex;
		}
	}

}
