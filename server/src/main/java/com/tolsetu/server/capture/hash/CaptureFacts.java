package com.tolsetu.server.capture.hash;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import com.tolsetu.server.common.FieldViolation;
import com.tolsetu.server.common.RequestValidationException;
import com.tolsetu.server.common.VehicleNumbers;

/**
 * The normalised, storable facts of a capture, and the source of its {@code payload_hash}.
 * The canonical form is documented in {@code docs/payload-hash-v1.md} and pinned by
 * {@code payload-hash-v1-vectors.json}. It cannot change: the V1 trigger forbids rewriting a stored hash.
 * <p>
 * Hashed: weighbridge id, weight, captured_at, plate, plate confidence, source frame.
 * Not hashed: event id (the key), received_at (differs on every retry), photo_key, the hash itself.
 */
public record CaptureFacts(long weighbridgeId, int weightKg, Instant capturedAt, String plateDetected,
		BigDecimal plateConfidence, String sourceFrame) {

	public static final int MIN_WEIGHT_KG = 1;

	/** The schema CHECK on weight_capture.weight_kg. */
	public static final int MAX_WEIGHT_KG = 200_000;

	/** The column is VARCHAR(200). */
	public static final int MAX_FRAME_LENGTH = 200;

	/** An instant outside this range would be a PostgreSQL or reporting surprise, so it is a 422. */
	public static final Instant MIN_CAPTURED_AT = Instant.parse("2000-01-01T00:00:00Z");

	public static final Instant MAX_CAPTURED_AT = Instant.parse("2100-01-01T00:00:00Z");

	private static final String VERSION = "v1";

	private static final String NULL_MARKER = "~";

	private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'")
		.withZone(ZoneOffset.UTC);

	/** Defensive: these hold for everything built by {@link #normalize}; a breach is a programming error. */
	public CaptureFacts {
		if (weightKg < MIN_WEIGHT_KG || weightKg > MAX_WEIGHT_KG) {
			throw new IllegalArgumentException("weightKg out of range");
		}
		if (capturedAt == null || !capturedAt.equals(capturedAt.truncatedTo(ChronoUnit.MILLIS))) {
			throw new IllegalArgumentException("capturedAt must be truncated to milliseconds");
		}
		if (plateDetected != null && VehicleNumbers.normalize(plateDetected).filter(plateDetected::equals).isEmpty()) {
			throw new IllegalArgumentException("plateDetected must be normalised");
		}
		if (plateConfidence != null && plateConfidence.scale() != 3) {
			throw new IllegalArgumentException("plateConfidence must have scale 3");
		}
		if (sourceFrame != null && (sourceFrame.isEmpty() || sourceFrame.length() > MAX_FRAME_LENGTH
				|| sourceFrame.indexOf('\u0000') >= 0 || utf8(sourceFrame) == null)) {
			throw new IllegalArgumentException("sourceFrame is empty, too long, contains NUL or is not well-formed");
		}
	}

	/**
	 * Validates and normalises raw request values. Everything that would otherwise be a database error
	 * (CHECK, range, encoding) is reported as a {@link RequestValidationException}.
	 */
	public static CaptureFacts normalize(long weighbridgeId, Integer weightKg, String capturedAtText,
			String plateDetectedRaw, BigDecimal plateConfidenceRaw, String sourceFrameRaw) {
		List<FieldViolation> problems = new ArrayList<>();

		if (weightKg == null) {
			problems.add(new FieldViolation("weightKg", "is required"));
		}
		else if (weightKg < MIN_WEIGHT_KG || weightKg > MAX_WEIGHT_KG) {
			problems.add(new FieldViolation("weightKg", "must be between " + MIN_WEIGHT_KG + " and " + MAX_WEIGHT_KG));
		}

		Instant capturedAt = null;
		if (capturedAtText == null || capturedAtText.isBlank()) {
			problems.add(new FieldViolation("capturedAt", "is required"));
		}
		else {
			try {
				capturedAt = OffsetDateTime.parse(capturedAtText, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
					.toInstant()
					.truncatedTo(ChronoUnit.MILLIS);
				if (capturedAt.isBefore(MIN_CAPTURED_AT) || !capturedAt.isBefore(MAX_CAPTURED_AT)) {
					problems.add(new FieldViolation("capturedAt", "must be between 2000-01-01 and 2100-01-01"));
					capturedAt = null;
				}
			}
			catch (DateTimeParseException ex) {
				problems.add(new FieldViolation("capturedAt", "must be an ISO-8601 timestamp with an offset, e.g. 2026-01-01T10:00:00Z"));
			}
		}

		// A plate that fails the rules is stored as NULL (the edge cannot fix a bad read): not an error.
		String plate = VehicleNumbers.normalize(plateDetectedRaw).orElse(null);

		BigDecimal confidence = null;
		if (plateConfidenceRaw != null) {
			BigDecimal stripped = plateConfidenceRaw.stripTrailingZeros();
			if (plateConfidenceRaw.signum() < 0 || plateConfidenceRaw.compareTo(BigDecimal.ONE) > 0) {
				problems.add(new FieldViolation("plateConfidence", "must be between 0 and 1"));
			}
			else if (stripped.scale() > 3) {
				problems.add(new FieldViolation("plateConfidence", "must have at most 3 decimals"));
			}
			else {
				confidence = stripped.setScale(3);
			}
		}

		String frame = sourceFrameRaw;
		if (frame != null) {
			if (frame.isEmpty()) {
				problems.add(new FieldViolation("sourceFrame", "must not be empty (omit it instead)"));
			}
			else if (frame.length() > MAX_FRAME_LENGTH) {
				problems.add(new FieldViolation("sourceFrame", "must be at most " + MAX_FRAME_LENGTH + " characters"));
			}
			else if (frame.indexOf('\u0000') >= 0) {
				problems.add(new FieldViolation("sourceFrame", "must not contain NUL"));
			}
			else if (utf8(frame) == null) {
				problems.add(new FieldViolation("sourceFrame", "must be well-formed text (no unpaired surrogates)"));
			}
		}

		if (!problems.isEmpty()) {
			throw new RequestValidationException(problems);
		}
		return new CaptureFacts(weighbridgeId, weightKg, capturedAt, plate, confidence, frame);
	}

	/** The canonical text of form v1: every line, including the last, ends with a newline. */
	public String canonical() {
		return VERSION + '\n'
				+ "weighbridge_id=" + weighbridgeId + '\n'
				+ "weight_kg=" + weightKg + '\n'
				+ "captured_at=" + TIMESTAMP.format(capturedAt) + '\n'
				+ "plate_detected=" + (plateDetected == null ? NULL_MARKER : plateDetected) + '\n'
				+ "plate_confidence=" + (plateConfidence == null ? NULL_MARKER : plateConfidence.toPlainString()) + '\n'
				+ "source_frame=" + (sourceFrame == null ? NULL_MARKER : HexFormat.of().formatHex(utf8(sourceFrame))) + '\n';
	}

	/** SHA-256 of the canonical text, 64 lowercase hex characters. */
	public String payloadHash() {
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

	/** Strict UTF-8 bytes, or null if the text is not well-formed (an unpaired surrogate). */
	private static byte[] utf8(String text) {
		try {
			ByteBuffer buffer = StandardCharsets.UTF_8.newEncoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.encode(CharBuffer.wrap(text));
			byte[] bytes = new byte[buffer.remaining()];
			buffer.get(bytes);
			return bytes;
		}
		catch (CharacterCodingException ex) {
			return null;
		}
	}

}
