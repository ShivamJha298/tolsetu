package com.tolsetu.server.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.tolsetu.server.security.ApiKeys;
import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;
import com.tolsetu.server.support.LogCapture;

/** Every error status has the same RFC 9457 shape, and the 500 never leaks internals. */
@ApiTest
class ProblemDetailTest extends ApiTestSupport {

	private static MockHttpServletRequestBuilder asOperator(MockHttpServletRequestBuilder request) {
		return request.with(httpBasic("operator", ApiTest.OPERATOR_PASSWORD));
	}

	private static void assertProblem(ResultActions result, int status, String slug, String path) throws Exception {
		result.andExpect(status().is(status))
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
			.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:" + slug))
			.andExpect(jsonPath("$.title").isNotEmpty())
			.andExpect(jsonPath("$.status").value(status))
			.andExpect(jsonPath("$.detail").isNotEmpty())
			.andExpect(jsonPath("$.instance").value(path));
	}

	@Test
	void unauthorized401() throws Exception {
		assertProblem(mvc.perform(get("/api/v1/captures")), 401, "unauthorized", "/api/v1/captures");
		assertProblem(mvc.perform(post("/api/v1/captures").contentType(MediaType.APPLICATION_JSON).content("{}")), 401,
				"unauthorized", "/api/v1/captures");
	}

	@Test
	void forbidden403() throws Exception {
		assertProblem(mvc.perform(asOperator(get("/actuator/info"))), 403, "forbidden", "/actuator/info");
	}

	@Test
	void notFound404() throws Exception {
		assertProblem(mvc.perform(asOperator(get("/api/v1/does-not-exist"))), 404, "not-found", "/api/v1/does-not-exist");
		UUID id = UUID.randomUUID();
		assertProblem(mvc.perform(asOperator(get("/api/v1/captures/" + id))), 404, "not-found", "/api/v1/captures/" + id);
	}

	@Test
	void methodNotAllowed405() throws Exception {
		assertProblem(mvc.perform(asOperator(put("/api/v1/captures"))), 405, "method-not-allowed", "/api/v1/captures");
	}

	@Test
	void unsupportedMediaType415() throws Exception {
		assertProblem(mvc.perform(post("/api/v1/captures").contentType(MediaType.TEXT_PLAIN)
			.content("x")
			.header(ApiKeys.HEADER, edgeKey)), 415, "unsupported-media-type", "/api/v1/captures");
	}

	@Test
	void malformed400() throws Exception {
		assertProblem(postCapture("{"), 400, "malformed-request", "/api/v1/captures");
		assertProblem(mvc.perform(asOperator(get("/api/v1/captures/not-a-uuid"))), 400, "malformed-request",
				"/api/v1/captures/not-a-uuid");
	}

	@Test
	void validation422() throws Exception {
		assertProblem(postCapture("{}"), 422, "validation", "/api/v1/captures");
		assertProblem(mvc.perform(asOperator(get("/api/v1/captures?size=101"))), 422, "validation", "/api/v1/captures");
		assertProblem(mvc.perform(asOperator(get("/api/v1/captures?size=0"))), 422, "validation", "/api/v1/captures");
		assertProblem(mvc.perform(asOperator(get("/api/v1/captures?page=-1"))), 422, "validation", "/api/v1/captures");
	}

	@Test
	void unexpectedExceptionIs500WithNoInternalsInTheResponse() throws Exception {
		try (LogCapture logs = new LogCapture()) {
			String body = mvc.perform(asOperator(get("/api/v1/test/boom")))
				.andExpect(status().isInternalServerError())
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:internal-error"))
				.andExpect(jsonPath("$.detail").value("An unexpected error occurred"))
				.andReturn()
				.getResponse()
				.getContentAsString();
			assertThat(body).doesNotContain("hunter2").doesNotContain("select").doesNotContain("IllegalStateException");
			// the cause is in the server log for the operator, not in the response
			assertThat(logs.contains("hunter2")).isTrue();
		}
	}

	@Test
	void aDatabaseCheckViolationBecomes422NotA500AndTheSafetyNetIsLoggedForTheTeam() throws Exception {
		try (LogCapture logs = new LogCapture()) {
			String body = mvc.perform(asOperator(get("/api/v1/test/check-violation")))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:validation"))
				.andReturn()
				.getResponse()
				.getContentAsString();
			assertThat(body).doesNotContain("weight_capture").doesNotContain("constraint").doesNotContain("INSERT");
			assertThat(logs.countOf(ApiExceptionHandler.SAFETY_NET_MARKER)).isEqualTo(1);
		}
	}

	@Test
	void aTriggerRejectionBecomes409NotA500() throws Exception {
		postCapture(json(UUID.randomUUID())).andExpect(status().isCreated());
		try (LogCapture logs = new LogCapture()) {
			String body = mvc.perform(asOperator(get("/api/v1/test/trigger-violation")))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.type").value("urn:tolsetu:problem:conflict"))
				.andReturn()
				.getResponse()
				.getContentAsString();
			assertThat(body).doesNotContain("immutable").doesNotContain("weight_capture");
			assertThat(logs.countOf(ApiExceptionHandler.SAFETY_NET_MARKER)).isEqualTo(1);
		}
	}

}
