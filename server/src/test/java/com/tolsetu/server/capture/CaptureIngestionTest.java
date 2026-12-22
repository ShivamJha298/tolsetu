package com.tolsetu.server.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.tolsetu.server.capture.hash.CaptureFacts;
import com.tolsetu.server.common.ApiExceptionHandler;
import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;
import com.tolsetu.server.support.LogCapture;
import com.tolsetu.server.support.TestSupportConfig;

@ApiTest
class CaptureIngestionTest extends ApiTestSupport {

	private static final String PROBLEM = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

	private record Row(long weighbridgeId, int weightKg, Instant capturedAt, Instant receivedAt, String plate,
			BigDecimal confidence, String frame, String photoKey, String hash) {
	}

	private Row row(UUID id) {
		return jdbc.sql("SELECT * FROM weight_capture WHERE event_id = :id")
			.param("id", id)
			.query((rs, i) -> new Row(rs.getLong("weighbridge_id"), rs.getInt("weight_kg"),
					rs.getObject("captured_at", OffsetDateTime.class).toInstant(),
					rs.getObject("received_at", OffsetDateTime.class).toInstant(), rs.getString("plate_detected"),
					rs.getBigDecimal("plate_confidence"), rs.getString("source_frame"), rs.getString("photo_key"),
					rs.getString("payload_hash")))
			.single();
	}

	// ---- creation and idempotency ------------------------------------------------------------------------

	@Test
	void newCaptureIs201AndStoresTheNormalisedFacts() throws Exception {
		UUID id = UUID.randomUUID();
		Map<String, String> body = capture(id);
		body.put("capturedAt", "\"2026-01-01T15:30:00.123987+05:30\"");
		body.put("plateDetected", "\"mh-12 ab 1234\"");
		body.put("plateConfidence", "0.87");

		postCapture(json(body)).andExpect(status().isCreated())
			.andExpect(header().string("Location", "/api/v1/captures/" + id))
			.andExpect(jsonPath("$.eventId").value(id.toString()))
			.andExpect(jsonPath("$.receivedAt").value(TestSupportConfig.START.toString()));

		Row row = row(id);
		assertThat(row.weighbridgeId()).isEqualTo(weighbridgeId);
		assertThat(row.weightKg()).isEqualTo(27000);
		assertThat(row.capturedAt()).isEqualTo(Instant.parse("2026-01-01T10:00:00.123Z"));
		assertThat(row.receivedAt()).isEqualTo(TestSupportConfig.START);
		assertThat(row.plate()).isEqualTo("MH12AB1234");
		assertThat(row.confidence()).isEqualByComparingTo("0.870");
		assertThat(row.frame()).isEqualTo("TEST-FRAME-1");
		assertThat(row.photoKey()).isNull();
		assertThat(row.hash()).matches("[0-9a-f]{64}");
	}

	@Test
	void sameContentAgainIs200AndStoresNothingNew() throws Exception {
		UUID id = UUID.randomUUID();
		postCapture(json(id)).andExpect(status().isCreated());
		Row first = row(id);

		postCapture(json(id)).andExpect(status().isOk())
			.andExpect(header().doesNotExist("Location"))
			.andExpect(jsonPath("$.eventId").value(id.toString()))
			.andExpect(jsonPath("$.receivedAt").value(first.receivedAt().toString()));

		assertThat(count("weight_capture")).isEqualTo(1);
		assertThat(row(id)).isEqualTo(first);
	}

	@Test
	void aRetryHoursLaterIsStill200BecauseReceivedAtIsNotHashed() throws Exception {
		UUID id = UUID.randomUUID();
		postCapture(json(id)).andExpect(status().isCreated());
		Row first = row(id);

		clock.advance(Duration.ofHours(5));
		postCapture(json(id)).andExpect(status().isOk());

		assertThat(row(id).receivedAt()).isEqualTo(first.receivedAt());
	}

