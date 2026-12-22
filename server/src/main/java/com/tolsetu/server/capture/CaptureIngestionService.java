package com.tolsetu.server.capture;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tolsetu.server.capture.hash.CaptureFacts;
import com.tolsetu.server.common.ApiProblemException;
import com.tolsetu.server.common.FieldViolation;
import com.tolsetu.server.common.RequestValidationException;

/**
 * Idempotent ingestion by event id. One statement decides the race: {@code INSERT ... ON CONFLICT (event_id)
 * DO NOTHING}. If it inserted a row the capture is new (201). If not, the stored hash is compared with the hash of
 * this request: equal means a repeat (200), different means the same event id with other content (409).
 * There is no check-then-insert, so concurrent sends of one event cannot both win.
 * <p>
 * The transaction stays at READ COMMITTED (the default): the follow-up SELECT must see a row that a concurrent
 * insert committed after this statement started waiting on it. Do not raise the isolation level here.
 */
@Service
public class CaptureIngestionService {

	public enum Outcome {
		CREATED, DUPLICATE
	}

	public record Result(Outcome outcome, UUID eventId, Instant receivedAt) {
	}

	private record Stored(String payloadHash, Instant receivedAt) {
	}

	private static final int ATTEMPTS = 2;

	private final JdbcClient jdbc;

	private final Clock clock;

	CaptureIngestionService(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Transactional
	public Result ingest(long weighbridgeId, CaptureRequest request) {
		CaptureFacts facts = validate(weighbridgeId, request);
		String hash = facts.payloadHash();
		// PostgreSQL keeps microseconds; truncate so the value we return equals the value we store.
		Instant receivedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);

		for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
			int inserted = jdbc.sql("""
					INSERT INTO weight_capture (event_id, weighbridge_id, weight_kg, captured_at, received_at,
					                            plate_detected, plate_confidence, source_frame, payload_hash)
					VALUES (:eventId, :weighbridgeId, :weightKg, :capturedAt, :receivedAt,
					        :plateDetected, :plateConfidence, :sourceFrame, :payloadHash)
					ON CONFLICT (event_id) DO NOTHING
					""")
				.param("eventId", request.eventId())
				.param("weighbridgeId", facts.weighbridgeId())
				.param("weightKg", facts.weightKg())
				.param("capturedAt", utc(facts.capturedAt()))
				.param("receivedAt", utc(receivedAt))
				.param("plateDetected", facts.plateDetected(), java.sql.Types.VARCHAR)
				.param("plateConfidence", facts.plateConfidence(), java.sql.Types.NUMERIC)
				.param("sourceFrame", facts.sourceFrame(), java.sql.Types.VARCHAR)
				.param("payloadHash", hash)
				.update();
			if (inserted == 1) {
				return new Result(Outcome.CREATED, request.eventId(), receivedAt);
			}
			Optional<Stored> stored = jdbc.sql("SELECT payload_hash, received_at FROM weight_capture WHERE event_id = :eventId")
				.param("eventId", request.eventId())
				.query((rs, row) -> new Stored(rs.getString(1), rs.getObject(2, OffsetDateTime.class).toInstant()))
				.optional();
			if (stored.isPresent()) {
				if (stored.get().payloadHash().equals(hash)) {
					return new Result(Outcome.DUPLICATE, request.eventId(), stored.get().receivedAt());
				}
				throw new ApiProblemException(HttpStatus.CONFLICT, "capture-payload-mismatch",
						"A capture with this eventId already exists with different content");
			}
			// The conflicting row vanished between the two statements (its transaction rolled back): insert again.
		}
		throw new ApiProblemException(HttpStatus.CONFLICT, "concurrent-update",
				"The capture could not be stored because of a concurrent update; send it again");
	}

	/** Reports every invalid field of the request at once, as one 422. */
	private static CaptureFacts validate(long weighbridgeId, CaptureRequest request) {
		List<FieldViolation> problems = new ArrayList<>();
		if (request.eventId() == null) {
			problems.add(new FieldViolation("eventId", "is required"));
		}
		CaptureFacts facts = null;
		try {
			facts = CaptureFacts.normalize(weighbridgeId, request.weightKg(), request.capturedAt(),
					request.plateDetected(), request.plateConfidence(), request.sourceFrame());
		}
		catch (RequestValidationException ex) {
			problems.addAll(ex.violations());
		}
		if (!problems.isEmpty()) {
			throw new RequestValidationException(problems);
		}
		return facts;
	}

	private static OffsetDateTime utc(Instant instant) {
		return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

}
