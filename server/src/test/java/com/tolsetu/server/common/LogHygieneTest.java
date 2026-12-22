package com.tolsetu.server.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import com.tolsetu.server.security.ApiKeys;
import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;
import com.tolsetu.server.support.LogCapture;

/**
 * Secrets never reach the log, at DEBUG, across success, repeat, conflict, bad key, bad password and oversized body:
 * the edge key and its hash, every password supplied, and the stored payload hashes.
 */
@ApiTest
class LogHygieneTest extends ApiTestSupport {

	@Autowired
	Environment environment;

	@Test
	void noSecretIsLoggedWhateverTheOutcome() throws Exception {
		String wrongKey = "wrong-key-" + UUID.randomUUID();
		String wrongPassword = "wrong-password-" + UUID.randomUUID();
		UUID id = UUID.randomUUID();
		String body = json(id);
		Map<String, String> otherWeight = capture(id);
		otherWeight.put("weightKg", "27001");

		try (LogCapture logs = new LogCapture()) {
			postCapture(body); // 201
			postCapture(body); // 200
			postCapture(json(otherWeight)); // 409
			postCapture(wrongKey, body); // 401
			postCapture(edgeKey, "{\"sourceFrame\":\"" + "a".repeat(9000) + "\"}"); // 413
			getAsOperator("/api/v1/captures?linked=false"); // 200
			mvc.perform(get("/api/v1/captures").with(httpBasic("operator", wrongPassword))); // 401
			mvc.perform(get("/api/v1/test/boom").with(httpBasic("operator", ApiTest.OPERATOR_PASSWORD))); // 500

			List<String> storedHashes = jdbc.sql("SELECT payload_hash FROM weight_capture").query(String.class).list();
			assertThat(storedHashes).isNotEmpty();

			String log = logs.text();
			assertThat(log).as("the log must not be empty or the test proves nothing").contains("Unhandled exception");
			assertThat(log).doesNotContain(edgeKey)
				.doesNotContain(ApiKeys.hash(edgeKey))
				.doesNotContain(wrongKey)
				.doesNotContain(ApiTest.OPERATOR_PASSWORD)
				.doesNotContain(ApiTest.ADMIN_PASSWORD)
				.doesNotContain(wrongPassword);
			for (String hash : storedHashes) {
				assertThat(log).doesNotContain(hash);
			}
		}
	}

	@Test
	void requestDetailLoggingIsOff() {
		assertThat(environment.getProperty("spring.mvc.log-request-details", Boolean.class, false)).isFalse();
	}

}
