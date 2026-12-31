package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

import com.jayway.jsonpath.JsonPath;
import com.tolsetu.server.support.ApiTest;

@ApiTest
class TicketQueryTest extends TicketTestSupport {

	private ResultActions list(String query) throws Exception {
		return mvc.perform(get("/api/v1/tickets" + query).with(operator()));
	}

	private List<String> plates(String query) throws Exception {
		return JsonPath.read(body(list(query).andExpect(status().isOk())), "$.items[*].vehicleNo");
	}

	@Test
	void theDateRangeIsReadInIndianTime() throws Exception {
		// 18:29:59Z is 23:59:59 on 1 Jan in India; 18:30:00Z is 00:00:00 on 2 Jan
		confirm(newCapture(12000, "2026-01-01T18:29:59Z"), "MH12AB1111").andExpect(status().isCreated());
		confirm(newCapture(12000, "2026-01-01T18:30:00Z"), "MH12AB2222").andExpect(status().isCreated());
		assertThat(plates("?from=2026-01-01&to=2026-01-01")).containsExactly("MH12AB1111");
		assertThat(plates("?from=2026-01-02&to=2026-01-02")).containsExactly("MH12AB2222");
		assertThat(plates("?from=2026-01-01&to=2026-01-02")).containsExactlyInAnyOrder("MH12AB1111", "MH12AB2222");
		assertThat(plates("?from=2026-01-03")).isEmpty();
		assertThat(plates("?to=2025-12-31")).isEmpty();
		list("?from=2026-01-02&to=2026-01-01").andExpect(status().isUnprocessableContent());
		list("?from=not-a-date").andExpect(status().isBadRequest());
	}

	@Test
	void filtersByStatusAndVehicleAndOnlyClosedTicketsHaveANetWeight() throws Exception {
		confirm(newCapture(12000, T0), "MH12AB1111");
		confirm(newCapture(27000, "2026-01-01T10:30:00Z"), "MH12AB1111");
		confirm(newCapture(12000, T0), "MH12AB2222");
		long cancelled = idOf(confirm(newCapture(12000, T0), "MH12AB3333"));
		cancel(cancelled, "oops", 0L).andExpect(status().isOk());

		assertThat(plates("?status=CLOSED")).containsExactly("MH12AB1111");
		assertThat(plates("?status=OPEN")).containsExactly("MH12AB2222");
		assertThat(plates("?status=CANCELLED")).containsExactly("MH12AB3333");
		assertThat(plates("?vehicle=mh12-ab 1111")).containsExactly("MH12AB1111");
		assertThat(plates("?vehicle=MH12AB1111&status=OPEN")).isEmpty();
		list("?vehicle=!!").andExpect(status().isUnprocessableContent());
		list("?status=BOGUS").andExpect(status().isBadRequest());

		String all = body(list("?size=100"));
		List<java.util.Map<String, Object>> items = JsonPath.read(all, "$.items");
		assertThat(items).hasSize(3);
		for (var item : items) {
			if ("CLOSED".equals(item.get("status"))) {
				assertThat(item.get("netWeightKg")).isEqualTo(15000);
			}
			else {
				assertThat(item.get("netWeightKg")).as("net weight of a " + item.get("status") + " ticket").isNull();
			}
		}
	}

	@Test
	void sortsOnlyByTheWhitelistAndPagesAreCapped() throws Exception {
		confirm(newCapture(12000, "2026-01-01T10:00:00Z"), "MH12AB1111");
		confirm(newCapture(12000, "2026-01-01T11:00:00Z"), "MH12AB2222");
		confirm(newCapture(12000, "2026-01-01T12:00:00Z"), "MH12AB3333");
		assertThat(plates("")).as("default: newest first").containsExactly("MH12AB3333", "MH12AB2222", "MH12AB1111");
		assertThat(plates("?sort=openedAt,asc")).containsExactly("MH12AB1111", "MH12AB2222", "MH12AB3333");
		assertThat(plates("?sort=vehicleNo,desc")).containsExactly("MH12AB3333", "MH12AB2222", "MH12AB1111");
		list("?sort=password").andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors[0].field").value("sort"));
		list("?sort=openedAt,sideways").andExpect(status().isUnprocessableContent());
		list("?size=101").andExpect(status().isUnprocessableContent());
		list("?size=0").andExpect(status().isUnprocessableContent());
		list("?page=-1").andExpect(status().isUnprocessableContent());
		list("?size=2&page=1").andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.totalElements").value(3))
			.andExpect(jsonPath("$.totalPages").value(2));
	}

	@Test
	void theDetailShowsCapturesInOrderAndAuditRowsOldestFirst() throws Exception {
		confirm(newCapture(12000, T0), "MH12AB1111");
		long id = idOf(confirm(newCapture(27000, "2026-01-01T10:30:00Z"), "MH12AB1111"));
		patchVehicle(id, "MH12AB4444", "first fix", versionOf(getTicket(id))).andExpect(status().isOk());
		clock.advance(java.time.Duration.ofMinutes(5));
		patchVehicle(id, "MH12AB5555", "second fix", versionOf(getTicket(id))).andExpect(status().isOk());
		getTicket(id).andExpect(status().isOk())
			.andExpect(jsonPath("$.captures[0].seq").value(1))
			.andExpect(jsonPath("$.captures[0].weightKg").value(12000))
			.andExpect(jsonPath("$.captures[1].seq").value(2))
			.andExpect(jsonPath("$.captures[1].weightKg").value(27000))
			.andExpect(jsonPath("$.audit[0].reason").value("first fix"))
			.andExpect(jsonPath("$.audit[1].reason").value("second fix"))
			.andExpect(jsonPath("$.version").value(3));
		getTicket(987654).andExpect(status().isNotFound());
	}

}
