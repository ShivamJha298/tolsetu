package com.tolsetu.server.ticket;

import java.io.Serializable;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

@Embeddable
public record TicketCaptureId(@Column(name = "ticket_id") long ticketId, @Column(name = "seq") short seq)
		implements Serializable {
}
