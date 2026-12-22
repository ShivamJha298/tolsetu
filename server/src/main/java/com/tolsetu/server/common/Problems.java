package com.tolsetu.server.common;

import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** Builds RFC 9457 problem details with one shape everywhere, including responses written by servlet filters. */
public final class Problems {

	public static final String TYPE_PREFIX = "urn:tolsetu:problem:";

	private Problems() {
	}

	public static ProblemDetail of(HttpStatusCode status, String slug, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
		problem.setType(URI.create(TYPE_PREFIX + slug));
		problem.setTitle(title);
		withRequestId(problem);
		return problem;
	}

	/** Adds the current request id (from the logging MDC), so a caller can quote it when reporting a problem. */
	public static void withRequestId(ProblemDetail problem) {
		String id = MDC.get(RequestIdFilter.MDC_KEY);
		if (id != null) {
			problem.setProperty("requestId", id);
		}
	}

	/** True for the generic type Spring gives to the problems it builds itself (null, or {@code about:blank}). */
	public static boolean isDefaultType(ProblemDetail problem) {
		return problem.getType() == null || URI.create("about:blank").equals(problem.getType());
	}

	public static String titleOf(HttpStatusCode status) {
		HttpStatus known = HttpStatus.resolve(status.value());
		return known != null ? known.getReasonPhrase() : "Error";
	}

	/** Writes the problem as {@code application/problem+json} for code that runs outside Spring MVC (filters, security). */
	public static void write(JsonMapper mapper, HttpServletRequest request, HttpServletResponse response,
			ProblemDetail problem) throws IOException {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("type", problem.getType().toString());
		body.put("title", problem.getTitle());
		body.put("status", problem.getStatus());
		body.put("detail", problem.getDetail());
		body.put("instance", request.getRequestURI());
		if (problem.getProperties() != null) {
			body.putAll(problem.getProperties());
		}
		response.setStatus(problem.getStatus());
		response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(mapper.writeValueAsString(body));
	}

}
