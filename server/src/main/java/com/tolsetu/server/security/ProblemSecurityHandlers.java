package com.tolsetu.server.security;

import org.springframework.http.HttpStatus;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

import com.tolsetu.server.common.Problems;

import tools.jackson.databind.json.JsonMapper;

/** 401 and 403 as RFC 9457 problems, the same shape as every other error. */
final class ProblemSecurityHandlers {

	private ProblemSecurityHandlers() {
	}

	/** @param challenge value of the WWW-Authenticate header, or null for none */
	static AuthenticationEntryPoint entryPoint(JsonMapper mapper, String challenge) {
		return (request, response, ex) -> {
			if (challenge != null) {
				response.setHeader("WWW-Authenticate", challenge);
			}
			Problems.write(mapper, request, response, Problems.of(HttpStatus.UNAUTHORIZED, "unauthorized",
					Problems.titleOf(HttpStatus.UNAUTHORIZED), "Authentication is required with valid credentials"));
		};
	}

	static AccessDeniedHandler accessDenied(JsonMapper mapper) {
		return (request, response, ex) -> Problems.write(mapper, request, response, Problems.of(HttpStatus.FORBIDDEN,
				"forbidden", Problems.titleOf(HttpStatus.FORBIDDEN), "You do not have permission to do this"));
	}

}
