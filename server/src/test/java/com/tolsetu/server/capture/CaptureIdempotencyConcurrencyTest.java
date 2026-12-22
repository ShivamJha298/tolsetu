package com.tolsetu.server.capture;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;

import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;

/**
 * Many threads send the same event at the same instant. The single INSERT ... ON CONFLICT DO NOTHING must make
 * exactly one of them the creator; there is no check-then-insert window.
 */
@ApiTest
class CaptureIdempotencyConcurrencyTest extends ApiTestSupport {

	private static final int THREADS = 24;

	private static final int ROUNDS = 15;

	private List<Integer> race(List<String> bodies) throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(bodies.size());
		try {
			CyclicBarrier barrier = new CyclicBarrier(bodies.size());
			List<Future<Integer>> futures = new ArrayList<>();
			for (String body : bodies) {
				Callable<Integer> send = () -> {
					barrier.await();
					return postCapture(body).andReturn().getResponse().getStatus();
				};
				futures.add(pool.submit(send));
			}
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> f : futures) {
				statuses.add(f.get());
			}
			return statuses;
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void manyThreadsSendingTheSameEventCreateItExactlyOnce() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			UUID id = UUID.randomUUID();
			String body = json(id);

			List<Integer> statuses = race(java.util.Collections.nCopies(THREADS, body));

			assertThat(statuses.stream().filter(s -> s == 201).count()).as("round %d: %s", round, statuses).isEqualTo(1);
			assertThat(statuses.stream().filter(s -> s == 200).count()).as("round %d: %s", round, statuses).isEqualTo(THREADS - 1);
			assertThat(jdbc.sql("SELECT count(*) FROM weight_capture WHERE event_id = :id")
				.param("id", id)
				.query(Long.class)
				.single()).isEqualTo(1);
		}
	}

	@Test
	void sameEventWithTwoDifferentContentsHasOneWinnerAndNeverAServerError() throws Exception {
		for (int round = 0; round < ROUNDS; round++) {
			UUID id = UUID.randomUUID();
			Map<String, String> a = capture(id);
			Map<String, String> b = capture(id);
			b.put("weightKg", "27001");
			List<String> bodies = new ArrayList<>();
			for (int i = 0; i < THREADS / 2; i++) {
				bodies.add(json(a));
				bodies.add(json(b));
			}

			List<Integer> statuses = race(bodies);

			assertThat(statuses).as("round %d", round).allMatch(s -> s == 201 || s == 200 || s == 409);
			assertThat(statuses.stream().filter(s -> s == 201).count()).as("round %d: %s", round, statuses).isEqualTo(1);
			// the winner's content is stored; every sender of the other content got a 409
			int storedKg = jdbc.sql("SELECT weight_kg FROM weight_capture WHERE event_id = :id")
				.param("id", id)
				.query(Integer.class)
				.single();
			long winners = statuses.stream().filter(s -> s != 409).count();
			assertThat(winners).isEqualTo(THREADS / 2);
			assertThat(storedKg).isIn(27000, 27001);
			assertThat(count("weight_capture")).isEqualTo(round + 1L);
		}
	}

}
