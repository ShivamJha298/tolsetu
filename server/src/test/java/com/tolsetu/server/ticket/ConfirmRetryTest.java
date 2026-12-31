package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MvcResult;

import com.tolsetu.server.common.ApiProblemException;
import com.tolsetu.server.common.RetryPolicy;
import com.tolsetu.server.support.ApiTest;

@ApiTest
class ConfirmRetryTest extends TicketTestSupport {

	/** The ux_open_ticket race, made deterministic: another transaction holds an uncommitted ticket for the plate. */
	@Test
	void aLostUniqueRaceIsRetriedAndSucceeds() throws Exception {
		UUID firstOfTruck = newCapture(12000, T0);
		UUID secondOfTruck = newCapture(27000, "2026-01-01T10:30:00Z");
		ExecutorService pool = Executors.newSingleThreadExecutor();
		long rivalTicket;
		try (Connection rival = openTransaction()) {
			var insert = rival.prepareStatement("""
					INSERT INTO weighing_ticket (weighbridge_id, vehicle_no, status, opened_at)
					VALUES (?, 'MH12AB1234', 'OPEN', '2026-01-01T10:00:00Z') RETURNING id
					""");
			insert.setLong(1, weighbridgeId);
			var rs = insert.executeQuery();
			rs.next();
			rivalTicket = rs.getLong(1);
			var link = rival.prepareStatement("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (?, 1, ?)");
			link.setLong(1, rivalTicket);
			link.setObject(2, firstOfTruck);
			link.executeUpdate();

			// invisible to the confirm until committed, so it tries to insert its own OPEN ticket and must wait for ours
			Future<MvcResult> pending = pool.submit(() -> confirm(secondOfTruck, "MH12AB1234").andReturn());
			assertThat(awaitBlockedStatement()).startsWith("insert into weighing_ticket");
			rival.commit();

			MvcResult result = pending.get();
			assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(201);
		}
		finally {
			pool.shutdownNow();
		}
		getTicket(rivalTicket).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("CLOSED"))
			.andExpect(jsonPath("$.captures.length()").value(2))
			.andExpect(jsonPath("$.netWeightKg").value(15000));
		assertThat(count("weighing_ticket")).isEqualTo(1);
	}

	// ---- the retry policy on its own (no database)

	private static RuntimeException sqlFailure(String state, String message) {
		return new RuntimeException("wrapped", new RuntimeException(new SQLException(message, state)));
	}

	private static final RetryPolicy.Backoff NO_PAUSE = attempt -> {
	};

	private final RetryPolicy policy = new RetryPolicy(ConfirmService.RETRIES, ConfirmService::retryable, NO_PAUSE);

	@Test
	void raceFailuresAreRetriedUntilSomethingSucceeds() {
		RuntimeException[] failures = {
				sqlFailure("23505", "ERROR: duplicate key value violates unique constraint \"ux_open_ticket\""),
				sqlFailure("40P01", "ERROR: deadlock detected"),
				sqlFailure("40001", "ERROR: could not serialize access") };
		AtomicInteger calls = new AtomicInteger();
		String result = policy.run("test", () -> {
			int n = calls.getAndIncrement();
			if (n < failures.length) {
				throw failures[n];
			}
			return "done";
		});
		assertThat(result).isEqualTo("done");
		assertThat(calls).hasValue(4);
	}

	@Test
	void everyPairingConstraintIsRetryable() {
		for (String constraint : new String[] { "ux_open_ticket", "ticket_capture_pkey", "ticket_capture_capture_id_key" }) {
			assertThat(ConfirmService.retryable(sqlFailure("23505", "duplicate key value violates unique constraint \"" + constraint + "\"")))
				.as(constraint).isTrue();
		}
	}

	@Test
	void otherErrorsAreNotRetried() {
		assertThat(ConfirmService.retryable(sqlFailure("23505", "duplicate key value violates unique constraint \"weighbridge_code_key\""))).isFalse();
		assertThat(ConfirmService.retryable(sqlFailure("P0001", "ticket 1 is not OPEN"))).isFalse();
		assertThat(ConfirmService.retryable(sqlFailure("23514", "check constraint violated"))).isFalse();
		assertThat(ConfirmService.retryable(new IllegalStateException("no sql here"))).isFalse();
		AtomicInteger calls = new AtomicInteger();
		assertThatThrownBy(() -> policy.run("test", () -> {
			calls.incrementAndGet();
			throw new ApiProblemException(HttpStatus.NOT_FOUND, "not-found", "x");
		})).isInstanceOf(ApiProblemException.class);
		assertThat(calls).hasValue(1);
	}

	@Test
	void whenTheRetriesRunOutTheAnswerIs409NotAnException() {
		AtomicInteger calls = new AtomicInteger();
		assertThatThrownBy(() -> policy.run("test", () -> {
			calls.incrementAndGet();
			throw sqlFailure("40P01", "ERROR: deadlock detected");
		})).isInstanceOfSatisfying(ApiProblemException.class, ex -> {
			assertThat(ex.status()).isEqualTo(HttpStatus.CONFLICT);
			assertThat(ex.slug()).isEqualTo("concurrent-update");
		});
		assertThat(calls).as("1 attempt + 3 retries").hasValue(4);
	}

	@Test
	void confirmRefusesToRunInsideATransaction() {
		var tx = new org.springframework.transaction.support.TransactionTemplate(
				new org.springframework.jdbc.datasource.DataSourceTransactionManager(dataSource));
		ConfirmService service = new ConfirmService(null, null, NO_PAUSE);
		assertThatThrownBy(() -> tx.executeWithoutResult(
				status -> service.confirm(UUID.randomUUID(), new ConfirmRequest("MH12AB1234"))))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("outside a transaction");
	}

}