	@Test
	void anEquivalentRepresentationIsTheSameCapture() throws Exception {
		UUID id = UUID.randomUUID();
		postCapture(json(id)).andExpect(status().isCreated());

		Map<String, String> other = capture(id);
		other.put("capturedAt", "\"2026-01-01T15:30:00.123999+05:30\"");
		other.put("plateDetected", "\"mh-12 ab-1234\"");
		other.put("plateConfidence", "0.87");
		postCapture(json(other)).andExpect(status().isOk());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("changedContent")
	void sameEventIdWithOtherContentIs409(String name, Consumer<Map<String, String>> change) throws Exception {
		UUID id = UUID.randomUUID();
		postCapture(json(id)).andExpect(status().isCreated());
		Row first = row(id);

		Map<String, String> other = capture(id);
		change.accept(other);
		postCapture(json(other)).andExpect(status().isConflict())
			.andExpect(content().contentTypeCompatibleWith(PROBLEM))
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:capture-payload-mismatch"))
			.andExpect(jsonPath("$.status").value(409));

		assertThat(row(id)).isEqualTo(first);
	}

	static Stream<Arguments> changedContent() {
		return Stream.of(
				Arguments.of("weight", (Consumer<Map<String, String>>) m -> m.put("weightKg", "27001")),
				Arguments.of("capturedAt by 1 ms", (Consumer<Map<String, String>>) m -> m.put("capturedAt", "\"2026-01-01T10:00:00.124Z\"")),
				Arguments.of("plate", (Consumer<Map<String, String>>) m -> m.put("plateDetected", "\"MH12AB1235\"")),
				Arguments.of("plate removed", (Consumer<Map<String, String>>) m -> m.put("plateDetected", null)),
				Arguments.of("confidence", (Consumer<Map<String, String>>) m -> m.put("plateConfidence", "0.871")),
				Arguments.of("confidence removed", (Consumer<Map<String, String>>) m -> m.put("plateConfidence", null)),
				Arguments.of("frame", (Consumer<Map<String, String>>) m -> m.put("sourceFrame", "\"TEST-FRAME-2\"")),
				Arguments.of("frame removed", (Consumer<Map<String, String>>) m -> m.put("sourceFrame", null)));
	}

	@Test
	void settingThePhotoKeyDoesNotChangeWhatIsAnIdenticalRepeat() throws Exception {
		UUID id = UUID.randomUUID();
		postCapture(json(id)).andExpect(status().isCreated());
		jdbc.sql("UPDATE weight_capture SET photo_key = 'photos/2026/a.jpg' WHERE event_id = :id").param("id", id).update();

		postCapture(json(id)).andExpect(status().isOk());
		assertThat(row(id).photoKey()).isEqualTo("photos/2026/a.jpg");
	}

	@Test
	void theStoredHashEqualsTheHashRecomputedFromTheStoredColumns() throws Exception {
		UUID id = UUID.randomUUID();
		Map<String, String> body = capture(id);
		body.put("capturedAt", "\"2026-01-01T15:30:00.123987+05:30\"");
		body.put("plateDetected", "\"mh-12 ab 1234\"");
		postCapture(json(body)).andExpect(status().isCreated());

		Row row = row(id);
		CaptureFacts fromStoredRow = new CaptureFacts(row.weighbridgeId(), row.weightKg(), row.capturedAt(),
				row.plate(), row.confidence(), row.frame());
		assertThat(fromStoredRow.payloadHash()).isEqualTo(row.hash());
	}

	@Test
	void aBadPlateIsStoredAsNullNotRejected() throws Exception {
		// the edge cannot fix a bad read, so a plate that fails the rules is stored as NULL (V1 comment), never a 422
		for (String plate : new String[] { "AB", "MH12.AB1234", "MH12AB12ßß", "A".repeat(51), "" }) {
			UUID id = UUID.randomUUID();
			Map<String, String> body = capture(id);
			body.put("plateDetected", "\"" + plate + "\"");
			postCapture(json(body)).andExpect(status().isCreated());
			assertThat(row(id).plate()).as("plate [%s]", plate).isNull();
		}
	}

	@Test
	void optionalFieldsMayBeOmitted() throws Exception {
		UUID id = UUID.randomUUID();
		Map<String, String> body = capture(id);
		body.put("plateDetected", null);
		body.put("plateConfidence", null);
		body.put("sourceFrame", null);
		postCapture(json(body)).andExpect(status().isCreated());
		Row row = row(id);
		assertThat(row.plate()).isNull();
		assertThat(row.confidence()).isNull();
		assertThat(row.frame()).isNull();
	}

	@Test
	void boundaryWeightsAreAccepted() throws Exception {
		for (String kg : new String[] { "1", "200000" }) {
			Map<String, String> body = capture(UUID.randomUUID());
			body.put("weightKg", kg);
			postCapture(json(body)).andExpect(status().isCreated());
		}
	}

	// ---- the weighbridge comes from the key --------------------------------------------------------------

	@Test
	void theWeighbridgeIsTakenFromTheKeyAndABodyValueIsIgnored() throws Exception {
		long other = insertWeighbridge("WB2");
		String otherKey = issueKey(other);
		UUID id = UUID.randomUUID();
		Map<String, String> body = capture(id);
		body.put("weighbridgeId", String.valueOf(weighbridgeId));

		postCapture(otherKey, json(body)).andExpect(status().isCreated());
		assertThat(row(id).weighbridgeId()).isEqualTo(other);
	}

	@Test
	void theSameEventIdFromAnotherWeighbridgeIs409() throws Exception {
		UUID id = UUID.randomUUID();
		postCapture(json(id)).andExpect(status().isCreated());
		String otherKey = issueKey(insertWeighbridge("WB2"));

		postCapture(otherKey, json(id)).andExpect(status().isConflict())
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:capture-payload-mismatch"));
		assertThat(row(id).weighbridgeId()).isEqualTo(weighbridgeId);
	}

	// ---- keys --------------------------------------------------------------------------------------------

	@Test
	void aMissingWrongOrRevokedKeyIs401AsAProblem() throws Exception {
		String body = json(UUID.randomUUID());
		expectUnauthorized(postCapture(null, body));
		expectUnauthorized(postCapture("not-a-real-key", body));
		expectUnauthorized(postCapture("x".repeat(500), body));

		jdbc.sql("UPDATE edge_api_key SET revoked_at = now()").update();
		expectUnauthorized(postCapture(edgeKey, body));
		assertThat(count("weight_capture")).isZero();
	}

	private static void expectUnauthorized(ResultActions result) throws Exception {
		result.andExpect(status().isUnauthorized())
			.andExpect(content().contentTypeCompatibleWith(PROBLEM))
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:unauthorized"))
			.andExpect(jsonPath("$.status").value(401));
	}

	@Test
	void userCredentialsAreNotAnEdgeKey() throws Exception {
		mvc.perform(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON)
			.content(json(UUID.randomUUID()))
			.with(httpBasic("admin", ApiTest.ADMIN_PASSWORD))).andExpect(status().isUnauthorized());
	}

