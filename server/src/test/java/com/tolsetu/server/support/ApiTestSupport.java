package com.tolsetu.server.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.tolsetu.server.security.ApiKeys;

/** Shared helpers: a clean database per test, a weighbridge with an edge key, and request builders. */
public abstract class ApiTestSupport {

	public static final String DEFAULT_CAPTURED_AT = "2026-01-01T10:00:00.123Z";

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JdbcClient jdbc;

	@Autowired
	protected MutableClock clock;

	protected long weighbridgeId;

	/** The plaintext edge key of {@link #weighbridgeId}; only the test knows it. */
	protected String edgeKey;

	@BeforeEach
	void resetData() {
		// row triggers block DELETE on weight_capture and audit_log, so tests reset with TRUNCATE ... CASCADE
		jdbc.sql("TRUNCATE weighbridge RESTART IDENTITY CASCADE").update();
		clock.set(TestSupportConfig.START);
		weighbridgeId = insertWeighbridge("WB1");
		edgeKey = issueKey(weighbridgeId);
	}

	protected long insertWeighbridge(String code) {
		return jdbc.sql("INSERT INTO weighbridge (code, name) VALUES (:code, :code) RETURNING id")
			.param("code", code)
			.query(Long.class)
			.single();
	}

	/** Creates an active edge key for the weighbridge and returns the plaintext key. */
	protected String issueKey(long weighbridge) {
		String key = ApiKeys.generate();
		jdbc.sql("INSERT INTO edge_api_key (weighbridge_id, key_hash, label) VALUES (:wb, :hash, 'test')")
			.param("wb", weighbridge)
			.param("hash", ApiKeys.hash(key))
			.update();
		return key;
	}

	/** Raw JSON literals keyed by field name; a null value removes the field. Defaults are a typical capture. */
	protected static Map<String, String> capture(UUID eventId) {
		Map<String, String> fields = new LinkedHashMap<>();
		fields.put("eventId", "\"" + eventId + "\"");
		fields.put("weightKg", "27000");
		fields.put("capturedAt", "\"" + DEFAULT_CAPTURED_AT + "\"");
		fields.put("plateDetected", "\"MH12AB1234\"");
		fields.put("plateConfidence", "0.870");
		fields.put("sourceFrame", "\"TEST-FRAME-1\"");
		return fields;
	}

	protected static String json(Map<String, String> fields) {
		return fields.entrySet()
			.stream()
			.filter(e -> e.getValue() != null)
			.map(e -> "\"" + e.getKey() + "\":" + e.getValue())
			.collect(Collectors.joining(",", "{", "}"));
	}

	protected static String json(UUID eventId) {
		return json(capture(eventId));
	}

	protected ResultActions postCapture(String apiKey, String body) throws Exception {
		MockHttpServletRequestBuilder request = post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON)
			.content(body);
		if (apiKey != null) {
			request.header(ApiKeys.HEADER, apiKey);
		}
		return mvc.perform(request);
	}

	protected ResultActions postCapture(String body) throws Exception {
		return postCapture(edgeKey, body);
	}

	protected ResultActions getAsOperator(String path) throws Exception {
		return mvc.perform(get(path).with(httpBasic("operator", ApiTest.OPERATOR_PASSWORD)));
	}

	protected long count(String table) {
		return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
	}

}
