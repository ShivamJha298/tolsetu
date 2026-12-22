package com.tolsetu.server.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;

import com.tolsetu.server.security.ApiKeys;
import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;
import com.tolsetu.server.ticket.TicketSummary;
import com.tolsetu.server.ticket.TicketSummaryRepository;

/** V2: edge keys, the audit index, and the net weight that only a CLOSED ticket shows. */
@ApiTest
class V2MigrationTest extends ApiTestSupport {

	@Autowired
	TransactionTemplate tx;

	@Autowired
	TicketSummaryRepository summaries;

	private UUID capture(int kg) {
		UUID id = UUID.randomUUID();
		jdbc.sql("""
				INSERT INTO weight_capture (event_id, weighbridge_id, weight_kg, captured_at, received_at, payload_hash)
				VALUES (:id, :wb, :kg, now(), now(), :hash)
				""").param("id", id).param("wb", weighbridgeId).param("kg", kg).param("hash", "a".repeat(64)).update();
		return id;
	}

	private void link(long ticket, int seq, UUID capture) {
		jdbc.sql("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (:t, :s, :c)")
			.param("t", ticket)
			.param("s", seq)
			.param("c", capture)
			.update();
	}

	private Integer net(long ticket) {
		// the value may be NULL, which single() refuses, so read it from the list
		return jdbc.sql("SELECT net_weight_kg FROM ticket_summary WHERE id = :id")
			.param("id", ticket)
			.query((rs, row) -> rs.getObject(1, Integer.class))
			.list()
			.getFirst();
	}

	@Test
	void netWeightIsNullUnlessTheTicketIsClosed() {
		long ticket = jdbc.sql("""
				INSERT INTO weighing_ticket (weighbridge_id, vehicle_no, opened_at) VALUES (:wb, 'MH12AB1234', now())
				RETURNING id
				""").param("wb", weighbridgeId).query(Long.class).single();
		UUID first = capture(27000);
		UUID second = capture(12000);
		link(ticket, 1, first);

		// OPEN with one capture
		assertThat(net(ticket)).isNull();

		// CLOSED with two captures: derived from the linked captures, never stored
		tx.executeWithoutResult(status -> {
			link(ticket, 2, second);
			jdbc.sql("UPDATE weighing_ticket SET status = 'CLOSED', closed_at = now() WHERE id = :id")
				.param("id", ticket)
				.update();
		});
		assertThat(net(ticket)).isEqualTo(15000);
		TicketSummary closed = summaries.findById(ticket).orElseThrow();
		assertThat(closed.getFirstWeightKg()).isEqualTo(27000);
		assertThat(closed.getSecondWeightKg()).isEqualTo(12000);
		assertThat(closed.getNetWeightKg()).isEqualTo(15000);

		// CANCELLED (after being closed): no net weight can leak into a billing report, the weights stay visible
		jdbc.sql("UPDATE weighing_ticket SET status = 'CANCELLED', cancelled_at = now() WHERE id = :id")
			.param("id", ticket)
			.update();
		assertThat(net(ticket)).isNull();
		TicketSummary cancelled = summaries.findById(ticket).orElseThrow();
		assertThat(cancelled.getStatus()).isEqualTo("CANCELLED");
		assertThat(cancelled.getClosedAt()).isNotNull();
		assertThat(cancelled.getFirstWeightKg()).isEqualTo(27000);
		assertThat(cancelled.getSecondWeightKg()).isEqualTo(12000);
		assertThat(cancelled.getNetWeightKg()).isNull();
	}

	@Test
	void aCancelledOpenTicketHasNoNetWeightEither() {
		long ticket = jdbc.sql("""
				INSERT INTO weighing_ticket (weighbridge_id, vehicle_no, opened_at) VALUES (:wb, 'MH12AB1234', now())
				RETURNING id
				""").param("wb", weighbridgeId).query(Long.class).single();
		link(ticket, 1, capture(27000));
		jdbc.sql("UPDATE weighing_ticket SET status = 'CANCELLED', cancelled_at = now() WHERE id = :id")
			.param("id", ticket)
			.update();
		assertThat(net(ticket)).isNull();
	}

	@Test
	void edgeApiKeyRowsAreConstrained() {
		String good = ApiKeys.hash("some-key");
		jdbc.sql("INSERT INTO edge_api_key (weighbridge_id, key_hash, label) VALUES (:wb, :h, 'a')")
			.param("wb", weighbridgeId)
			.param("h", good)
			.update();

		// a key hash is 64 lowercase hex characters
		for (String bad : new String[] { "short", good.toUpperCase(), "g".repeat(64), "a".repeat(65) }) {
			assertThatThrownBy(() -> jdbc.sql("INSERT INTO edge_api_key (weighbridge_id, key_hash, label) VALUES (:wb, :h, 'x')")
				.param("wb", weighbridgeId)
				.param("h", bad)
				.update()).isInstanceOf(DataAccessException.class);
		}
		// unique hash
		assertThatThrownBy(() -> jdbc.sql("INSERT INTO edge_api_key (weighbridge_id, key_hash, label) VALUES (:wb, :h, 'dup')")
			.param("wb", weighbridgeId)
			.param("h", good)
			.update()).isInstanceOf(DataAccessException.class);
		// a key needs a real weighbridge and a label
		assertThatThrownBy(() -> jdbc.sql("INSERT INTO edge_api_key (weighbridge_id, key_hash, label) VALUES (999999, :h, 'x')")
			.param("h", ApiKeys.hash("other"))
			.update()).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbc.sql("INSERT INTO edge_api_key (weighbridge_id, key_hash) VALUES (:wb, :h)")
			.param("wb", weighbridgeId)
			.param("h", ApiKeys.hash("other"))
			.update()).isInstanceOf(DataAccessException.class);

		OffsetDateTime revoked = jdbc.sql("SELECT revoked_at FROM edge_api_key WHERE key_hash = :h")
			.param("h", good)
			.query((rs, row) -> rs.getObject(1, OffsetDateTime.class))
			.list()
			.getFirst();
		assertThat(revoked).isNull();
	}

	@Test
	void theAuditIndexAndKeyIndexExist() {
		assertThat(jdbc.sql("SELECT indexname FROM pg_indexes WHERE schemaname = current_schema()")
			.query(String.class)
			.list()).contains("ix_audit_ticket", "ix_edge_api_key_weighbridge");
	}

}
