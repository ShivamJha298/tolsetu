package com.tolsetu.server.ticket;

import static org.assertj.core.api.Assertions.assertThat;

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

import com.tolsetu.server.support.ApiTest;

/** Real threads against a real PostgreSQL. All captures of one scenario share one time, so no race is "out of order". */
@ApiTest
class ConcurrentConfirmTest extends TicketTestSupport {

	private static final int ROUNDS = 6;

	/** Runs the calls at the same moment and returns their HTTP statuses (and bodies) in the order given. */
	private List<MvcResult> race(List<Callable<MvcResult>> calls) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(calls.size());
		try {
			CyclicBarrier barrier = new CyclicBarrier(calls.size());
			List<Future<MvcResult>> futures = new ArrayList<>();
			for (Callable<MvcResult> call : calls) {
				futures.add(pool.submit(() -> {
					barrier.await();
					return call.call();
				}));
			}
			List<MvcResult> results = new ArrayList<>();
			for (Future<MvcResult> f : futures) {
				results.add(f.get());
			}
			return results;
		}
		finally {
			pool.shutdownNow();
		}
	}

	private Callable<MvcResult> confirmCall(UUID capture, String plate) {
		return () -> confirm(capture, plate).andReturn();
	}

	private static List<Integer> statuses(List<MvcResult> results) {
		return results.stream().map(r -> r.getResponse().getStatus()).sorted().toList();
	}

	private long countWhere(String sql) {
		return jdbc.sql(sql).query(Long.class).single();
	}

	@Test
	void twoCapturesOfOneVehicleMakeOneClosedTicket() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			String plate = "MH12AB" + (1000 + round);
			UUID a = newCapture(12000, T0);
			UUID b = newCapture(27000, T0);
			List<MvcResult> results = race(List.of(confirmCall(a, plate), confirmCall(b, plate)));
			assertThat(statuses(results)).as("round %d", round).containsExactly(201, 201);
			assertThat(countWhere("SELECT count(*) FROM weighing_ticket WHERE vehicle_no = '" + plate + "'")).isEqualTo(1);
			assertThat(countWhere("SELECT count(*) FROM weighing_ticket WHERE vehicle_no = '" + plate + "' AND status = 'CLOSED'"))
				.isEqualTo(1);
			assertThat(countWhere("""
					SELECT count(*) FROM ticket_capture k JOIN weighing_ticket t ON t.id = k.ticket_id
					WHERE t.vehicle_no = '%s'""".formatted(plate))).isEqualTo(2);
			assertThat(countWhere("SELECT net_weight_kg FROM ticket_summary WHERE vehicle_no = '" + plate + "'")).isEqualTo(15000);
		}
	}

	@Test
	void threeCapturesOfOneVehicleMakeOneClosedAndOneOpenTicket() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			String plate = "MH12CD" + (1000 + round);
			List<Callable<MvcResult>> calls = new ArrayList<>();
			for (int i = 0; i < 3; i++) {
				calls.add(confirmCall(newCapture(10000 + i, T0), plate));
			}
			assertThat(statuses(race(calls))).as("round %d", round).containsExactly(201, 201, 201);
			assertThat(countWhere("SELECT count(*) FROM weighing_ticket WHERE vehicle_no = '" + plate + "' AND status = 'CLOSED'"))
				.isEqualTo(1);
			assertThat(countWhere("SELECT count(*) FROM weighing_ticket WHERE vehicle_no = '" + plate + "' AND status = 'OPEN'"))
				.isEqualTo(1);
		}
	}

	@Test
	void theSameCaptureConfirmedTwiceAtOnceMakesOneTicket() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			String plate = "MH12EF" + (1000 + round);
			UUID a = newCapture(12000, T0);
			List<MvcResult> results = race(List.of(confirmCall(a, plate), confirmCall(a, plate), confirmCall(a, plate)));
			assertThat(statuses(results)).as("round %d", round).containsExactly(200, 200, 201);
			assertThat(countWhere("SELECT count(*) FROM weighing_ticket WHERE vehicle_no = '" + plate + "'")).isEqualTo(1);
			assertThat(countWhere("SELECT count(*) FROM ticket_capture WHERE capture_id = '" + a + "'")).isEqualTo(1);
		}
	}

	@Test
	void theSameCaptureWithTwoPlatesHasOneWinnerAndOne409() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			UUID a = newCapture(12000, T0);
			List<MvcResult> results = race(
					List.of(confirmCall(a, "MH12GH" + (1000 + round)), confirmCall(a, "MH12IJ" + (1000 + round))));
			assertThat(statuses(results)).as("round %d", round).containsExactly(201, 409);
			MvcResult loser = results.stream().filter(r -> r.getResponse().getStatus() == 409).findFirst().orElseThrow();
			assertThat(loser.getResponse().getContentAsString()).contains("urn:tolsetu:problem:capture-already-linked");
			assertThat(countWhere("SELECT count(*) FROM ticket_capture WHERE capture_id = '" + a + "'")).isEqualTo(1);
		}
	}

	@Test
	void aSeededRandomMixNeverBreaksAnInvariantOrAnswers500() throws Exception {
		long seed = System.nanoTime();
		Random random = new Random(seed);
		String plates = "MH12KL100";
		for (int round = 0; round < 8; round++) {
			List<Callable<MvcResult>> calls = new ArrayList<>();
			List<UUID> captures = new ArrayList<>();
			for (int i = 0; i < 6; i++) {
				captures.add(newCapture(10000 + random.nextInt(20000), T0));
			}
			for (int i = 0; i < 10; i++) {
				UUID capture = captures.get(random.nextInt(captures.size()));
				String plate = plates + random.nextInt(3);
				calls.add(confirmCall(capture, plate));
			}
			for (MvcResult result : race(calls)) {
				assertThat(result.getResponse().getStatus()).as("seed %d round %d: %s", seed, round,
						result.getResponse().getContentAsString()).isIn(200, 201, 409);
			}
			ticketInvariantsHold();
		}
	}

}
