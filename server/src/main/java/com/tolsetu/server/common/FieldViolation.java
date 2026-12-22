package com.tolsetu.server.common;

/** One invalid field of a request, reported in the {@code errors} list of a 422 problem. */
public record FieldViolation(String field, String message) {
}
