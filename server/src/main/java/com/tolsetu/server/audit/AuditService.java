package com.tolsetu.server.audit;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class AuditService {

	private final AuditLogRepository audit;

	private final Clock clock;

	AuditService(AuditLogRepository audit, Clock clock) {
		this.audit = audit;
		this.clock = clock;
	}

	/**
	 * Appends one row. MANDATORY: it can only run inside the transaction of the change it describes, so the change
	 * and its audit row commit or roll back together. Calling it without a transaction fails instead of writing alone.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(long ticketId, String action, String oldValue, String newValue, String reason, String actor) {
		Instant at = clock.instant().truncatedTo(ChronoUnit.MICROS);
		audit.saveAndFlush(AuditLog.of(ticketId, action, oldValue, newValue, reason, actor, at));
	}

	public List<AuditEntry> list(long ticketId) {
		return audit.findByTicketIdOrderByAtAscIdAsc(ticketId)
			.stream()
			.map(a -> new AuditEntry(a.getAction(), a.getOldValue(), a.getNewValue(), a.getReason(), a.getActor(),
					a.getAt()))
			.toList();
	}

}
