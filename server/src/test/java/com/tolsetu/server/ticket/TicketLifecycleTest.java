package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.tolsetu.server.support.ApiTest;

@ApiTest
class TicketLifecycleTest extends TicketTestSupport {

	private static final String T1 = "2026-01-01T10:30:00Z";

	@Autowired
	@org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	private String weightsFingerprint() {
		return jdbc.sql("""
				SELECT coalesce(md5(string_agg(event_id || ':' || weight_kg || ':' || captured_at || ':' || payload_hash, ','
				       ORDER BY event_id)), '') FROM weight_capture""").query(String.class).single();
	}

	private long openTicket(String plate) throws Exception {
		return idOf(confirm(newCapture(12000, T0), plate).andExpect(status().isCreated()));
	}

	private long closedTicket(String plate) throws Exception {
		long id = openTicket(plate);
		confirm(newCapture(27000, T1), plate).andExpect(status().isCreated());
		return id;
	}

	// ---- plate correction

	@Test
	void aCorrectionWritesOneAuditRowWithOldNewReasonAndActor() throws Exception {
		long id = closedTicket("MH12AB1234");
		long version = versionOf(getTicket(id));
		patchVehicle(id, "mh12-ab-4321", "typed wrongly", version).andExpect(status().isOk())
			.andExpect(jsonPath("$.vehicleNo").value("MH12AB4321"))
			.andExpect(jsonPath("$.version").value(version + 1))
			.andExpect(jsonPath("$.audit.length()").value(1))
			.andExpect(jsonPath("$.audit[0].action").value("VEHICLE_CORRECTED"))
			.andExpect(jsonPath("$.audit[0].oldValue").value("MH12AB1234"))
			.andExpect(jsonPath("$.audit[0].newValue").value("MH12AB4321"))
			.andExpect(jsonPath("$.audit[0].reason").value("typed wrongly"))
			.andExpect(jsonPath("$.audit[0].actor").value("operator"));
		assertThat(count("audit_log")).isEqualTo(1);
	}

	@Test
	void aCorrectionNeverTouchesAWeight() throws Exception {
		long id = closedTicket("MH12AB1234");
		String before = weightsFingerprint();
		patchVehicle(id, "MH12AB4321", "fix", versionOf(getTicket(id))).andExpect(status().isOk());
		cancel(id, "cancel it", versionOf(getTicket(id))).andExpect(status().isOk());
		assertThat(weightsFingerprint()).isEqualTo(before);
	}

	@Test
	void theSamePlateIsANoOpWithNoAuditRowAndNoVersionBump() throws Exception {
		long id = openTicket("MH12AB1234");
		long version = versionOf(getTicket(id));
		patchVehicle(id, "mh 12 ab 1234", "no change", version).andExpect(status().isOk())
			.andExpect(jsonPath("$.version").value(version));
		assertThat(count("audit_log")).isZero();
	}

	@Test
	void aCancelledTicketCannotBeCorrected() throws Exception {
		long id = openTicket("MH12AB1234");
		cancel(id, "mistake", versionOf(getTicket(id))).andExpect(status().isOk());
		patchVehicle(id, "MH12AB4321", "too late", versionOf(getTicket(id))).andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:ticket-cancelled"));
		assertThat(count("audit_log")).as("only the cancel row").isEqualTo(1);
		getTicket(id).andExpect(jsonPath("$.vehicleNo").value("MH12AB1234"));
	}

	@Test
	void aPlateWithAnotherOpenTicketIsRefusedForAnOpenTicket() throws Exception {
		openTicket("MH12AB1234");
		long other = openTicket("MH12AB9999");
		patchVehicle(other, "MH12AB1234", "collision", versionOf(getTicket(other))).andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:vehicle-open-ticket-exists"));
		assertThat(count("audit_log")).isZero();
		getTicket(other).andExpect(jsonPath("$.vehicleNo").value("MH12AB9999"));
	}

	@Test
	void aClosedTicketMayTakeAPlateThatHasAnOpenTicket() throws Exception {
		openTicket("MH12AB1234");
		long closed = closedTicket("MH12AB7777");
		patchVehicle(closed, "MH12AB1234", "history fix", versionOf(getTicket(closed))).andExpect(status().isOk());
	}

	@Test
	void aStaleVersionIs409() throws Exception {
		long id = openTicket("MH12AB1234");
		long version = versionOf(getTicket(id));
		patchVehicle(id, "MH12AB4321", "first", version).andExpect(status().isOk());
		patchVehicle(id, "MH12AB5555", "second, stale", version).andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:ticket-version-conflict"));
		assertThat(count("audit_log")).isEqualTo(1);
		getTicket(id).andExpect(jsonPath("$.vehicleNo").value("MH12AB4321"));
	}

	@Test
	void correctionInputIsValidated() throws Exception {
		long id = openTicket("MH12AB1234");
		long v = versionOf(getTicket(id));
		patchVehicle(id, "MH12AB4321", "", v).andExpect(status().isUnprocessableContent());
		patchVehicle(id, "MH12AB4321", "   ", v).andExpect(status().isUnprocessableContent());
		patchVehicle(id, "MH12AB4321", "x".repeat(256), v).andExpect(status().isUnprocessableContent());
		patchVehicle(id, "MH12AB4321", "no version", null).andExpect(status().isUnprocessableContent());
		patchVehicle(id, "bad", "short plate", v).andExpect(status().isUnprocessableContent());
		patchVehicle(id, "MH12AB4321", "x".repeat(255), v).andExpect(status().isOk());
		patchVehicle(424242, "MH12AB4321", "missing", 0L).andExpect(status().isNotFound());
		assertThat(count("audit_log")).isEqualTo(1);
	}

