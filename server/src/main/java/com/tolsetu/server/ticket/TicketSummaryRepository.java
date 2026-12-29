package com.tolsetu.server.ticket;

import java.time.Instant;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Read-only: the interface offers no save or delete. */
public interface TicketSummaryRepository extends Repository<TicketSummary, Long> {

	Optional<TicketSummary> findById(Long id);

	@Query("""
			select t from TicketSummary t
			where t.openedAt >= :from and t.openedAt < :to
			  and (:status is null or t.status = :status)
			  and (:vehicle is null or t.vehicleNo = :vehicle)
			""")
	Page<TicketSummary> search(@Param("from") Instant from, @Param("to") Instant to, @Param("status") String status,
			@Param("vehicle") String vehicle, Pageable pageable);

	/** OPEN tickets opened strictly before the cutoff (served by ix_open_ticket_age). */
	@Query("select t from TicketSummary t where t.status = 'OPEN' and t.openedAt < :cutoff")
	Page<TicketSummary> findStale(@Param("cutoff") Instant cutoff, Pageable pageable);

}
