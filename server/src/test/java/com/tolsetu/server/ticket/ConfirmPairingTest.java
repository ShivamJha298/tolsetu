package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import com.tolsetu.server.support.ApiTest;

@ApiTest
class ConfirmPairingTest extends TicketTestSupport {

	private static final String T1 = "2026-01-01T10:30:00Z";

	@Test
	void emptyThenLoadedGivesNetFifteenThousand() throws Exception {
		UUID empty = newCapture(12000, T0);
		UUID loaded = newCapture(27000, T1);
		var first = confirm(empty, "MH12AB1234").andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("OPEN"))
			.andExpect(jsonPath("$.netWeightKg").doesNotExist())
			.andExpect(jsonPath("$.captures.length()").value(1));
		long id = idOf(first);
		confirm(loaded, "MH12AB1234").andExpect(status().isCreated())
			.andExpect(header().string("Location", "/api/v1/tickets/" + id))
			.andExpect(jsonPath("$.id").value(id))
			.andExpect(jsonPath("$.status").value("CLOSED"))
			.andExpect(jsonPath("$.firstWeightKg").value(12000))
			.andExpect(jsonPath("$.secondWeightKg").value(27000))
			.andExpect(jsonPath("$.netWeightKg").value(15000))
			.andExpect(jsonPath("$.openedAt").value(T0))
			.andExpect(jsonPath("$.closedAt").value(T1))
			.andExpect(jsonPath("$.captures.length()").value(2));
	}

	@Test
	void loadedThenEmptyAlsoGivesNetFifteenThousand() throws Exception {
		UUID loaded = newCapture(27000, T0);
		UUID empty = newCapture(12000, T1);
		confirm(loaded, "MH12AB1234").andExpect(status().isCreated());
		confirm(empty, "MH12AB1234").andExpect(status().isCreated())
			.andExpect(jsonPath("$.firstWeightKg").value(27000))
			.andExpect(jsonPath("$.secondWeightKg").value(12000))
			.andExpect(jsonPath("$.netWeightKg").value(15000));
	}

	@Test
	void plateVariantsAreNormalisedOnce() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, T1);
		confirm(a, "mh 12-ab 1234").andExpect(status().isCreated()).andExpect(jsonPath("$.vehicleNo").value("MH12AB1234"));
		confirm(b, "Mh12aB1234").andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CLOSED"));
		assertThat(count("weighing_ticket")).isEqualTo(1);
	}

	@Test
	void badPlatesAreRejectedBeforeAnythingIsWritten() throws Exception {
		UUID a = newCapture(12000, T0);
		for (String plate : new String[] { "ABC", "MH12AB12345678901", "MH12ABß234", "MH12AB1234é", "MH12AB_1234", "" }) {
			confirm(a, plate).andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:validation"))
				.andExpect(jsonPath("$.errors[0].field").value("vehicleNo"));
		}
		mvc.perform(post("/api/v1/captures/" + a + "/confirm").with(operator()).contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnprocessableContent());
		assertThat(count("weighing_ticket")).isZero();
	}

	@Test
	void reConfirmingTheSamePlateIsIdempotent() throws Exception {
		UUID a = newCapture(12000, T0);
		long id = idOf(confirm(a, "MH12AB1234").andExpect(status().isCreated()));
		confirm(a, "mh12 ab1234").andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
		assertThat(count("weighing_ticket")).isEqualTo(1);
		assertThat(count("ticket_capture")).isEqualTo(1);
	}

	@Test
	void reConfirmingAClosedPairIsIdempotentToo() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, T1);
		confirm(a, "MH12AB1234");
		long id = idOf(confirm(b, "MH12AB1234"));
		confirm(b, "MH12AB1234").andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
		confirm(a, "MH12AB1234").andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
		assertThat(count("weighing_ticket")).isEqualTo(1);
	}

	@Test
	void anotherPlateForAConfirmedCaptureIs409() throws Exception {
		UUID a = newCapture(12000, T0);
		confirm(a, "MH12AB1234").andExpect(status().isCreated());
		confirm(a, "MH12AB9999").andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:capture-already-linked"));
		assertThat(count("weighing_ticket")).isEqualTo(1);
	}

	@Test
	void unknownCaptureIs404() throws Exception {
		confirm(UUID.randomUUID(), "MH12AB1234").andExpect(status().isNotFound())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:not-found"));
		assertThat(count("weighing_ticket")).isZero();
	}

	@Test
	void aThirdCaptureStartsANewTicket() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, T1);
		UUID c = newCapture(11000, "2026-01-01T11:00:00Z");
		long first = idOf(confirm(a, "MH12AB1234"));
		confirm(b, "MH12AB1234");
		var third = confirm(c, "MH12AB1234").andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("OPEN"));
		assertThat(idOf(third)).isNotEqualTo(first);
		assertThat(count("weighing_ticket")).isEqualTo(2);
	}

	@Test
	void aCaptureOlderThanTheFirstOneIsOutOfOrder() throws Exception {
		UUID newer = newCapture(27000, T1);
		UUID older = newCapture(12000, T0);
		confirm(newer, "MH12AB1234").andExpect(status().isCreated());
		confirm(older, "MH12AB1234").andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:capture-out-of-order"));
		assertThat(count("ticket_capture")).isEqualTo(1);
		var summary = jdbc.sql("SELECT status FROM weighing_ticket").query(String.class).single();
		assertThat(summary).isEqualTo("OPEN");
	}

	@Test
	void aCaptureWithTheSameTimeAsTheFirstIsAllowed() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, T0);
		confirm(a, "MH12AB1234").andExpect(status().isCreated());
		confirm(b, "MH12AB1234").andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CLOSED"));
	}

	@Test
	void differentPlatesNeverShareATicket() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, T1);
		confirm(a, "MH12AB1234");
		confirm(b, "MH12AB9999").andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("OPEN"));
		assertThat(count("weighing_ticket")).isEqualTo(2);
	}

	@Test
	void anotherWeighbridgeNeverSharesATicketEvenWithTheSamePlate() throws Exception {
		UUID a = newCapture(12000, T0);
		long other = insertWeighbridge("WB2");
		String otherKey = issueKey(other);
		UUID b = UUID.randomUUID();
		var fields = capture(b);
		fields.put("capturedAt", "\"" + T1 + "\"");
		postCapture(otherKey, json(fields)).andExpect(status().isCreated());
		confirm(a, "MH12AB1234").andExpect(status().isCreated());
		confirm(b, "MH12AB1234").andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("OPEN"));
		assertThat(count("weighing_ticket")).isEqualTo(2);
	}

	@Test
	void theEdgeKeyCannotConfirm() throws Exception {
		UUID a = newCapture(12000, T0);
		mvc.perform(post("/api/v1/captures/" + a + "/confirm").header("X-API-Key", edgeKey)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"vehicleNo\":\"MH12AB1234\"}")).andExpect(status().isUnauthorized());
		assertThat(count("weighing_ticket")).isZero();
	}

	@Test
	void aCaptureOfACancelledTicketIsConsumed() throws Exception {
		UUID a = newCapture(12000, T0);
		long id = idOf(confirm(a, "MH12AB1234"));
		cancel(id, "wrong truck", 0L).andExpect(status().isOk());
		for (String plate : new String[] { "MH12AB1234", "MH12AB9999" }) {
			confirm(a, plate).andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:capture-consumed"));
		}
		assertThat(count("weighing_ticket")).isEqualTo(1);
	}

	@Test
	void netWeightComesOnlyFromTheViewAndOnlyForClosedTickets() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, T1);
		confirm(a, "MH12AB1234");
		assertThat(jdbc.sql("SELECT net_weight_kg FROM ticket_summary").query((rs, n) -> rs.getObject(1)).list())
			.containsExactly((Object) null);
		confirm(b, "MH12AB1234");
		assertThat(jdbc.sql("SELECT net_weight_kg FROM ticket_summary").query(Integer.class).single()).isEqualTo(15000);
	}

}
