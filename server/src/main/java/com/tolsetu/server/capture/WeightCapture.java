package com.tolsetu.server.capture;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * An immutable fact reported by the edge agent. Rows are inserted with a native {@code ON CONFLICT DO NOTHING}
 * statement (see {@link CaptureIngestionService}), never through this entity, and only {@code photoKey}
 * may ever change (the V1 trigger enforces it). Every other column is marked not updatable as well.
 */
@Entity
@Table(name = "weight_capture")
public class WeightCapture {

	@Id
	@Column(name = "event_id", updatable = false)
	private UUID eventId;

	@Column(name = "weighbridge_id", nullable = false, updatable = false)
	private long weighbridgeId;

	@Column(name = "weight_kg", nullable = false, updatable = false)
	private int weightKg;

	@Column(name = "captured_at", nullable = false, updatable = false)
	private Instant capturedAt;

	@Column(name = "received_at", nullable = false, updatable = false)
	private Instant receivedAt;

	@Column(name = "plate_detected", length = 15, updatable = false)
	private String plateDetected;

	@Column(name = "plate_confidence", precision = 4, scale = 3, updatable = false)
	private BigDecimal plateConfidence;

	@Column(name = "source_frame", length = 200, updatable = false)
	private String sourceFrame;

	@Column(name = "photo_key", length = 255)
	private String photoKey;

	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "payload_hash", length = 64, nullable = false, updatable = false)
	private String payloadHash;

	protected WeightCapture() {
	}

	public UUID getEventId() {
		return eventId;
	}

	public long getWeighbridgeId() {
		return weighbridgeId;
	}

	public int getWeightKg() {
		return weightKg;
	}

	public Instant getCapturedAt() {
		return capturedAt;
	}

	public Instant getReceivedAt() {
		return receivedAt;
	}

	public String getPlateDetected() {
		return plateDetected;
	}

	public BigDecimal getPlateConfidence() {
		return plateConfidence;
	}

	public String getSourceFrame() {
		return sourceFrame;
	}

	public String getPhotoKey() {
		return photoKey;
	}

	public String getPayloadHash() {
		return payloadHash;
	}

}
