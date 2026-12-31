package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.tolsetu.server.common.SqlErrors;
import com.tolsetu.server.support.ApiTest;

@ApiTest
class CancelVersusLinkRaceTest extends TicketTestSupport {

	private final ExecutorService pool = Executors.newFixedThreadPool(4);

	/** The cancel commits first: the confirm re-checks the row after waiting and opens a NEW ticket. */
	@Test
	void aCancelThatCommitsFirstMakesTheNextConfirmOpenANewTicket() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, "2026-01-01T10:30:00Z");
		long old = idOf(confirm(a, "MH12AB1234"));

		long fresh;
		try (Connection admin = openTransaction()) {
			admin.createStatement().execute("""
					UPDATE weighing_ticket SET status = 'CANCELLED', cancelled_at = now(), version = version + 1
					WHERE id = %d""".formatted(old));
			Future<MvcResult> pending = pool.submit(() -> confirm(b, "MH12AB1234").andReturn());
			assertThat(awaitBlockedStatement()).contains("from weighing_ticket").endsWith("for update");
			admin.commit();
			MvcResult result = pending.get();
			assertThat(result.getResponse().getStatus()).isEqualTo(201);
			fresh = ((Number) com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.id")).longValue();
		}
		assertThat(fresh).isNotEqualTo(old);
		getTicket(old).andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.captures.length()").value(1));
		getTicket(fresh).andExpect(jsonPath("$.status").value("OPEN")).andExpect(jsonPath("$.captures.length()").value(1));
	}

	/** The link commits first: a cancel that still carries the old version matches no row. */
	@Test
	void aCancelWithTheVersionSeenBeforeALinkIs409() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, "2026-01-01T10:30:00Z");
		var created = confirm(a, "MH12AB1234");
		long id = idOf(created);
		long seen = versionOf(created);
		confirm(b, "MH12AB1234").andExpect(status().isCreated());
		cancel(id, "too late", seen).andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:ticket-version-conflict"));
		getTicket(id).andExpect(jsonPath("$.status").value("CLOSED")).andExpect(jsonPath("$.audit.length()").value(0));
	}

	/** In flight: the cancel's UPDATE waits on a lock, the lock holder bumps the version, the cancel matches 0 rows. */
	@Test
	void aCancelWaitingOnALockLosesWhenTheVersionMovesOn() throws Exception {
		UUID a = newCapture(12000, T0);
		var created = confirm(a, "MH12AB1234");
		long id = idOf(created);
		long seen = versionOf(created);

		try (Connection other = openTransaction()) {
			other.createStatement().execute("SELECT id FROM weighing_ticket WHERE id = " + id + " FOR UPDATE");
			Future<MvcResult> pending = pool.submit(() -> cancel(id, "racing", seen).andReturn());
			assertThat(awaitBlockedStatement()).startsWith("update weighing_ticket");
			other.createStatement().execute("UPDATE weighing_ticket SET version = version + 1 WHERE id = " + id);
			other.commit();
			MvcResult result = pending.get();
			assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(409);
			assertThat(result.getResponse().getContentAsString()).contains("ticket-version-conflict");
		}
		getTicket(id).andExpect(jsonPath("$.status").value("OPEN"));
		assertThat(count("audit_log")).isZero();
	}

	/** The backstop behind the row lock: the guard trigger refuses a link on a ticket that is not OPEN. */
	@Test
	void theGuardTriggerRefusesALinkOnACancelledTicket() throws Exception {
		UUID a = newCapture(12000, T0);
		UUID b = newCapture(27000, "2026-01-01T10:30:00Z");
		long id = idOf(confirm(a, "MH12AB1234"));
		jdbc.sql("UPDATE weighing_ticket SET status = 'CANCELLED', cancelled_at = now() WHERE id = :id").param("id", id).update();
		assertThatThrownBy(() -> jdbc.sql("INSERT INTO ticket_capture (ticket_id, seq, capture_id) VALUES (:t, 2, :c)")
			.param("t", id)
			.param("c", b)
			.update()).satisfies(ex -> {
				assertThat(SqlErrors.state(ex)).isEqualTo(SqlErrors.RAISE_EXCEPTION);
				assertThat(ex.getMessage()).contains("is not OPEN");
			});
	}

	/** Random interleavings of confirm, correction and cancel: never a 500, never a broken invariant. */
	@Test
	void aSeededRandomMixOfConfirmCorrectAndCancelKeepsTheInvariants() throws Exception {
		long seed = System.nanoTime();
		Random random = new Random(seed);
		for (int round = 0; round < 8; round++) {
			String plate = "MH12MN" + (1000 + round);
			UUID a = newCapture(12000, T0);
			UUID b = newCapture(27000, T0);
			UUID c = newCapture(11000, T0);
			long ticket = idOf(confirm(a, plate));
			long version = versionOf(getTicket(ticket));
			List<Callable<MvcResult>> calls = new ArrayList<>();
			calls.add(() -> confirm(b, plate).andReturn());
			calls.add(() -> confirm(c, plate).andReturn());
			if (random.nextBoolean()) {
				calls.add(() -> cancel(ticket, "random", version).andReturn());
			}
			if (random.nextBoolean()) {
				calls.add(() -> patchVehicle(ticket, "MH12OP" + (1000 + random.nextInt(2)), "random fix", version).andReturn());
			}
			CyclicBarrier barrier = new CyclicBarrier(calls.size());
			List<Future<MvcResult>> futures = new ArrayList<>();
			for (Callable<MvcResult> call : calls) {
				futures.add(pool.submit(() -> {
					barrier.await();
					return call.call();
				}));
			}
			for (Future<MvcResult> f : futures) {
				MvcResult r = f.get();
				assertThat(r.getResponse().getStatus()).as("seed %d round %d: %s", seed, round, r.getResponse().getContentAsString())
					.isIn(200, 201, 409);
			}
			ticketInvariantsHold();
		}
	}

}
