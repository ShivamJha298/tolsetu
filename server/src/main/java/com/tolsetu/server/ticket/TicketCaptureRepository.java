package com.tolsetu.server.ticket;

import org.springframework.data.jpa.repository.JpaRepository;

public interface TicketCaptureRepository extends JpaRepository<TicketCapture, TicketCaptureId> {
}
