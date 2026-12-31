package com.tolsetu.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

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

	// ---- every endpoint, and a guard that no endpoint can be added without being listed here

	private enum Access {
		EDGE, USERS, ADMIN_ONLY
	}

	private record Endpoint(String key, Access access, Supplier<MockHttpServletRequestBuilder> request) {
	}

	private static MockHttpServletRequestBuilder withJson(MockHttpServletRequestBuilder builder, String body) {
		return builder.contentType(MediaType.APPLICATION_JSON).content(body);
	}

	private List<Endpoint> endpoints() {
		String missingCapture = "/api/v1/captures/" + UUID.randomUUID();
		return List.of(
				new Endpoint("POST /api/v1/captures", Access.EDGE,
						() -> withJson(post("/api/v1/captures"), json(UUID.randomUUID()))),
				new Endpoint("GET /api/v1/captures", Access.USERS, () -> get("/api/v1/captures")),
				new Endpoint("GET /api/v1/captures/{eventId}", Access.USERS, () -> get(missingCapture)),
				new Endpoint("POST /api/v1/captures/{eventId}/confirm", Access.USERS,
						() -> withJson(post(missingCapture + "/confirm"), "{\"vehicleNo\":\"MH12AB1234\"}")),
				new Endpoint("GET /api/v1/tickets", Access.USERS, () -> get("/api/v1/tickets")),
				new Endpoint("GET /api/v1/tickets/stale", Access.ADMIN_ONLY, () -> get("/api/v1/tickets/stale")),
				new Endpoint("GET /api/v1/tickets/{id}", Access.USERS, () -> get("/api/v1/tickets/999999")),
				new Endpoint("PATCH /api/v1/tickets/{id}/vehicle", Access.USERS,
						() -> withJson(patch("/api/v1/tickets/999999/vehicle"),
								"{\"vehicleNo\":\"MH12AB1234\",\"reason\":\"x\",\"version\":0}")),
				new Endpoint("POST /api/v1/tickets/{id}/cancel", Access.ADMIN_ONLY,
						() -> withJson(post("/api/v1/tickets/999999/cancel"), "{\"reason\":\"x\",\"version\":0}")));
	}

	@Test
	void everyEndpointAgainstEveryKindOfCaller() throws Exception {
		for (Endpoint endpoint : endpoints()) {
			String what = endpoint.key();
			assertThat(status(endpoint.request().get(), Caller.NONE)).as(what + " anonymous").isEqualTo(401);
			assertThat(status(endpoint.request().get(), Caller.WRONG_PASSWORD)).as(what + " wrong password")
				.isEqualTo(401);
			assertThat(status(endpoint.request().get(), Caller.UNKNOWN_USER)).as(what + " unknown user").isEqualTo(401);
			switch (endpoint.access()) {
				case EDGE -> {
					assertThat(status(endpoint.request().get(), Caller.OPERATOR)).as(what + " operator").isEqualTo(401);
					assertThat(status(endpoint.request().get(), Caller.ADMIN)).as(what + " admin").isEqualTo(401);
					assertThat(status(endpoint.request().get(), Caller.EDGE_KEY)).as(what + " edge key").isEqualTo(201);
				}
				case USERS -> {
					assertThat(status(endpoint.request().get(), Caller.EDGE_KEY)).as(what + " edge key").isEqualTo(401);
					assertThat(status(endpoint.request().get(), Caller.OPERATOR)).as(what + " operator").isNotIn(401, 403);
					assertThat(status(endpoint.request().get(), Caller.ADMIN)).as(what + " admin").isNotIn(401, 403);
				}
				case ADMIN_ONLY -> {
					assertThat(status(endpoint.request().get(), Caller.EDGE_KEY)).as(what + " edge key").isEqualTo(401);
					assertThat(status(endpoint.request().get(), Caller.OPERATOR)).as(what + " operator").isEqualTo(403);
					assertThat(status(endpoint.request().get(), Caller.ADMIN)).as(what + " admin").isNotIn(401, 403);
				}
			}
		}
	}

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping handlerMapping;

	/** A new endpoint that is not in the matrix above fails here, so its authorisation is never forgotten. */
	@Test
	void everyRegisteredApiEndpointIsInTheMatrix() {
		Set<String> registered = new TreeSet<>();
		handlerMapping.getHandlerMethods().keySet().forEach(info -> {
			for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
				if (pattern.startsWith("/api/v1/") && !pattern.startsWith("/api/v1/test/")) {
					info.getMethodsCondition().getMethods().forEach(method -> registered.add(method + " " + pattern));
				}
			}
		});
		Set<String> listed = new TreeSet<>();
		endpoints().forEach(e -> listed.add(e.key()));
		assertThat(registered).isNotEmpty().isEqualTo(listed);
	}

}
