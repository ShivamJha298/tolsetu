package com.tolsetu.edge.stability;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/** A detector plus a manual clock, driven by absolute millisecond offsets from {@link #T0}. */
final class Rig {

	static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

	/** emptyThreshold 500 kg, tolerance 20 kg, settle 3 s, return-to-empty 5 s, dropout grace 500 ms, stale 5 s. */
	static StabilityConfig defaultConfig() {
		return new StabilityConfig(500, 20, Duration.ofSeconds(3), Duration.ofSeconds(5), Duration.ofMillis(500),
				Duration.ofSeconds(5), 200_000);
	}

	final ManualClock clock = new ManualClock(T0);
	final StabilityDetector detector;

	Rig() {
		this(defaultConfig());
	}

	Rig(StabilityConfig config) {
		this.detector = new StabilityDetector(config, clock);
	}

	/** Moves the clock to {@code ms}, then delivers a reading stamped {@code ms}. */
	Optional<CaptureEvent> read(long ms, int kg) {
		return read(ms, kg, null);
	}

	Optional<CaptureEvent> read(long ms, int kg, Boolean deviceStable) {
		clock.set(T0.plusMillis(ms));
		return detector.onReading(new Reading(kg, T0.plusMillis(ms), deviceStable));
	}

	/** Delivers a reading stamped {@code ms} without touching the clock. */
	Optional<CaptureEvent> readWithoutClock(long ms, int kg) {
		return detector.onReading(new Reading(kg, T0.plusMillis(ms), null));
	}

	void tickAt(long ms) {
		clock.set(T0.plusMillis(ms));
		detector.tick();
	}

	/** Two empty readings 5 s apart: the detector is armed afterwards. */
	Rig armed() {
		read(0, 0);
		read(5_000, 0);
		if (!detector.armed()) {
			throw new IllegalStateException("rig failed to arm");
		}
		return this;
	}

	Instant at(long ms) {
		return T0.plusMillis(ms);
	}

}
