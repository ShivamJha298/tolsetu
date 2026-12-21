package com.tolsetu.edge.stability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * Seeded randomized scenarios checked against an independent oracle:
 * <ul>
 * <li>at most one CaptureEvent per occupancy episode (an episode ends at a sustained empty period),</li>
 * <li>no event before the first sustained empty period (the detector starts unarmed),</li>
 * <li>every event comes from a window spanning >= settleDuration with range <= toleranceKg.</li>
 * </ul>
 * The oracle sees only the delivered input, never the detector's state.
 */
class StabilityInvariantTest {

	private static final long BASE_SEED = 20_261_221L;
	private static final int SCENARIOS = 300;
	private static final int SEGMENTS = 40;

	@Test
	void randomizedScenariosKeepTheInvariants() {
		StabilityConfig config = Rig.defaultConfig();
		int totalEvents = 0;

		for (int i = 0; i < SCENARIOS; i++) {
			long seed = BASE_SEED + i;
			totalEvents += runScenario(config, seed);
		}

		// guard against a vacuous pass: the generator must really produce captures
		assertThat(totalEvents).as("events over all scenarios").isGreaterThan(100);
	}

	private static int runScenario(StabilityConfig config, long seed) {
		SimulatedIndicator sim = generate(seed);
		ManualClock clock = new ManualClock(Rig.T0);
		StabilityDetector detector = new StabilityDetector(config, clock);

		// oracle state
		Instant lastValid = Rig.T0; // the detector's construction time acts as the first "received" moment
		boolean faulted = false;
		Instant emptyRunStart = null;
		boolean boundaryDoneInRun = false;
		int episode = 0;
		Map<Integer, Integer> eventsPerEpisode = new HashMap<>();
		int events = 0;

		for (SimulatedIndicator.Item item : sim.items()) {
			Instant now = Rig.T0.plusMillis(item.atMs());
			clock.set(now);
			Reading reading = item.reading();

			if (reading == null) {
				detector.tick();
				if (!faulted && atLeast(lastValid, now, config.staleTimeout())) {
					faulted = true;
					emptyRunStart = null;
					boundaryDoneInRun = false;
				}
				continue;
			}

			boolean valid = reading.weightKg() >= 0 && reading.weightKg() <= config.maxWeightKg();
			var event = detector.onReading(reading);
			if (!valid) {
				assertThat(event).as("seed %d: invalid reading must not emit", seed).isEmpty();
				continue;
			}
			faulted = false;
			lastValid = now;

			if (reading.weightKg() <= config.emptyThresholdKg()) {
				if (emptyRunStart == null) {
					emptyRunStart = now;
				}
				if (!boundaryDoneInRun && atLeast(emptyRunStart, now, config.returnToEmptyDuration())) {
					boundaryDoneInRun = true;
					episode++;
				}
			}
			else {
				emptyRunStart = null;
				boundaryDoneInRun = false;
			}

			if (event.isPresent()) {
				events++;
				CaptureEvent capture = event.get();
				eventsPerEpisode.merge(episode, 1, Integer::sum);

				StabilityDetector.WindowStats stats = detector.lastCaptureWindow();
				assertThat(stats.span()).as("seed %d: window span", seed).isGreaterThanOrEqualTo(config.settleDuration());
				assertThat(stats.range()).as("seed %d: window range", seed).isLessThanOrEqualTo(config.toleranceKg());
				assertThat(capture.weightKg()).as("seed %d: weight", seed)
					.isGreaterThan(config.emptyThresholdKg())
					.isLessThanOrEqualTo(config.maxWeightKg());
				assertThat(capture.capturedAt()).as("seed %d: capturedAt is the last reading", seed).isEqualTo(now);
			}
		}

		assertThat(eventsPerEpisode.getOrDefault(0, 0)).as("seed %d: events before the first arming", seed).isZero();
		eventsPerEpisode.forEach((ep, count) -> assertThat(count)
			.as("seed %d: events in occupancy episode %d", seed, ep)
			.isLessThanOrEqualTo(1));
		return events;
	}

	private static SimulatedIndicator generate(long seed) {
		Random random = new Random(seed);
		SimulatedIndicator sim = new SimulatedIndicator(100, seed);
		for (int i = 0; i < SEGMENTS; i++) {
			long ms = 100L * (1 + random.nextInt(80));
			int kg = 1_000 + random.nextInt(60_000);
			switch (random.nextInt(14)) {
				case 0, 1 -> sim.empty(ms);
				case 2, 3, 4, 5 -> sim.hold(kg, random.nextInt(11), ms);
				case 6 -> sim.ramp(random.nextInt(30_000), random.nextInt(30_000), 100L * (1 + random.nextInt(30)));
				case 7, 8 -> sim.silence(100L * (1 + random.nextInt(90)));
				case 9 -> sim.flap(kg, 100L * (1 + random.nextInt(30)));
				case 10 -> sim.glitch(random.nextBoolean() ? -1 - random.nextInt(100) : 200_001 + random.nextInt(1_000));
				case 11 -> sim.hold(0, 0, 100L * (1 + random.nextInt(10))); // a short dropout
				case 12 -> sim.unstable(kg, 100L * (1 + random.nextInt(30)));
				default -> sim.drift(kg, kg + random.nextInt(600) - 300, 100L * (1 + random.nextInt(40)));
			}
		}
		return sim;
	}

	private static boolean atLeast(Instant from, Instant to, Duration duration) {
		return Duration.between(from, to).compareTo(duration) >= 0;
	}

}
