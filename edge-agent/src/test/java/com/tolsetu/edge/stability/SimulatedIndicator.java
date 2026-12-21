package com.tolsetu.edge.stability;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * A scripted source of readings for tests: ramp up, hold with jitter, drift, drive off, double truck,
 * silence, flapping device flag. One reading (or one tick, during silence) per step; time starts at 0.
 * Jitter comes from a seeded generator, so every script is reproducible.
 */
final class SimulatedIndicator {

	/** One scripted moment. A {@code null} reading means "no data, call tick()". */
	record Item(long atMs, Reading reading) {
	}

	private final long stepMs;
	private final Random random;
	private final List<Item> items = new ArrayList<>();
	private long cursorMs;
	private int played;

	SimulatedIndicator(long stepMs, long seed) {
		this.stepMs = stepMs;
		this.random = new Random(seed);
	}

	List<Item> items() {
		return items;
	}

	long cursorMs() {
		return cursorMs;
	}

	SimulatedIndicator empty(long ms) {
		return hold(0, 0, ms);
	}

	/** Steady weight with +/- jitter, deviceStable unknown (null). */
	SimulatedIndicator hold(int kg, int jitter, long ms) {
		for (long i = 0; i < steps(ms); i++) {
			int offset = jitter == 0 ? 0 : random.nextInt(2 * jitter + 1) - jitter;
			add(kg + offset, null);
		}
		return this;
	}

	/** Linear change from {@code from} (exclusive) to {@code to} (inclusive). */
	SimulatedIndicator ramp(int from, int to, long ms) {
		long n = steps(ms);
		for (long i = 0; i < n; i++) {
			add((int) Math.round(from + (double) (to - from) * (i + 1) / n), null);
		}
		return this;
	}

	/** Same shape as a ramp, used for slow drift. */
	SimulatedIndicator drift(int from, int to, long ms) {
		return ramp(from, to, ms);
	}

	/** The indicator itself reports the weight as unstable (deviceStable = false). */
	SimulatedIndicator unstable(int kg, long ms) {
		for (long i = 0; i < steps(ms); i++) {
			add(kg, Boolean.FALSE);
		}
		return this;
	}

	/** The device flag alternates false, true, false, true, ... */
	SimulatedIndicator flap(int kg, long ms) {
		for (long i = 0; i < steps(ms); i++) {
			add(kg, i % 2 == 0 ? Boolean.FALSE : Boolean.TRUE);
		}
		return this;
	}

	/** No readings; the scheduler keeps calling tick() every step. */
	SimulatedIndicator silence(long ms) {
		for (long i = 0; i < steps(ms); i++) {
			items.add(new Item(cursorMs, null));
			cursorMs += stepMs;
		}
		return this;
	}

	/** A single reading, typically invalid (negative or above the maximum). */
	SimulatedIndicator glitch(int kg) {
		add(kg, null);
		return this;
	}

	/** Plays the items not yet played into the detector and returns the events they produced. */
	List<CaptureEvent> play(StabilityDetector detector, ManualClock clock) {
		List<CaptureEvent> events = new ArrayList<>();
		while (played < items.size()) {
			Item item = items.get(played++);
			clock.set(Rig.T0.plusMillis(item.atMs()));
			if (item.reading() == null) {
				detector.tick();
			}
			else {
				detector.onReading(item.reading()).ifPresent(events::add);
			}
		}
		return events;
	}

	/** Plays into a rig. */
	List<CaptureEvent> play(Rig rig) {
		return play(rig.detector, rig.clock);
	}

	static Optional<CaptureEvent> only(List<CaptureEvent> events) {
		return events.size() == 1 ? Optional.of(events.get(0)) : Optional.empty();
	}

	private void add(int kg, Boolean stable) {
		items.add(new Item(cursorMs, new Reading(kg, Rig.T0.plusMillis(cursorMs), stable)));
		cursorMs += stepMs;
	}

	private long steps(long ms) {
		return Math.max(1, ms / stepMs);
	}

}
