package com.tolsetu.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;

/**
 * Every endpoint against every kind of caller. The edge key opens only the edge endpoint, and user logins open
 * only the UI endpoints: neither works on the other's.
 */
@ApiTest
class SecurityMatrixTest extends ApiTestSupport {

	private enum Caller {
		NONE, EDGE_KEY, OPERATOR, ADMIN, WRONG_PASSWORD, UNKNOWN_USER
	}

	private int status(MockHttpServletRequestBuilder request, Caller caller) throws Exception {
		switch (caller) {
			case EDGE_KEY -> request.header(ApiKeys.HEADER, edgeKey);
			case OPERATOR -> request.with(httpBasic("operator", ApiTest.OPERATOR_PASSWORD));
			case ADMIN -> request.with(httpBasic("admin", ApiTest.ADMIN_PASSWORD));
			case WRONG_PASSWORD -> request.with(httpBasic("operator", "not-the-password"));
			case UNKNOWN_USER -> request.with(httpBasic("mallory", "whatever"));
			case NONE -> {
			}
		}
		return mvc.perform(request).andReturn().getResponse().getStatus();
	}

	private UUID existingCapture() throws Exception {
		UUID id = UUID.randomUUID();
		postCapture(json(id));
		return id;
	}

	@Test
	void postCapturesIsForTheEdgeKeyOnly() throws Exception {
		UUID id = UUID.randomUUID();
		String body = json(id);
		assertThat(status(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON).content(body), Caller.NONE)).isEqualTo(401);
		assertThat(status(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON).content(body), Caller.OPERATOR)).isEqualTo(401);
		assertThat(status(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON).content(body), Caller.ADMIN)).isEqualTo(401);
		assertThat(count("weight_capture")).isZero();
		assertThat(status(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON).content(body), Caller.EDGE_KEY)).isEqualTo(201);
	}

	@Test
	void readingCapturesIsForUsersOnly() throws Exception {
		UUID id = existingCapture();
		for (String path : new String[] { "/api/v1/captures", "/api/v1/captures/" + id, "/api/v1/captures?linked=false" }) {
			assertThat(status(get(path), Caller.NONE)).as(path).isEqualTo(401);
			assertThat(status(get(path), Caller.EDGE_KEY)).as(path).isEqualTo(401);
			assertThat(status(get(path), Caller.WRONG_PASSWORD)).as(path).isEqualTo(401);
			assertThat(status(get(path), Caller.UNKNOWN_USER)).as(path).isEqualTo(401);
			assertThat(status(get(path), Caller.OPERATOR)).as(path).isEqualTo(200);
			assertThat(status(get(path), Caller.ADMIN)).as(path).isEqualTo(200);
		}
	}

	@Test
	void otherApiPathsAreNeverOpenToTheEdgeKeyOrAnonymousCallers() throws Exception {
		for (String path : new String[] { "/api/v1/tickets", "/api/v1/tickets/1", "/api/v1/edge/heartbeat" }) {
			assertThat(status(get(path), Caller.NONE)).as(path).isEqualTo(401);
			assertThat(status(get(path), Caller.EDGE_KEY)).as(path).isEqualTo(401);
		}
	}

	@Test
	void onlyHealthIsPublic() throws Exception {
		assertThat(status(get("/actuator/health"), Caller.NONE)).isEqualTo(200);
		assertThat(status(get("/actuator/health"), Caller.EDGE_KEY)).isEqualTo(200);
		assertThat(status(get("/actuator/info"), Caller.NONE)).isEqualTo(401);
		assertThat(status(get("/actuator/info"), Caller.EDGE_KEY)).isEqualTo(401);
		assertThat(status(get("/actuator/info"), Caller.OPERATOR)).isEqualTo(403);
		assertThat(status(get("/actuator/env"), Caller.ADMIN)).isEqualTo(403);
		assertThat(status(get("/anything-else"), Caller.NONE)).isEqualTo(401);
	}

	@Autowired
	ApplicationContext context;

	@Test
	void theDevKeyRunnerIsNotPresentInTheTestProfile() {
		assertThat(context.getBeanNamesForType(DevEdgeKeyProvisioner.class)).isEmpty();
	}

	@Test
	void withNoPasswordsConfiguredNoUserExists() {
		SecurityConfig config = new SecurityConfig();
		var service = config.userDetailsService(new UsersProperties("operator", "", "admin", " "),
				PasswordEncoderFactories.createDelegatingPasswordEncoder());
		assertThatThrownBy(() -> service.loadUserByUsername("operator")).isInstanceOf(UsernameNotFoundException.class);
		assertThatThrownBy(() -> service.loadUserByUsername("admin")).isInstanceOf(UsernameNotFoundException.class);
	}

	@Test
	void configuredPasswordsAreStoredHashedAndNeverPrinted() {
		SecurityConfig config = new SecurityConfig();
		var encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
		var props = new UsersProperties("operator", "s3cret-operator", "admin", "s3cret-admin");
		var user = config.userDetailsService(props, encoder).loadUserByUsername("operator");
		assertThat(user.getPassword()).isNotEqualTo("s3cret-operator").startsWith("{bcrypt}");
		assertThat(user.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_OPERATOR");
		assertThat(props.toString()).doesNotContain("s3cret");
	}

}
