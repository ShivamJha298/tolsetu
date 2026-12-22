package com.tolsetu.server.ticket;

import java.util.Optional;

import org.springframework.data.repository.Repository;

/** Read-only: the interface offers no save or delete. */
public interface TicketSummaryRepository extends Repository<TicketSummary, Long> {

	Optional<TicketSummary> findById(Long id);

}
