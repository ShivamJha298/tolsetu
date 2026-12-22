package com.tolsetu.server.capture;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;

@ApiTest
class CaptureQueryTest extends ApiTestSupport {

	private UUID ingest(String capturedAt, String kg) throws Exception {
		UUID id = UUID.randomUUID();
		Map<String, String> body = capture(id);
		body.put("capturedAt", "\"" + capturedAt + "\"");
		body.put("weightKg", kg);
		postCapture(json(body)).andExpect(status().isCreated());
		return id;
	}

	private long linkToNewTicket(UUID capture) {
		long ticket = jdbc.sql("""
				INSERT INTO weighing_ticket (weighbridge_id, vehicle_no, opened_at) VALUES (:wb, 'MH12AB1234', now())
				RETURNING id
				""").param("wb", weighbridgeId).query(Long.class).single();
		jdbc.sql("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (:t, 1, :c)")
			.param("t", ticket)
			.param("c", capture)
			.update();
		return ticket;
	}

	@Test
	void aCaptureCanBeReadById() throws Exception {
		UUID id = ingest("2026-01-01T10:00:00.123Z", "27000");
		getAsOperator("/api/v1/captures/" + id).andExpect(status().isOk())
			.andExpect(jsonPath("$.eventId").value(id.toString()))
			.andExpect(jsonPath("$.weighbridgeId").value(weighbridgeId))
			.andExpect(jsonPath("$.weightKg").value(27000))
			.andExpect(jsonPath("$.capturedAt").value("2026-01-01T10:00:00.123Z"))
			.andExpect(jsonPath("$.plateDetected").value("MH12AB1234"))
			.andExpect(jsonPath("$.plateConfidence").value(0.87))
			.andExpect(jsonPath("$.ticketId").doesNotExist())
			.andExpect(jsonPath("$.payloadHash").doesNotExist())
			.andExpect(jsonPath("$.sourceFrame").doesNotExist());
	}

	@Test
	void anUnknownCaptureIs404() throws Exception {
		getAsOperator("/api/v1/captures/" + UUID.randomUUID()).andExpect(status().isNotFound());
	}

	@Test
	void unlinkedCapturesAreTheOnesWaitingForConfirmation() throws Exception {
		UUID waiting = ingest("2026-01-01T10:00:00Z", "27000");
		UUID confirmed = ingest("2026-01-01T09:00:00Z", "12000");
		long ticket = linkToNewTicket(confirmed);

		getAsOperator("/api/v1/captures?linked=false").andExpect(status().isOk())
			.andExpect(jsonPath("$.totalElements").value(1))
			.andExpect(jsonPath("$.items[0].eventId").value(waiting.toString()));
		getAsOperator("/api/v1/captures?linked=true").andExpect(status().isOk())
			.andExpect(jsonPath("$.totalElements").value(1))
			.andExpect(jsonPath("$.items[0].eventId").value(confirmed.toString()))
			.andExpect(jsonPath("$.items[0].ticketId").value(ticket));
		getAsOperator("/api/v1/captures").andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2));
	}

	@Test
	void listsAreNewestFirstAndPaged() throws Exception {
		UUID oldest = ingest("2026-01-01T08:00:00Z", "1000");
		UUID middle = ingest("2026-01-01T09:00:00Z", "2000");
		UUID newest = ingest("2026-01-01T10:00:00Z", "3000");

		getAsOperator("/api/v1/captures?size=2&page=0").andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.items[0].eventId").value(newest.toString()))
			.andExpect(jsonPath("$.items[1].eventId").value(middle.toString()))
			.andExpect(jsonPath("$.totalElements").value(3))
			.andExpect(jsonPath("$.totalPages").value(2));
		getAsOperator("/api/v1/captures?size=2&page=1").andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].eventId").value(oldest.toString()));
	}

}
