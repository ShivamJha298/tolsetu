package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.tolsetu.server.support.ApiTest;

/** The test clock starts at 2026-01-01T12:00:00Z. */
@ApiTest
class StaleTicketSweepTest extends TicketTestSupport {

	private ResultActions stale(String query) throws Exception {
		return mvc.perform(get("/api/v1/tickets/stale" + query).with(admin()));
	}

	private List<String> stalePlates(String query) throws Exception {
		return JsonPath.read(body(stale(query).andExpect(status().isOk())), "$.items[*].vehicleNo");
	}

	@Test
	void theCutoffIsStrictToTheMillisecond() throws Exception {
		// now - 2h = 10:00:00.000Z: a ticket opened exactly then is not older than 2h; one millisecond earlier is
		confirm(newCapture(12000, "2026-01-01T10:00:00.000Z"), "MH12AB1111");
		confirm(newCapture(12000, "2026-01-01T09:59:59.999Z"), "MH12AB2222");
		confirm(newCapture(12000, "2026-01-01T10:00:00.001Z"), "MH12AB3333");
		assertThat(stalePlates("?olderThan=PT2H")).containsExactly("MH12AB2222");
	}

	@Test
	void onlyOpenTicketsAreReportedOldestFirst() throws Exception {
		confirm(newCapture(12000, "2026-01-01T03:00:00Z"), "MH12AB1111");
		confirm(newCapture(27000, "2026-01-01T03:30:00Z"), "MH12AB1111");
		long cancelled = idOf(confirm(newCapture(12000, "2026-01-01T02:00:00Z"), "MH12AB2222"));
		cancel(cancelled, "x", 0L).andExpect(status().isOk());
		confirm(newCapture(12000, "2026-01-01T05:00:00Z"), "MH12AB3333");
		confirm(newCapture(12000, "2026-01-01T04:00:00Z"), "MH12AB4444");
		assertThat(stalePlates("?olderThan=PT1H")).containsExactly("MH12AB4444", "MH12AB3333");
	}

	@Test
	void theConfiguredDefaultIsTwentyFourHours() throws Exception {
		confirm(newCapture(12000, "2025-12-30T10:00:00Z"), "MH12AB1111");
		confirm(newCapture(12000, "2026-01-01T10:00:00Z"), "MH12AB2222");
		assertThat(stalePlates("")).containsExactly("MH12AB1111");
	}

	@Test
	void theReportChangesNothing() throws Exception {
		confirm(newCapture(12000, "2025-12-30T10:00:00Z"), "MH12AB1111");
		String before = jdbc.sql("SELECT string_agg(id || status || version, ',') FROM weighing_ticket").query(String.class).single();
		stale("?olderThan=PT1H").andExpect(status().isOk());
		assertThat(jdbc.sql("SELECT string_agg(id || status || version, ',') FROM weighing_ticket").query(String.class).single())
			.isEqualTo(before);
		assertThat(count("audit_log")).isZero();
	}

	@Test
	void olderThanIsValidated() throws Exception {
		for (String bad : new String[] { "PT0S", "-PT1H", "P400D", "garbage", "12" }) {
			stale("?olderThan=" + bad).andExpect(status().isUnprocessableContent());
		}
		stale("?olderThan=P365D").andExpect(status().isOk());
		stale("?size=101").andExpect(status().isUnprocessableContent());
	}

}
