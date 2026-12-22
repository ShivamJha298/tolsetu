package com.tolsetu.server.capture;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WeightCaptureRepository extends JpaRepository<WeightCapture, UUID> {

	String SELECT = """
			select new com.tolsetu.server.capture.CaptureView(c.eventId, c.weighbridgeId, c.weightKg, c.capturedAt,
			       c.receivedAt, c.plateDetected, c.plateConfidence, c.photoKey, k.id.ticketId)
			from WeightCapture c left join TicketCapture k on k.captureId = c.eventId
			""";

	@Query(SELECT + " where c.eventId = :eventId")
	Optional<CaptureView> findViewById(@Param("eventId") UUID eventId);

	@Query(value = SELECT + " order by c.capturedAt desc, c.eventId",
			countQuery = "select count(c) from WeightCapture c")
	Page<CaptureView> findAllViews(Pageable pageable);

	@Query(value = SELECT + " where k.id.ticketId is null order by c.capturedAt desc, c.eventId",
			countQuery = "select count(c) from WeightCapture c left join TicketCapture k on k.captureId = c.eventId"
					+ " where k.id.ticketId is null")
	Page<CaptureView> findUnlinkedViews(Pageable pageable);

	@Query(value = SELECT + " where k.id.ticketId is not null order by c.capturedAt desc, c.eventId",
			countQuery = "select count(c) from WeightCapture c left join TicketCapture k on k.captureId = c.eventId"
					+ " where k.id.ticketId is not null")
	Page<CaptureView> findLinkedViews(Pageable pageable);

}
