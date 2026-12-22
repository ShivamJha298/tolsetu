package com.tolsetu.server.ticket;

import java.time.Instant;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Read-only mapping of the {@code ticket_summary} view. The net weight is derived in the database
 * (never stored) and, from V2, is NULL unless the ticket is CLOSED.
 */
@Entity
@Immutable
@Table(name = "ticket_summary")
public class TicketSummary {

	@Id
	private Long id;

	@Column(name = "weighbridge_id")
	private Long weighbridgeId;

	@Column(name = "vehicle_no")
	private String vehicleNo;

	private String status;

	@Column(name = "opened_at")
	private Instant openedAt;

	@Column(name = "closed_at")
	private Instant closedAt;

	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@Column(name = "first_weight_kg")
	private Integer firstWeightKg;

	@Column(name = "second_weight_kg")
	private Integer secondWeightKg;

	@Column(name = "net_weight_kg")
	private Integer netWeightKg;

	protected TicketSummary() {
	}

	public Long getId() {
		return id;
	}

	public Long getWeighbridgeId() {
		return weighbridgeId;
	}

	public String getVehicleNo() {
		return vehicleNo;
	}

	public String getStatus() {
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

	public Integer getFirstWeightKg() {
		return firstWeightKg;
	}

	public Integer getSecondWeightKg() {
		return secondWeightKg;
	}

	public Integer getNetWeightKg() {
		return netWeightKg;
	}

}
