package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tolsetu.server.common.SqlErrors;
import com.tolsetu.server.support.ApiTest;

/** The error classifier fed with real PostgreSQL errors, and the constraint names the retry relies on. */
@ApiTest
class PairingErrorsTest extends TicketTestSupport {

	/** These tests insert tickets by hand, without links, on purpose. */
	@Override
	void ticketInvariantsHold() {
	}

	private long insertTicket(String plate, String status) {
		return jdbc.sql("""
				INSERT INTO weighing_ticket (weighbridge_id, vehicle_no, status, opened_at, cancelled_at)
				VALUES (:wb, :plate, :status, now(), CASE WHEN :status = 'CANCELLED' THEN now() END) RETURNING id
				""").param("wb", weighbridgeId).param("plate", plate).param("status", status).query(Long.class).single();
	}

	@Test
	void theConstraintNamesTheRetryRelyOnExist() {
		List<String> names = jdbc.sql("""
				SELECT conname FROM pg_constraint WHERE conrelid = 'ticket_capture'::regclass
				UNION ALL SELECT indexname FROM pg_indexes WHERE tablename = 'weighing_ticket'
				""").query(String.class).list();
		assertThat(names).containsAll(ConfirmService.RETRYABLE_CONSTRAINTS);
	}

	@Test
	void aDuplicateOpenTicketIsClassifiedByStateAndConstraint() {
		insertTicket("MH12AB1234", "OPEN");
		assertThatThrownBy(() -> insertTicket("MH12AB1234", "OPEN")).satisfies(ex -> {
			assertThat(SqlErrors.state(ex)).isEqualTo(SqlErrors.UNIQUE_VIOLATION);
			assertThat(SqlErrors.constraint(ex)).isEqualTo("ux_open_ticket");
			assertThat(ConfirmService.retryable(ex)).isTrue();
		});
	}

	@Test
	void aSecondLinkForTheSameCaptureAndTheSamePositionAreClassified() throws Exception {
		UUID capture = newCapture(12000, T0);
		long one = insertTicket("MH12AB1111", "OPEN");
		long two = insertTicket("MH12AB2222", "OPEN");
		jdbc.sql("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (:t, 1, :c)").param("t", one).param("c", capture).update();
		assertThatThrownBy(() -> jdbc.sql("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (:t, 1, :c)")
			.param("t", two)
			.param("c", capture)
			.update()).satisfies(ex -> {
				assertThat(SqlErrors.constraint(ex)).isEqualTo("ticket_capture_capture_id_key");
				assertThat(ConfirmService.retryable(ex)).isTrue();
			});
		UUID other = newCapture(13000, T0);
		assertThatThrownBy(() -> jdbc.sql("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (:t, 1, :c)")
			.param("t", one)
			.param("c", other)
			.update()).satisfies(ex -> {
				assertThat(SqlErrors.constraint(ex)).isEqualTo("ticket_capture_pkey");
				assertThat(ConfirmService.retryable(ex)).isTrue();
			});
	}

	@Test
	void aTriggerRefusalIsP0001AndIsNotRetried() throws Exception {
		UUID capture = newCapture(12000, T0);
		long cancelled = insertTicket("MH12AB1111", "CANCELLED");
		assertThatThrownBy(() -> jdbc.sql("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (:t, 1, :c)")
			.param("t", cancelled)
			.param("c", capture)
			.update()).satisfies(ex -> {
				assertThat(SqlErrors.state(ex)).isEqualTo(SqlErrors.RAISE_EXCEPTION);
				assertThat(ConfirmService.retryable(ex)).isFalse();
				assertThat(SqlErrors.isConcurrencyFailure(ex)).isFalse();
			});
	}

	@Test
	void nonDatabaseErrorsHaveNoState() {
		assertThat(SqlErrors.state(new IllegalStateException("x"))).isNull();
		assertThat(SqlErrors.constraint(new IllegalStateException("x"))).isNull();
	}

}
