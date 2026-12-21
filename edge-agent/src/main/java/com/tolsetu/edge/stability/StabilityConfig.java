package com.tolsetu.edge.stability;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Thresholds of the {@link StabilityDetector}, bound from {@code tolsetu.edge.stability}.
 *
 * <p>A weight is "empty" when it is {@code <= emptyThresholdKg} and "occupied" when it is above it.
 *
 * @param emptyThresholdKg      weights up to and including this value count as an empty scale
 * @param toleranceKg           largest allowed range (max - min) of a settling window
 * @param settleDuration        how long a window must span before a capture is emitted
 * @param returnToEmptyDuration how long the scale must stay empty before the detector is armed again
 * @param dropoutGrace          empty readings shorter than this inside a settling window are ignored
 * @param staleTimeout          no valid reading for this long makes {@code tick()} enter FAULT
 * @param maxWeightKg           readings above this are invalid input; must not exceed the schema limit
 */
@ConfigurationProperties("tolsetu.edge.stability")
public record StabilityConfig(
		int emptyThresholdKg,
		int toleranceKg,
		Duration settleDuration,
		Duration returnToEmptyDuration,
		Duration dropoutGrace,
		Duration staleTimeout,
		@DefaultValue("200000") int maxWeightKg) {

	/** Matches the CHECK on weight_capture.weight_kg in V1__init.sql. */
	public static final int SCHEMA_MAX_WEIGHT_KG = 200_000;

	public StabilityConfig {
		require(emptyThresholdKg >= 0, "emptyThresholdKg must be >= 0");
		require(toleranceKg >= 0, "toleranceKg must be >= 0");
		requirePositive(settleDuration, "settleDuration");
		requirePositive(returnToEmptyDuration, "returnToEmptyDuration");
		requirePositive(dropoutGrace, "dropoutGrace");
		requirePositive(staleTimeout, "staleTimeout");
		require(dropoutGrace.compareTo(settleDuration) < 0, "dropoutGrace must be shorter than settleDuration");
		require(returnToEmptyDuration.compareTo(dropoutGrace) >= 0,
				"returnToEmptyDuration must be >= dropoutGrace");
		require(maxWeightKg > emptyThresholdKg, "maxWeightKg must be above emptyThresholdKg");
		require(maxWeightKg <= SCHEMA_MAX_WEIGHT_KG,
				"maxWeightKg must not exceed " + SCHEMA_MAX_WEIGHT_KG + " (schema limit)");
	}

	private static void require(boolean condition, String message) {
		if (!condition) {
			throw new IllegalArgumentException(message);
		}
	}

	private static void requirePositive(Duration value, String name) {
		require(value != null && !value.isZero() && !value.isNegative(), name + " must be a positive duration");
	}

}
