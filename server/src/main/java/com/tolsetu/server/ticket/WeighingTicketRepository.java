package com.tolsetu.server.ticket;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WeighingTicketRepository extends JpaRepository<WeighingTicket, Long> {

	/**
	 * The weighbridge's OPEN ticket for a plate, locked for the rest of the transaction. Native SQL on purpose: the
	 * lock clause is exactly {@code FOR UPDATE}. Under READ COMMITTED, a caller that had to wait for another
	 * transaction re-checks the row afterwards, so a ticket closed or cancelled meanwhile is no longer returned.
	 */
	@Query(value = """
			SELECT * FROM weighing_ticket
			WHERE weighbridge_id = :weighbridgeId AND vehicle_no = :vehicleNo AND status = 'OPEN'
			FOR UPDATE
			""", nativeQuery = true)
	Optional<WeighingTicket> lockOpen(@Param("weighbridgeId") long weighbridgeId, @Param("vehicleNo") String vehicleNo);

	boolean existsByWeighbridgeIdAndVehicleNoAndStatus(long weighbridgeId, String vehicleNo, TicketStatus status);

}
