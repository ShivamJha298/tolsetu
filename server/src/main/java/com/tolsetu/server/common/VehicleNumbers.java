package com.tolsetu.server.common;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The one place a vehicle number is normalised: uppercase, no spaces or hyphens, then it must match the
 * database CHECK {@code ^[A-Z0-9]{6,15}$}. Input is checked for ASCII first: Java uppercases {@code ß}
 * to {@code SS}, which would otherwise turn non-ASCII text into a valid-looking plate.
 */
public final class VehicleNumbers {

	private static final Pattern ALLOWED_INPUT = Pattern.compile("[A-Za-z0-9 -]*");

	private static final Pattern VALID = Pattern.compile("[A-Z0-9]{6,15}");

	private VehicleNumbers() {
	}

	/** The normalised plate, or empty if the input is null, contains other characters, or is not 6 to 15 characters. */
	public static Optional<String> normalize(String raw) {
		if (raw == null || !ALLOWED_INPUT.matcher(raw).matches()) {
			return Optional.empty();
		}
		String plate = raw.replace(" ", "").replace("-", "").toUpperCase(Locale.ROOT);
		return VALID.matcher(plate).matches() ? Optional.of(plate) : Optional.empty();
	}

}
