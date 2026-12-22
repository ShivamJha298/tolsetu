package com.tolsetu.server.audit;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

	List<AuditLog> findByTicketIdOrderByAtAscIdAsc(long ticketId);

}