	@Test
	void anAuditFailureRollsTheTicketUpdateBack() throws Exception {
		long id = openTicket("MH12AB1234");
		long version = versionOf(getTicket(id));
		jdbc.sql("""
				CREATE FUNCTION test_audit_fail() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN RAISE EXCEPTION 'audit insert refused for the test'; END $$""").update();
		jdbc.sql("CREATE TRIGGER trg_test_audit_fail BEFORE INSERT ON audit_log FOR EACH ROW EXECUTE FUNCTION test_audit_fail()").update();
		try {
			patchVehicle(id, "MH12AB4321", "will fail", version).andExpect(status().is4xxClientError());
			cancel(id, "will fail too", version).andExpect(status().is4xxClientError());
		}
		finally {
			jdbc.sql("DROP TRIGGER trg_test_audit_fail ON audit_log").update();
			jdbc.sql("DROP FUNCTION test_audit_fail()").update();
		}
		assertThat(jdbc.sql("SELECT vehicle_no || '/' || status || '/' || version FROM weighing_ticket")
			.query(String.class)
			.single()).isEqualTo("MH12AB1234/OPEN/" + version);
		assertThat(count("audit_log")).isZero();
	}

	@Autowired
	private com.tolsetu.server.audit.AuditService auditService;

	@Test
	void anAuditRowCannotBeWrittenOutsideTheTransactionOfItsChange() throws Exception {
		long id = openTicket("MH12AB1234");
		org.assertj.core.api.Assertions
			.assertThatThrownBy(() -> auditService.record(id, "VEHICLE_CORRECTED", "A", "B", "reason", "operator"))
			.isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
		assertThat(count("audit_log")).isZero();
	}

	// ---- cancel

	@Test
	void cancellingAClosedTicketKeepsClosedAtAndWritesAudit() throws Exception {
		long id = closedTicket("MH12AB1234");
		cancel(id, "billing error", versionOf(getTicket(id))).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CANCELLED"))
			.andExpect(jsonPath("$.closedAt").value(T1))
			.andExpect(jsonPath("$.cancelledAt").exists())
			.andExpect(jsonPath("$.netWeightKg").doesNotExist())
			.andExpect(jsonPath("$.audit[0].action").value("CANCELLED"))
			.andExpect(jsonPath("$.audit[0].oldValue").value("CLOSED"))
			.andExpect(jsonPath("$.audit[0].newValue").value("CANCELLED"))
			.andExpect(jsonPath("$.audit[0].actor").value("admin"));
	}

	@Test
	void aSecondCancelIs409AndWritesNoAuditRow() throws Exception {
		long id = openTicket("MH12AB1234");
		cancel(id, "first", versionOf(getTicket(id))).andExpect(status().isOk());
		cancel(id, "second", versionOf(getTicket(id))).andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:ticket-already-cancelled"));
		assertThat(count("audit_log")).isEqualTo(1);
	}

	@Test
	void cancelInputIsValidated() throws Exception {
		long id = openTicket("MH12AB1234");
		long v = versionOf(getTicket(id));
		cancel(id, "", v).andExpect(status().isUnprocessableContent());
		cancel(id, "no version", null).andExpect(status().isUnprocessableContent());
		cancel(id, "x".repeat(256), v).andExpect(status().isUnprocessableContent());
		cancel(id, "wrong version", v + 5).andExpect(status().isConflict());
		cancel(999999, "missing", 0L).andExpect(status().isNotFound());
		assertThat(count("audit_log")).isZero();
		getTicket(id).andExpect(jsonPath("$.status").value("OPEN"));
	}

	@Test
	void anOperatorCannotCancel() throws Exception {
		long id = openTicket("MH12AB1234");
		mvc.perform(post("/api/v1/tickets/" + id + "/cancel").with(operator())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"x\",\"version\":0}")).andExpect(status().isForbidden());
		getTicket(id).andExpect(jsonPath("$.status").value("OPEN"));
	}

	// ---- weights stay untouched

	@Test
	void noEndpointOffersToEditAWeight() throws Exception {
		List<String> mappings = handlerMapping.getHandlerMethods()
			.keySet()
			.stream()
			.map(Object::toString)
			.filter(m -> m.contains("/api/v1/"))
			.toList();
		assertThat(mappings).isNotEmpty();
		assertThat(mappings).noneMatch(m -> m.toLowerCase().contains("weight"));
		assertThat(mappings).noneMatch(m -> (m.contains("PUT") || m.contains("DELETE")) && m.contains("/api/v1/"));

		long id = closedTicket("MH12AB1234");
		String before = weightsFingerprint();
		// weight fields in a correction or cancel body are not part of the request and change nothing
		mvc.perform(patch("/api/v1/tickets/" + id + "/vehicle").with(operator())
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"vehicleNo\":\"MH12AB4321\",\"reason\":\"x\",\"version\":" + versionOf(getTicket(id))
					+ ",\"weightKg\":1,\"firstWeightKg\":1}"));
		mvc.perform(put("/api/v1/tickets/" + id).with(admin()).contentType(MediaType.APPLICATION_JSON).content("{\"weightKg\":1}"))
			.andExpect(status().is4xxClientError());
		assertThat(weightsFingerprint()).isEqualTo(before);
	}

}
