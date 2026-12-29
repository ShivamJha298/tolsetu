package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;

/** Helpers for the ticket tests, and the SQL invariants every one of them must leave intact. */
abstract class TicketTestSupport extends ApiTestSupport {

	static final String T0 = "2026-01-01T10:00:00Z";

	@Autowired
	protected DataSource dataSource;

	/** Posts a capture through the edge endpoint and returns its event id. */
	protected UUID newCapture(int weightKg, String capturedAt) throws Exception {
		UUID id = UUID.randomUUID();
		Map<String, String> fields = capture(id);
		fields.put("weightKg", String.valueOf(weightKg));
		fields.put("capturedAt", "\"" + capturedAt + "\"");
		postCapture(json(fields)).andExpect(status().isCreated());
		return id;
	}

	protected ResultActions confirm(UUID eventId, String vehicleNo) throws Exception {
		return mvc.perform(post("/api/v1/captures/" + eventId + "/confirm").with(operator())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"vehicleNo\":\"" + vehicleNo + "\"}"));
	}

	protected ResultActions patchVehicle(long ticketId, String vehicleNo, String reason, Long version) throws Exception {
		String body = "{\"vehicleNo\":\"" + vehicleNo + "\",\"reason\":\"" + reason + "\""
				+ (version == null ? "" : ",\"version\":" + version) + "}";
		return mvc.perform(patch("/api/v1/tickets/" + ticketId + "/vehicle").with(operator())
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	protected ResultActions cancel(long ticketId, String reason, Long version) throws Exception {
		String body = "{\"reason\":\"" + reason + "\"" + (version == null ? "" : ",\"version\":" + version) + "}";
		return mvc.perform(post("/api/v1/tickets/" + ticketId + "/cancel").with(admin())
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	protected ResultActions getTicket(long ticketId) throws Exception {
		return mvc.perform(get("/api/v1/tickets/" + ticketId).with(operator()));
	}

	protected static org.springframework.test.web.servlet.request.RequestPostProcessor operator() {
		return httpBasic("operator", ApiTest.OPERATOR_PASSWORD);
	}

	protected static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
		return httpBasic("admin", ApiTest.ADMIN_PASSWORD);
	}

	protected static long idOf(ResultActions result) throws Exception {
		return ((Number) JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
	}

	protected static long versionOf(ResultActions result) throws Exception {
		return ((Number) JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.version")).longValue();
	}

	protected static String body(ResultActions result) throws Exception {
		return result.andReturn().getResponse().getContentAsString();
	}

	protected Connection openTransaction() throws Exception {
		Connection connection = dataSource.getConnection();
		connection.setAutoCommit(false);
		return connection;
	}

	/**
	 * Waits until some backend is blocked on a lock and returns its (lower-cased, single-spaced) statement text.
	 * This is how the lock tests prove WHICH statement waits, instead of guessing from timing.
	 */
	protected String awaitBlockedStatement() throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
		while (System.nanoTime() < deadline) {
			List<String> blocked = jdbc.sql("""
					SELECT query FROM pg_stat_activity
					WHERE datname = current_database() AND wait_event_type = 'Lock' AND pid <> pg_backend_pid()
					""").query(String.class).list();
			if (!blocked.isEmpty()) {
				return blocked.get(0).toLowerCase().replaceAll("\\s+", " ").trim();
			}
			Thread.sleep(20);
		}
		throw new AssertionError("no statement became blocked on a lock within 15 seconds");
	}

	@AfterEach
	void ticketInvariantsHold() {
		assertThat(violations("""
				SELECT t.id FROM weighing_ticket t
				WHERE t.status = 'CLOSED' AND (SELECT count(*) FROM ticket_capture k WHERE k.ticket_id = t.id) <> 2
				"""))
			.as("CLOSED tickets with other than 2 links")
			.isEmpty();
		assertThat(violations("""
				SELECT t.id FROM weighing_ticket t
				WHERE t.status = 'OPEN' AND (SELECT count(*) FROM ticket_capture k WHERE k.ticket_id = t.id) <> 1
				"""))
			.as("OPEN tickets with other than 1 link")
			.isEmpty();
		assertThat(violations("SELECT capture_id FROM ticket_capture GROUP BY capture_id HAVING count(*) > 1"))
			.as("captures linked more than once")
			.isEmpty();
		assertThat(violations("""
				SELECT weighbridge_id FROM weighing_ticket WHERE status = 'OPEN'
				GROUP BY weighbridge_id, vehicle_no HAVING count(*) > 1
				"""))
			.as("more than one OPEN ticket for a plate")
			.isEmpty();
		assertThat(violations("""
				SELECT t.id FROM weighing_ticket t
				JOIN ticket_capture k ON k.ticket_id = t.id AND k.seq = 1
				JOIN weight_capture c ON c.event_id = k.capture_id
				WHERE t.opened_at <> c.captured_at
				"""))
			.as("opened_at is not the first capture's captured_at")
			.isEmpty();
		assertThat(violations("""
				SELECT t.id FROM weighing_ticket t
				JOIN ticket_capture k ON k.ticket_id = t.id AND k.seq = 2
				JOIN weight_capture c ON c.event_id = k.capture_id
				WHERE t.closed_at IS DISTINCT FROM c.captured_at
				"""))
			.as("closed_at is not the second capture's captured_at")
			.isEmpty();
		assertThat(violations("""
				SELECT t.id FROM weighing_ticket t
				JOIN ticket_capture k1 ON k1.ticket_id = t.id AND k1.seq = 1
				JOIN weight_capture c1 ON c1.event_id = k1.capture_id
				JOIN ticket_capture k2 ON k2.ticket_id = t.id AND k2.seq = 2
				JOIN weight_capture c2 ON c2.event_id = k2.capture_id
				WHERE c1.captured_at > c2.captured_at
				"""))
			.as("second capture older than the first")
			.isEmpty();
		assertThat(violations("""
				SELECT id FROM weighing_ticket WHERE status <> 'CLOSED' AND closed_at IS NOT NULL AND status <> 'CANCELLED'
				"""))
			.as("closed_at on a ticket that is neither CLOSED nor CANCELLED")
			.isEmpty();
	}

	private List<Object> violations(String sql) {
		return jdbc.sql(sql).query((rs, n) -> rs.getObject(1)).list();
	}

}
