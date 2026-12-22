package com.tolsetu.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.tolsetu.server.TestcontainersConfiguration;
import com.tolsetu.server.support.LogCapture;
import com.tolsetu.server.support.TestSupportConfig;

/** The dev key runner exists in the dev profile only, stores only a hash, and never logs the key. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import({ TestcontainersConfiguration.class, TestSupportConfig.class })
@TestPropertySource(properties = {
		// application-dev.yaml reads the database password from the environment; the container supplies the real one
		"TOLSETU_DB_PASSWORD=unused",
		"tolsetu.dev.edge-key=dev-test-key-0123456789abcdef0123456789abcdef",
		"tolsetu.dev.weighbridge-code=WBDEV" })
class DevEdgeKeyProvisionerTest {

	private static final String KEY = "dev-test-key-0123456789abcdef0123456789abcdef";

	@Autowired
	DevEdgeKeyProvisioner provisioner;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	MockMvc mvc;

	@Autowired
	ApplicationContext context;

	@BeforeEach
	void provisionAfresh() {
		jdbc.sql("TRUNCATE weighbridge RESTART IDENTITY CASCADE").update();
		provisioner.run(null);
	}

	@Test
	void storesTheHashOfTheKeyNotTheKey() {
		assertThat(jdbc.sql("SELECT key_hash FROM edge_api_key").query(String.class).list())
			.containsExactly(ApiKeys.hash(KEY));
		assertThat(jdbc.sql("SELECT count(*) FROM edge_api_key WHERE key_hash = :k OR label = :k")
			.param("k", KEY)
			.query(Long.class)
			.single()).isZero();
		assertThat(jdbc.sql("SELECT code FROM weighbridge").query(String.class).list()).containsExactly("WBDEV");
	}

	@Test
	void theProvisionedKeyOpensTheEdgeEndpointForThatWeighbridge() throws Exception {
		UUID id = UUID.randomUUID();
		mvc.perform(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON)
			.header(ApiKeys.HEADER, KEY)
			.content("{\"eventId\":\"" + id + "\",\"weightKg\":27000,\"capturedAt\":\"2026-01-01T10:00:00Z\"}"))
			.andExpect(status().isCreated());
		assertThat(jdbc.sql("SELECT w.code FROM weight_capture c JOIN weighbridge w ON w.id = c.weighbridge_id WHERE c.event_id = :id")
			.param("id", id)
			.query(String.class)
			.single()).isEqualTo("WBDEV");
	}

	@Test
	void runningTwiceIsHarmless() {
		provisioner.run(null);
		assertThat(jdbc.sql("SELECT count(*) FROM edge_api_key").query(Long.class).single()).isEqualTo(1);
		assertThat(jdbc.sql("SELECT count(*) FROM weighbridge").query(Long.class).single()).isEqualTo(1);
	}

	@Test
	void neverLogsTheKeyOrItsHash() throws Exception {
		try (LogCapture logs = new LogCapture()) {
			provisioner.run(null);
			mvc.perform(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON)
				.header(ApiKeys.HEADER, KEY)
				.content("{\"eventId\":\"" + UUID.randomUUID() + "\",\"weightKg\":1,\"capturedAt\":\"2026-01-01T10:00:00Z\"}"))
				.andExpect(status().isCreated());

			assertThat(logs.text()).contains("Dev edge key for weighbridge WBDEV");
			assertThat(logs.text()).doesNotContain(KEY).doesNotContain(ApiKeys.hash(KEY));
		}
	}

	@Test
	void aShortKeyIsRefused() {
		assertThatThrownBy(() -> new DevEdgeKeyProvisioner(jdbc, "short", "WBDEV").run(null))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining("short");
	}

	@Test
	void withoutAKeyNothingIsProvisioned() {
		jdbc.sql("TRUNCATE weighbridge RESTART IDENTITY CASCADE").update();
		new DevEdgeKeyProvisioner(jdbc, "", "WBDEV").run(null);
		assertThat(jdbc.sql("SELECT count(*) FROM edge_api_key").query(Long.class).single()).isZero();
	}

	@Test
	void theRunnerIsDevOnlyAndTheDefaultProfilesDoNotHaveIt() {
		assertThat(context.getBeanNamesForType(DevEdgeKeyProvisioner.class)).hasSize(1);
		assertThat(DevEdgeKeyProvisioner.class.getAnnotation(org.springframework.context.annotation.Profile.class).value())
			.containsExactly("dev");
	}

}
