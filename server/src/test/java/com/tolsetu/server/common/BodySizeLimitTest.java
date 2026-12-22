package com.tolsetu.server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import com.tolsetu.server.TestcontainersConfiguration;
import com.tolsetu.server.security.ApiKeys;
import com.tolsetu.server.support.TestSupportConfig;

/**
 * A chunked body has no Content-Length, so the size is counted as it is read. This runs against a real server
 * because MockMvc cannot produce a genuinely chunked request.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({ TestcontainersConfiguration.class, TestSupportConfig.class })
@TestPropertySource(properties = "tolsetu.security.users.operator-password=operator-test-password")
class BodySizeLimitTest {

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	private HttpResponse<String> postChunked(String key, String body) throws Exception {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/captures"))
			.header("Content-Type", "application/json")
			.header(ApiKeys.HEADER, key)
			// an InputStream publisher has unknown length, so the request is sent chunked
			.POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)))
			.build();
		return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
	}

	private String newKey() {
		jdbc.sql("TRUNCATE weighbridge RESTART IDENTITY CASCADE").update();
		long wb = jdbc.sql("INSERT INTO weighbridge (code, name) VALUES ('WB1', 'WB1') RETURNING id")
			.query(Long.class)
			.single();
		String key = ApiKeys.generate();
		jdbc.sql("INSERT INTO edge_api_key (weighbridge_id, key_hash, label) VALUES (:wb, :h, 't')")
			.param("wb", wb)
			.param("h", ApiKeys.hash(key))
			.update();
		return key;
	}

	@Test
	void anOversizedChunkedBodyIs413AndNothingIsStored() throws Exception {
		String key = newKey();
		String body = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"weightKg\":1,\"capturedAt\":\"2026-01-01T10:00:00Z\","
				+ "\"sourceFrame\":\"" + "a".repeat(20_000) + "\"}";

		HttpResponse<String> response = postChunked(key, body);

		assertThat(response.statusCode()).isEqualTo(413);
		assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/problem+json");
		assertThat(response.body()).contains("urn:tolsetu:problem:payload-too-large");
		assertThat(jdbc.sql("SELECT count(*) FROM weight_capture").query(Long.class).single()).isZero();
	}

	@Test
	void aSmallChunkedBodyIsAccepted() throws Exception {
		String key = newKey();
		String body = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"weightKg\":27000,\"capturedAt\":\"2026-01-01T10:00:00Z\"}";

		HttpResponse<String> response = postChunked(key, body);

		assertThat(response.statusCode()).isEqualTo(201);
		assertThat(jdbc.sql("SELECT count(*) FROM weight_capture").query(Long.class).single()).isEqualTo(1);
	}

}