	@Test
	void aKeyNeverAppearsInLogsOrResponses() throws Exception {
		String wrongKey = ApiKeysForTest.generate();
		try (LogCapture logs = new LogCapture()) {
			String ok = postCapture(json(UUID.randomUUID())).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
			String rejected = postCapture(wrongKey, json(UUID.randomUUID())).andExpect(status().isUnauthorized())
				.andReturn()
				.getResponse()
				.getContentAsString();

			assertThat(logs.text()).doesNotContain(edgeKey).doesNotContain(wrongKey);
			assertThat(logs.text()).doesNotContain(com.tolsetu.server.security.ApiKeys.hash(edgeKey));
			assertThat(ok).doesNotContain(edgeKey);
			assertThat(rejected).doesNotContain(wrongKey);
		}
	}

	// ---- validation: 422, never a database error ---------------------------------------------------------

	@ParameterizedTest(name = "{0}")
	@MethodSource("invalidContent")
	void invalidContentIs422WithTheFieldNamed(String name, Consumer<Map<String, String>> change, String field)
			throws Exception {
		try (LogCapture logs = new LogCapture()) {
			Map<String, String> body = capture(UUID.randomUUID());
			change.accept(body);
			postCapture(json(body)).andExpect(status().isUnprocessableContent())
				.andExpect(content().contentTypeCompatibleWith(PROBLEM))
				.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:validation"))
				.andExpect(jsonPath("$.status").value(422))
				.andExpect(jsonPath("$.errors[?(@.field=='" + field + "')]").isNotEmpty());

			// the request was refused by validation, so the database safety net never ran
			assertThat(logs.contains(ApiExceptionHandler.SAFETY_NET_MARKER)).isFalse();
		}
		assertThat(count("weight_capture")).isZero();
	}

