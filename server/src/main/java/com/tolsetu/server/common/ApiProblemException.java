package com.tolsetu.server.common;

import org.springframework.http.HttpStatus;

/**
 * A deliberate, client-visible failure: becomes an RFC 9457 problem with {@code type}
 * {@code urn:tolsetu:problem:<slug>}. The message is shown to the client, so it must never carry secrets.
 */
public class ApiProblemException extends RuntimeException {

	private final HttpStatus status;

	private final String slug;

	public ApiProblemException(HttpStatus status, String slug, String detail) {
		super(detail);
		this.status = status;
		this.slug = slug;
	}

	public HttpStatus status() {
		return status;
	}

	public String slug() {
		return slug;
	}

}
