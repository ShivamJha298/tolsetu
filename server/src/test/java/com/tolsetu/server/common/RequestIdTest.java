package com.tolsetu.server.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.tolsetu.server.security.ApiKeys;
import com.tolsetu.server.support.ApiTest;
import com.tolsetu.server.support.ApiTestSupport;

import tools.jackson.databind.json.JsonMapper;

/** Every response carries an X-Request-Id, and every problem body repeats it as requestId. */
@ApiTest
class RequestIdTest extends ApiTestSupport {

	private static final String HEADER = "X-Request-Id";

	private final JsonMapper mapper = JsonMapper.builder().build();

	@Test
	void anIdIsGeneratedWhenTheCallerSendsNone() throws Exception {
		String id = mvc.perform(get("/actuator/health")).andReturn().getResponse().getHeader(HEADER);
		assertThat(id).isNotNull();
		assertThat(UUID.fromString(id)).isNotNull();
	}

	@Test
	void aSafeCallerIdIsAcceptedAndEchoed() throws Exception {
		String id = mvc.perform(get("/actuator/health").header(HEADER, "edge-7f3a.run_42"))
			.andReturn()
			.getResponse()
			.getHeader(HEADER);
		assertThat(id).isEqualTo("edge-7f3a.run_42");
	}

	@Test
	void anUnsafeCallerIdIsReplacedNotEchoed() throws Exception {
		for (String bad : new String[] { "has space", "line\nbreak", "a".repeat(65), "semi;colon", "" }) {
			String id = mvc.perform(get("/actuator/health").header(HEADER, bad))
				.andReturn()
				.getResponse()
				.getHeader(HEADER);
			assertThat(id).as("for [%s]", bad.replace("\n", "\\n")).isNotEqualTo(bad);
			assertThat(UUID.fromString(id)).isNotNull();
		}
		String sixtyFour = "a".repeat(64);
		assertThat(mvc.perform(get("/actuator/health").header(HEADER, sixtyFour)).andReturn().getResponse().getHeader(HEADER))
			.isEqualTo(sixtyFour);
	}

	@Test
	void everyProblemStatusRepeatsTheIdInTheBody() throws Exception {
		String id = "problem-check-1";
		// 401 (Spring Security), 404 (MVC), 500 (our handler), 422 (ours), 413 (a filter), 400 (MVC)
		assertBodyId(mvc.perform(get("/api/v1/captures").header(HEADER, id)), 401, id);
		assertBodyId(mvc.perform(get("/api/v1/does-not-exist").header(HEADER, id).with(operator())), 404, id);
		assertBodyId(mvc.perform(get("/api/v1/test/boom").header(HEADER, id).with(operator())), 500, id);
		assertBodyId(postCaptureWithId(id, "{\"eventId\":\"" + UUID.randomUUID()
				+ "\",\"weightKg\":0,\"capturedAt\":\"2026-01-01T10:00:00Z\"}"), 422, id);
		assertBodyId(postCaptureWithId(id, "{\"sourceFrame\":\"" + "a".repeat(9000) + "\"}"), 413, id);
		assertBodyId(postCaptureWithId(id, "{ not json"), 400, id);
	}

	@Test
	void aGeneratedIdIsTheSameInHeaderAndBody() throws Exception {
		MvcResult result = mvc.perform(get("/api/v1/captures")).andReturn();
		String header = result.getResponse().getHeader(HEADER);
		assertThat(mapper.readTree(result.getResponse().getContentAsString()).get("requestId").asString())
			.isEqualTo(header);
	}

	@Test
	void theIdDoesNotLeakIntoTheNextRequestOrTheCallingThread() throws Exception {
		mvc.perform(get("/actuator/health").header(HEADER, "first-request"));
		assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
		String second = mvc.perform(get("/actuator/health")).andReturn().getResponse().getHeader(HEADER);
		assertThat(second).isNotEqualTo("first-request");
	}

	private ResultActions postCaptureWithId(String id, String body) throws Exception {
		return mvc.perform(post("/api/v1/captures").header(HEADER, id)
			.header(ApiKeys.HEADER, edgeKey)
			.contentType(MediaType.APPLICATION_JSON)
			.content(body));
	}

	private void assertBodyId(ResultActions result, int status, String id) throws Exception {
		MvcResult mvcResult = result.andReturn();
		assertThat(mvcResult.getResponse().getStatus()).isEqualTo(status);
		assertThat(mvcResult.getResponse().getHeader(HEADER)).isEqualTo(id);
		assertThat(mapper.readTree(mvcResult.getResponse().getContentAsString()).get("requestId").asString())
			.as("requestId in the %s body", status)
			.isEqualTo(id);
	}

	private static RequestPostProcessor operator() {
		return httpBasic("operator", ApiTest.OPERATOR_PASSWORD);
	}

}
