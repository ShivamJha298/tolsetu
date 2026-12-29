package com.tolsetu.server.audit;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Append-only (a DB trigger rejects update and delete). Rows are written only through AuditService. */
@Entity
@Table(name = "audit_log")
public class AuditLog {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "ticket_id", nullable = false, updatable = false)
	private long ticketId;

	@Column(nullable = false, length = 30, updatable = false)
	private String action;

	@Column(name = "old_value", length = 100, updatable = false)
	private String oldValue;

	@Column(name = "new_value", length = 100, updatable = false)
	private String newValue;

	@Column(nullable = false, length = 255, updatable = false)
	private String reason;

	@Column(nullable = false, length = 100, updatable = false)
	private String actor;

	@Column(name = "at", nullable = false, updatable = false)
	private Instant at;

	protected AuditLog() {
	}

	static AuditLog of(long ticketId, String action, String oldValue, String newValue, String reason, String actor,
			Instant at) {
		AuditLog row = new AuditLog();
		row.ticketId = ticketId;
		row.action = action;
		row.oldValue = oldValue;
		row.newValue = newValue;
		row.reason = reason;
		row.actor = actor;
		row.at = at;
		return row;
	}

	public Long getId() {
		return id;
	}

	public long getTicketId() {
		return ticketId;
	}

	public String getAction() {
		return action;
	}

	public String getOldValue() {
		return oldValue;
	}

	public String getNewValue() {
		return newValue;
	}

	public String getReason() {
		return reason;
	}

	public String getActor() {
		return actor;
	}

	public Instant getAt() {
		return at;
	}

}
