package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.tolsetu.server.support.ApiTest;

/**
 * Proves WHICH statement waits. Dropping a lock does not change the final data (the unique constraints and the retry
 * still make it right), so the tests look at the blocked backend in pg_stat_activity instead.
 */
@ApiTest
class TicketLockTest extends TicketTestSupport {

	private final ExecutorService pool = Executors.newSingleThreadExecutor();

	private Future<MvcResult> inBackground(Callable<MvcResult> call) {
		return pool.submit(call);
	}

	@Test
	void aConfirmWaitsOnTheOpenTicketRowLockBeforeWritingAnything() throws Exception {
		UUID first = newCapture(12000, T0);
		UUID second = newCapture(27000, "2026-01-01T10:30:00Z");
		long ticketId = idOf(confirm(first, "MH12AB1234").andExpect(status().isCreated()));

		try (Connection holder = openTransaction()) {
			holder.createStatement().execute("SELECT id FROM weighing_ticket WHERE id = " + ticketId + " FOR UPDATE");
			Future<MvcResult> pending = inBackground(() -> confirm(second, "MH12AB1234").andReturn());

			String blocked = awaitBlockedStatement();
			assertThat(blocked).startsWith("select").contains("from weighing_ticket").endsWith("for update");
			assertThat(pending.isDone()).isFalse();
			assertThat(count("ticket_capture")).as("nothing written while waiting").isEqualTo(1);

			holder.commit();
			MvcResult result = pending.get();
			assertThat(result.getResponse().getStatus()).isEqualTo(201);
		}
		getTicket(ticketId).andExpect(jsonPath("$.status").value("CLOSED")).andExpect(jsonPath("$.netWeightKg").value(15000));
	}

	@Test
	void aConfirmWaitsOnTheCaptureRowLock() throws Exception {
		UUID capture = newCapture(12000, T0);

		try (Connection holder = openTransaction()) {
			holder.createStatement().execute("SELECT event_id FROM weight_capture WHERE event_id = '" + capture + "' FOR NO KEY UPDATE");
			Future<MvcResult> pending = inBackground(() -> confirm(capture, "MH12AB1234").andReturn());

			String blocked = awaitBlockedStatement();
			assertThat(blocked).startsWith("select").contains("from weight_capture").endsWith("for no key update");
			assertThat(count("weighing_ticket")).isZero();

			holder.commit();
			assertThat(pending.get().getResponse().getStatus()).isEqualTo(201);
		}
	}

}
