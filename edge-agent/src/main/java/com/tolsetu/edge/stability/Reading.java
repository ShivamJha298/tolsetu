package com.tolsetu.edge.stability;

import java.time.Instant;
import java.util.Objects;

/**
 * One weight sample from the indicator.
 *
 * @param weightKg     weight in whole kilograms
 * @param at           when the sample was taken; stamped from the same {@link java.time.Clock} the detector uses
 * @param deviceStable the indicator's own stability flag; {@code null} means unknown (never treated as false),
 *                     {@code false} means the indicator itself reports the weight as unstable
 */
public record Reading(int weightKg, Instant at, Boolean deviceStable) {

	public Reading {
		Objects.requireNonNull(at, "at");
	}

}