	static Stream<Arguments> invalidContent() {
		return Stream.of(
				Arguments.of("weight 0", c(m -> m.put("weightKg", "0")), "weightKg"),
				Arguments.of("weight negative", c(m -> m.put("weightKg", "-5")), "weightKg"),
				Arguments.of("weight above the schema CHECK", c(m -> m.put("weightKg", "200001")), "weightKg"),
				Arguments.of("weight missing", c(m -> m.put("weightKg", null)), "weightKg"),
				Arguments.of("weight null", c(m -> m.put("weightKg", "null")), "weightKg"),
				Arguments.of("eventId missing", c(m -> m.put("eventId", null)), "eventId"),
				Arguments.of("capturedAt missing", c(m -> m.put("capturedAt", null)), "capturedAt"),
				Arguments.of("capturedAt not a date", c(m -> m.put("capturedAt", "\"yesterday\"")), "capturedAt"),
				Arguments.of("capturedAt without offset", c(m -> m.put("capturedAt", "\"2026-01-01T10:00:00\"")), "capturedAt"),
				Arguments.of("capturedAt before 2000", c(m -> m.put("capturedAt", "\"1999-12-31T23:59:59Z\"")), "capturedAt"),
				Arguments.of("capturedAt from the year 10000", c(m -> m.put("capturedAt", "\"+10000-01-01T00:00:00Z\"")), "capturedAt"),
				Arguments.of("capturedAt from 2100", c(m -> m.put("capturedAt", "\"2100-01-01T00:00:00Z\"")), "capturedAt"),
				Arguments.of("confidence above 1", c(m -> m.put("plateConfidence", "1.001")), "plateConfidence"),
				Arguments.of("confidence negative", c(m -> m.put("plateConfidence", "-0.1")), "plateConfidence"),
				Arguments.of("confidence with 4 decimals", c(m -> m.put("plateConfidence", "0.8701")), "plateConfidence"),
				Arguments.of("frame of 201 characters", c(m -> m.put("sourceFrame", "\"" + "a".repeat(201) + "\"")), "sourceFrame"),
				Arguments.of("empty frame", c(m -> m.put("sourceFrame", "\"\"")), "sourceFrame"),
				Arguments.of("frame with NUL", c(m -> m.put("sourceFrame", "\"ab\\u0000cd\"")), "sourceFrame"));
	}

	private static Consumer<Map<String, String>> c(Consumer<Map<String, String>> change) {
		return change;
	}

	@Test
	void everyProblemInOneRequestIsReported() throws Exception {
		Map<String, String> body = capture(UUID.randomUUID());
		body.put("weightKg", "0");
		body.put("capturedAt", "\"nope\"");
		body.put("plateConfidence", "2");
		postCapture(json(body)).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.errors.length()").value(3));
	}

