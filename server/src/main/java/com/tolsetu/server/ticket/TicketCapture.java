package com.tolsetu.server.ticket;

import java.util.UUID;

import org.springframework.data.domain.Persistable;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * Links a capture to a ticket in position 1 or 2. The id is assigned, so Spring Data would treat {@code save} as a
 * merge (a SELECT, then an INSERT); {@link Persistable} makes a new link persist directly.
 */
@Entity
@Table(name = "ticket_capture")
public class TicketCapture implements Persistable<TicketCaptureId> {

	@EmbeddedId
	private TicketCaptureId id;

	@Column(name = "capture_id", nullable = false, updatable = false)
	private UUID captureId;

	@Transient
	private boolean isNew = true;

	protected TicketCapture() {
	}

	static TicketCapture of(long ticketId, short seq, UUID captureId) {
		TicketCapture link = new TicketCapture();
		link.id = new TicketCaptureId(ticketId, seq);
		link.captureId = captureId;
		return link;
	}

	@Override
	public TicketCaptureId getId() {
		return id;
	}

	public UUID getCaptureId() {
		return captureId;
	}

	@Override
	public boolean isNew() {
		return isNew;
	}

	@PostLoad
	@PostPersist
	void markNotNew() {
		this.isNew = false;
	}

}
