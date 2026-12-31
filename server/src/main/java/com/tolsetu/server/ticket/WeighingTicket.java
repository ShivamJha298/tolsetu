package com.tolsetu.server.ticket;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A weighing ticket. State changes go through the methods below only; the weights are never here (a ticket points
 * at immutable captures and its net weight is derived by the ticket_summary view).
 */
@Entity
@Table(name = "weighing_ticket")
public class WeighingTicket {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "weighbridge_id", nullable = false, updatable = false)
	private long weighbridgeId;

	@Column(name = "vehicle_no", nullable = false, length = 15)
	private String vehicleNo;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private TicketStatus status;

	@Column(name = "opened_at", nullable = false)
	private Instant openedAt;

	@Column(name = "closed_at")
	private Instant closedAt;

	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@Version
	@Column(nullable = false)
	private long version;

	protected WeighingTicket() {
	}

	static WeighingTicket open(long weighbridgeId, String vehicleNo, Instant openedAt) {
		WeighingTicket ticket = new WeighingTicket();
		ticket.weighbridgeId = weighbridgeId;
		ticket.vehicleNo = vehicleNo;
		ticket.status = TicketStatus.OPEN;
		ticket.openedAt = openedAt;
		return ticket;
	}

	/** OPEN to CLOSED; the caller has already linked the second capture. */
	void close(Instant closedAt) {
		requireStatus(TicketStatus.OPEN);
		this.status = TicketStatus.CLOSED;
		this.closedAt = closedAt;
	}

	/** OPEN or CLOSED to CANCELLED; a closed ticket keeps its closed_at. */
	void cancel(Instant at) {
		if (status == TicketStatus.CANCELLED) {
			throw new IllegalStateException("ticket is already cancelled");
		}
		this.status = TicketStatus.CANCELLED;
		this.cancelledAt = at;
	}

	void correctVehicle(String normalisedVehicleNo) {
		if (status == TicketStatus.CANCELLED) {
			throw new IllegalStateException("the vehicle of a cancelled ticket cannot change");
		}
		this.vehicleNo = normalisedVehicleNo;
	}

	private void requireStatus(TicketStatus expected) {
		if (status != expected) {
			throw new IllegalStateException("ticket is " + status + ", expected " + expected);
		}
	}

	public Long getId() {
		return id;
	}

	public long getWeighbridgeId() {
		return weighbridgeId;
	}

	public String getVehicleNo() {
		return vehicleNo;
	}

	public TicketStatus getStatus() {
		return status;
	}

	public Instant getOpenedAt() {
		return openedAt;
	}

	public Instant getClosedAt() {
		return closedAt;
	}

	public Instant getCancelledAt() {
		return cancelledAt;
	}

	public long getVersion() {
		return version;
	}

}
