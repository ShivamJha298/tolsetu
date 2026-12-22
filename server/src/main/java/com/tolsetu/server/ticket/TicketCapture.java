package com.tolsetu.server.ticket;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Links a capture to a ticket in position 1 or 2. Mapping only in Phase 2a. */
@Entity
@Table(name = "ticket_capture")
public class TicketCapture {

	@EmbeddedId
	private TicketCaptureId id;

	@Column(name = "capture_id", nullable = false, updatable = false)
	private UUID captureId;

	protected TicketCapture() {
	}

	public TicketCaptureId getId() {
		return id;
	}

	public UUID getCaptureId() {
		return captureId;
	}

}
