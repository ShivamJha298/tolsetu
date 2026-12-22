package com.tolsetu.server.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.tolsetu.server.TestcontainersConfiguration;
import com.tolsetu.server.security.ApiKeys;
import com.tolsetu.server.support.TestSupportConfig;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The prod profile logs one JSON object per line, with the request id on the lines logged during a request. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("prod")
@ExtendWith(OutputCaptureExtension.class)
@Import({ TestcontainersConfiguration.class, TestSupportConfig.class })
@TestPropertySource(properties = { "tolsetu.security.users.operator-password=operator-prod-test-password" })
class ProdLoggingTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcClient jdbc;

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	void logLinesAreJsonAndCarryTheRequestIdWithoutSecrets(CapturedOutput output) throws Exception {
		String key = ApiKeys.generate();
		jdbc.sql("INSERT INTO weighbridge (code, name) VALUES ('WBPROD', 'WBPROD') ON CONFLICT DO NOTHING").update();
		jdbc.sql("""
				INSERT INTO edge_api_key (weighbridge_id, key_hash, label)
				SELECT id, :hash, 'prod-logging-test' FROM weighbridge WHERE code = 'WBPROD'""")
			.param("hash", ApiKeys.hash(key))
			.update();

		mvc.perform(post("/api/v1/captures").header(ApiKeys.HEADER, key)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"eventId\":\"" + UUID.randomUUID()
					+ "\",\"weightKg\":1000,\"capturedAt\":\"2026-01-01T10:00:00Z\"}"));
		// an unhandled exception is logged at ERROR while the request id is in the MDC
		mvc.perform(get("/api/v1/test/boom").header("X-Request-Id", "prod-log-check")
			.with(httpBasic("operator", "operator-prod-test-password")));

		List<String> jsonLines = output.getAll().lines().filter(line -> line.startsWith("{")).toList();
		assertThat(jsonLines).as("JSON log lines").isNotEmpty();
		for (String line : jsonLines) {
			assertThat(mapper.readTree(line).isObject()).as("valid JSON: " + line).isTrue();
		}
		JsonNode unhandled = jsonLines.stream()
			.map(mapper::readTree)
			.filter(n -> n.toString().contains("Unhandled exception"))
			.findFirst()
			.orElseThrow(() -> new AssertionError("the logged exception is not in the JSON output"));
		assertThat(unhandled.toString()).contains("requestId").contains("prod-log-check");

		assertThat(output.getAll()).doesNotContain(key).doesNotContain(ApiKeys.hash(key));
		assertThat(output.getAll()).doesNotContain("operator-prod-test-password");
	}

}