	@Test
	void anUnpairedSurrogateIsRefusedNeverStoredAsAQuestionMark() throws Exception {
		Map<String, String> body = capture(UUID.randomUUID());
		body.put("sourceFrame", "\"ab\\ud800cd\"");
		int status = postCapture(json(body)).andReturn().getResponse().getStatus();
		assertThat(status).isIn(400, 422);
		assertThat(count("weight_capture")).isZero();
	}

	// ---- malformed requests: 400 -------------------------------------------------------------------------

	@ParameterizedTest(name = "{0}")
	@MethodSource("malformedBodies")
	void malformedJsonOrWrongTypesIs400(String name, String body) throws Exception {
		postCapture(body).andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(PROBLEM))
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:malformed-request"));
		assertThat(count("weight_capture")).isZero();
	}

	static Stream<Arguments> malformedBodies() {
		String id = "\"eventId\":\"" + UUID.randomUUID() + "\"";
		String at = "\"capturedAt\":\"2026-01-01T10:00:00Z\"";
		return Stream.of(
				Arguments.of("not JSON", "{"),
				Arguments.of("empty body", ""),
				Arguments.of("eventId is not a UUID", "{\"eventId\":\"nope\",\"weightKg\":1," + at + "}"),
				Arguments.of("weight as a string", "{" + id + ",\"weightKg\":\"27000\"," + at + "}"),
				Arguments.of("weight with a fraction is not truncated", "{" + id + ",\"weightKg\":12000.9," + at + "}"),
				Arguments.of("weight in exponent form", "{" + id + ",\"weightKg\":1e3," + at + "}"),
				Arguments.of("weight as a boolean", "{" + id + ",\"weightKg\":true," + at + "}"),
				Arguments.of("confidence as a string", "{" + id + ",\"weightKg\":1," + at + ",\"plateConfidence\":\"0.87\"}"),
				Arguments.of("a JSON array", "[]"));
	}

	@Test
	void aNumberWhereTheTimestampBelongsIsNeverAnInstant() throws Exception {
		String body = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"weightKg\":1,\"capturedAt\":1767261600}";
		int status = postCapture(body).andReturn().getResponse().getStatus();
		assertThat(status).isIn(400, 422);
		assertThat(count("weight_capture")).isZero();
	}

	@Test
	void aNonJsonContentTypeIs415AsAProblem() throws Exception {
		mvc.perform(post("/api/v1/captures").contentType(MediaType.TEXT_PLAIN)
			.content("hello")
			.header(com.tolsetu.server.security.ApiKeys.HEADER, edgeKey))
			.andExpect(status().isUnsupportedMediaType())
			.andExpect(content().contentTypeCompatibleWith(PROBLEM))
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:unsupported-media-type"));
	}

	// ---- body size ---------------------------------------------------------------------------------------

	@Test
	void anOversizedBodyIs413EvenBeforeAuthentication() throws Exception {
		String huge = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"sourceFrame\":\"" + "a".repeat(9000) + "\"}";
		postCapture(null, huge).andExpect(status().isContentTooLarge())
			.andExpect(content().contentTypeCompatibleWith(PROBLEM))
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:payload-too-large"));
		postCapture(huge).andExpect(status().isContentTooLarge());
		assertThat(count("weight_capture")).isZero();
	}

	@Test
	void aBodyJustUnderTheCapIsStillProcessed() throws Exception {
		// 200-character frame plus padding whitespace up to just below 8192 bytes
		Map<String, String> body = capture(UUID.randomUUID());
		String padded = json(body) + " ".repeat(8000);
		assertThat(padded.length()).isLessThan(8192);
		postCapture(padded).andExpect(status().isCreated());
	}

	/** A tiny local alias so the log test reads clearly without importing the key helper twice. */
	private static final class ApiKeysForTest {

		static String generate() {
			return com.tolsetu.server.security.ApiKeys.generate();
		}

	}

}
