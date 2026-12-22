package com.tolsetu.server.common;

import java.util.List;

/** A request that is well-formed JSON but breaks a business or schema rule: answered with 422. */
public class RequestValidationException extends RuntimeException {

	private final List<FieldViolation> violations;

	public RequestValidationException(List<FieldViolation> violations) {
		super("Request validation failed");
		this.violations = List.copyOf(violations);
	}

	public List<FieldViolation> violations() {
		return violations;
	}

}
