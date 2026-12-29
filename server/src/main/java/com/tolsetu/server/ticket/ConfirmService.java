package com.tolsetu.server.ticket;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.tolsetu.server.common.FieldViolation;
import com.tolsetu.server.common.RequestValidationException;
import com.tolsetu.server.common.RetryPolicy;
import com.tolsetu.server.common.SqlErrors;
import com.tolsetu.server.common.VehicleNumbers;

/**
 * Confirms a capture into a ticket. This class has no transaction: it validates, then runs {@link ConfirmAttempt}
 * (one transaction per attempt) and repeats it up to three more times when the attempt lost a race: a unique
 * violation on one of the pairing constraints, a deadlock (40P01) or a serialization failure (40001). The unique
 * constraints stay the final arbiter; the retry just lets the loser see the winner's committed rows.
 */
@Service
public class ConfirmService {

	public record Result(boolean created, TicketView ticket) {
	}

	static final int RETRIES = 3;

	/** Constraints whose violation means "someone else just paired the same thing": safe to retry. */
	static final Set<String> RETRYABLE_CONSTRAINTS = Set.of("ux_open_ticket", "ticket_capture_pkey",
			"ticket_capture_capture_id_key");

	private final ConfirmAttempt attempt;

	private final TicketService tickets;

	private final RetryPolicy retry;

	ConfirmService(ConfirmAttempt attempt, TicketService tickets, RetryPolicy.Backoff backoff) {
		this.attempt = attempt;
		this.tickets = tickets;
		this.retry = new RetryPolicy(RETRIES, ConfirmService::retryable, backoff);
	}

	static boolean retryable(Throwable ex) {
		if (SqlErrors.isConcurrencyFailure(ex)) {
			return true;
		}
		return SqlErrors.UNIQUE_VIOLATION.equals(SqlErrors.state(ex))
				&& RETRYABLE_CONSTRAINTS.contains(SqlErrors.constraint(ex));
	}

	public Result confirm(UUID eventId, ConfirmRequest request) {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			throw new IllegalStateException("ConfirmService must run outside a transaction: it retries whole transactions");
		}
		String plate = VehicleNumbers.normalize(request == null ? null : request.vehicleNo())
			.orElseThrow(() -> new RequestValidationException(List.of(new FieldViolation("vehicleNo",
					"must be 6 to 15 letters or digits (spaces and hyphens are ignored)"))));
		ConfirmAttempt.Outcome outcome = retry.run("confirm", () -> attempt.run(eventId, plate));
		return new Result(outcome.created(), tickets.detail(outcome.ticketId()));
	}

}
