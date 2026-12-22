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

/** Mapping only in Phase 2a; the lifecycle (open, close, cancel, correct plate) arrives in 2b. */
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
