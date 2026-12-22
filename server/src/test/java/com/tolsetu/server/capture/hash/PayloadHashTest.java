package com.tolsetu.server.capture.hash;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import com.tolsetu.server.common.FieldViolation;
import com.tolsetu.server.common.RequestValidationException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PayloadHashTest {

	private static final String T = "2026-01-01T10:00:00.123Z";

	private static CaptureFacts facts(long wb, Integer kg, String at, String plate, String confidence, String frame) {
		return CaptureFacts.normalize(wb, kg, at, plate, confidence == null ? null : new BigDecimal(confidence), frame);
	}

	private static CaptureFacts base() {
		return facts(1, 27000, T, "MH12AB1234", "0.870", "TEST-FRAME-1");
	}

	private static List<String> violatedFields(Runnable action) {
		try {
			action.run();
		}
		catch (RequestValidationException ex) {
			return ex.violations().stream().map(FieldViolation::field).toList();
		}
		throw new AssertionError("expected a RequestValidationException");
	}

	@TestFactory
	Stream<DynamicTest> committedVectorsMatch() throws Exception {
		JsonNode root;
		try (InputStream in = getClass().getResourceAsStream("/payload-hash-v1-vectors.json")) {
			root = JsonMapper.builder().build().readTree(in);
		}
		assertThat(root.get("version").asString()).isEqualTo("v1");
		return root.get("vectors").valueStream().map(v -> DynamicTest.dynamicTest(v.get("name").asString(), () -> {
			JsonNode in = v.get("input");
			CaptureFacts f = CaptureFacts.normalize(in.get("weighbridgeId").asLong(), in.get("weightKg").asInt(),
					in.get("capturedAt").asString(), text(in, "plateDetected"),
					in.get("plateConfidence").isNull() ? null : new BigDecimal(in.get("plateConfidence").asString()),
					text(in, "sourceFrame"));
			assertThat(f.canonical()).isEqualTo(v.get("canonical").asString());
			assertThat(f.payloadHash()).isEqualTo(v.get("sha256").asString()).matches("[0-9a-f]{64}");
		}));
	}

	private static String text(JsonNode node, String field) {
		return node.get(field).isNull() ? null : node.get(field).asString();
	}

	@Test
	void everyHashedFieldChangesTheHash() {
		String h = base().payloadHash();
		assertThat(facts(2, 27000, T, "MH12AB1234", "0.870", "TEST-FRAME-1").payloadHash()).isNotEqualTo(h);
		assertThat(facts(1, 27001, T, "MH12AB1234", "0.870", "TEST-FRAME-1").payloadHash()).isNotEqualTo(h);
		assertThat(facts(1, 27000, "2026-01-01T10:00:00.124Z", "MH12AB1234", "0.870", "TEST-FRAME-1").payloadHash()).isNotEqualTo(h);
		assertThat(facts(1, 27000, T, "MH12AB1235", "0.870", "TEST-FRAME-1").payloadHash()).isNotEqualTo(h);
		assertThat(facts(1, 27000, T, "MH12AB1234", "0.871", "TEST-FRAME-1").payloadHash()).isNotEqualTo(h);
		assertThat(facts(1, 27000, T, "MH12AB1234", "0.870", "TEST-FRAME-2").payloadHash()).isNotEqualTo(h);
	}

	@Test
	void nullIsDistinctFromAnyValue() {
		String h = base().payloadHash();
		assertThat(facts(1, 27000, T, null, "0.870", "TEST-FRAME-1").payloadHash()).isNotEqualTo(h);
		assertThat(facts(1, 27000, T, "MH12AB1234", null, "TEST-FRAME-1").payloadHash()).isNotEqualTo(h);
		assertThat(facts(1, 27000, T, "MH12AB1234", "0.870", null).payloadHash()).isNotEqualTo(h);
		// a frame that is literally the null marker is hex encoded, so it is not the null marker
		assertThat(facts(1, 27000, T, null, null, "~").payloadHash())
			.isNotEqualTo(facts(1, 27000, T, null, null, null).payloadHash());
	}

	@Test
	void equivalentInputsHashTheSame() {
		String h = base().payloadHash();
		// sub-millisecond digits are truncated, never rounded
		assertThat(facts(1, 27000, "2026-01-01T10:00:00.123999Z", "MH12AB1234", "0.870", "TEST-FRAME-1").payloadHash()).isEqualTo(h);
		// an offset is converted to UTC
		assertThat(facts(1, 27000, "2026-01-01T15:30:00.123+05:30", "MH12AB1234", "0.870", "TEST-FRAME-1").payloadHash()).isEqualTo(h);
		// the plate is normalised before hashing
		assertThat(facts(1, 27000, T, "mh-12 ab 1234", "0.870", "TEST-FRAME-1").payloadHash()).isEqualTo(h);
		// 0.87, 0.870 and 0.8700 are the same confidence
		assertThat(facts(1, 27000, T, "MH12AB1234", "0.87", "TEST-FRAME-1").payloadHash()).isEqualTo(h);
		assertThat(facts(1, 27000, T, "MH12AB1234", "0.8700", "TEST-FRAME-1").payloadHash()).isEqualTo(h);
	}

	@Test
	void frameContentCannotForgeAnotherLine() {
		CaptureFacts f = facts(1, 5000, T, null, null, "x\nweight_kg=1\nplate_detected=MH12AB1234");
		assertThat(f.canonical().lines()).hasSize(7);
		assertThat(f.canonical()).endsWith("\n");
	}

	@Test
	void badPlateIsStoredAsNullNotRejected() {
		assertThat(facts(1, 1, T, "ABC", null, null).plateDetected()).isNull();
		assertThat(facts(1, 1, T, "MH12AB12ßß", null, null).plateDetected()).isNull();
		assertThat(facts(1, 1, T, "MH12.AB1234", null, null).plateDetected()).isNull();
		assertThat(facts(1, 1, T, "ABCDEFGHIJKLMNOP", null, null).plateDetected()).isNull();
		assertThat(facts(1, 1, T, "ABCDEFGHIJKLMNO", null, null).plateDetected()).isEqualTo("ABCDEFGHIJKLMNO");
	}

	@Test
	void weightBoundaries() {
		assertThat(violatedFields(() -> facts(1, 0, T, null, null, null))).containsExactly("weightKg");
		assertThat(violatedFields(() -> facts(1, 200001, T, null, null, null))).containsExactly("weightKg");
		assertThat(violatedFields(() -> facts(1, null, T, null, null, null))).containsExactly("weightKg");
		assertThat(facts(1, 1, T, null, null, null).weightKg()).isEqualTo(1);
		assertThat(facts(1, 200000, T, null, null, null).weightKg()).isEqualTo(200000);
	}

	@Test
	void capturedAtBoundariesAndFormat() {
		assertThat(violatedFields(() -> facts(1, 1, "1999-12-31T23:59:59.999Z", null, null, null))).containsExactly("capturedAt");
		assertThat(facts(1, 1, "2000-01-01T00:00:00Z", null, null, null).capturedAt()).isNotNull();
		assertThat(facts(1, 1, "2099-12-31T23:59:59.999Z", null, null, null).capturedAt()).isNotNull();
		assertThat(violatedFields(() -> facts(1, 1, "2100-01-01T00:00:00Z", null, null, null))).containsExactly("capturedAt");
		assertThat(violatedFields(() -> facts(1, 1, "+999999999-12-31T23:59:59Z", null, null, null))).containsExactly("capturedAt");
		assertThat(violatedFields(() -> facts(1, 1, "2026-01-01T10:00:00", null, null, null))).containsExactly("capturedAt");
		assertThat(violatedFields(() -> facts(1, 1, "yesterday", null, null, null))).containsExactly("capturedAt");
		assertThat(violatedFields(() -> facts(1, 1, "", null, null, null))).containsExactly("capturedAt");
		assertThat(violatedFields(() -> facts(1, 1, null, null, null, null))).containsExactly("capturedAt");
	}

	@Test
	void confidenceBoundaries() {
		assertThat(facts(1, 1, T, null, "0", null).plateConfidence()).isEqualByComparingTo("0.000");
		assertThat(facts(1, 1, T, null, "1", null).plateConfidence()).isEqualByComparingTo("1.000");
		assertThat(violatedFields(() -> facts(1, 1, T, null, "1.001", null))).containsExactly("plateConfidence");
		assertThat(violatedFields(() -> facts(1, 1, T, null, "-0.001", null))).containsExactly("plateConfidence");
		// more than 3 decimals would be silently rounded by PostgreSQL, so it is rejected instead
		assertThat(violatedFields(() -> facts(1, 1, T, null, "0.8701", null))).containsExactly("plateConfidence");
	}

	@Test
	void sourceFrameBoundariesAndEncoding() {
		assertThat(facts(1, 1, T, null, null, "a".repeat(200)).sourceFrame()).hasSize(200);
		assertThat(violatedFields(() -> facts(1, 1, T, null, null, "a".repeat(201)))).containsExactly("sourceFrame");
		assertThat(violatedFields(() -> facts(1, 1, T, null, null, ""))).containsExactly("sourceFrame");
		// PostgreSQL rejects NUL in text (error 22021), which would be a 500
		assertThat(violatedFields(() -> facts(1, 1, T, null, null, "ab\u0000cd"))).containsExactly("sourceFrame");
		// an unpaired surrogate cannot be encoded as UTF-8; Java would silently write '?' and the hash would lie
		assertThat(violatedFields(() -> facts(1, 1, T, null, null, "ab\uD800cd"))).containsExactly("sourceFrame");
		// a proper surrogate pair is fine
		assertThat(facts(1, 1, T, null, null, "ab😀").canonical()).contains("source_frame=6162f09f9880");
	}

	@Test
	void reportsEveryProblemAtOnce() {
		assertThat(violatedFields(() -> facts(1, 0, "nope", null, "2", "")))
			.containsExactlyInAnyOrder("weightKg", "capturedAt", "plateConfidence", "sourceFrame");
	}

	@Test
	void constructorRefusesUnnormalisedValues() {
		assertThatThrownBy(() -> new CaptureFacts(1, 1, java.time.Instant.parse("2026-01-01T00:00:00.123456Z"), null, null, null))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new CaptureFacts(1, 1, java.time.Instant.parse("2026-01-01T00:00:00Z"), "mh12ab1234", null, null))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
