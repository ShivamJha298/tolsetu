package com.tolsetu.server.common;

import java.sql.SQLException;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error leaves the API as an RFC 9457 problem ({@code application/problem+json}) with
 * {@code type = urn:tolsetu:problem:<slug>}. Nothing here echoes SQL, stack traces or request secrets.
 * <p>
 * Request validation mirrors every database CHECK, so a constraint violation reaching the safety net below
 * means a validation gap: it is answered with a 4xx instead of a 500 but logged at ERROR with
 * {@link #SAFETY_NET_MARKER}, and the tests assert that the marker never appears.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

	public static final String SAFETY_NET_MARKER = "DB_SAFETY_NET";

	private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

	@ExceptionHandler(ApiProblemException.class)
	ResponseEntity<Object> handleApiProblem(ApiProblemException ex, WebRequest request) {
		ProblemDetail problem = Problems.of(ex.status(), ex.slug(), Problems.titleOf(ex.status()), ex.getMessage());
		return handleExceptionInternal(ex, problem, new HttpHeaders(), ex.status(), request);
	}

	@ExceptionHandler(RequestValidationException.class)
	ResponseEntity<Object> handleRequestValidation(RequestValidationException ex, WebRequest request) {
		return validationProblem(ex, ex.violations(), request);
	}

	@Override
	protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<FieldViolation> violations = ex.getBindingResult()
			.getFieldErrors()
			.stream()
			.map(error -> new FieldViolation(error.getField(), error.getDefaultMessage()))
			.toList();
		return validationProblem(ex, violations, request);
	}

	@Override
	protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		List<FieldViolation> violations = ex.getParameterValidationResults()
			.stream()
			.flatMap(result -> result.getResolvableErrors()
				.stream()
				.map(error -> new FieldViolation(result.getMethodParameter().getParameterName(),
						error.getDefaultMessage())))
			.toList();
		return validationProblem(ex, violations, request);
	}

	@Override
	protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
			HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
			if (cause instanceof BodyTooLargeException) {
				ProblemDetail problem = Problems.of(HttpStatus.CONTENT_TOO_LARGE, "payload-too-large",
						Problems.titleOf(HttpStatus.CONTENT_TOO_LARGE), "The request body is too large");
				return handleExceptionInternal(ex, problem, new HttpHeaders(), HttpStatus.CONTENT_TOO_LARGE, request);
			}
		}
		ProblemDetail problem = Problems.of(HttpStatus.BAD_REQUEST, "malformed-request",
				Problems.titleOf(HttpStatus.BAD_REQUEST),
				"The request body is not valid JSON or has a field of the wrong type");
		return handleExceptionInternal(ex, problem, headers, HttpStatus.BAD_REQUEST, request);
	}

	/**
	 * Gives every problem the same shape: the problems Spring MVC builds itself (404, 405, 415, ...) get our URN
	 * type, and every problem gets {@code instance} (the request path).
	 */
	@Override
	protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
			HttpStatusCode statusCode, WebRequest request) {
		ResponseEntity<Object> response = super.handleExceptionInternal(ex, body, headers, statusCode, request);
		if (response != null && response.getBody() instanceof ProblemDetail problem) {
			if (Problems.isDefaultType(problem)) {
				problem.setType(java.net.URI.create(Problems.TYPE_PREFIX + slugFor(statusCode)));
			}
			if (problem.getProperties() == null || !problem.getProperties().containsKey("requestId")) {
				Problems.withRequestId(problem);
			}
			if (problem.getInstance() == null && request instanceof ServletWebRequest servlet) {
				problem.setInstance(java.net.URI.create(servlet.getRequest().getRequestURI()));
			}
		}
		return response;
	}

	/** Safety net for database errors that validation should have caught. Never a 500 for a constraint violation. */
	@ExceptionHandler(DataAccessException.class)
	ResponseEntity<Object> handleDataAccess(DataAccessException ex, WebRequest request) {
		if (SqlErrors.isConcurrencyFailure(ex)) {
			return concurrentUpdate(ex, request);
		}
		String sqlState = sqlStateOf(ex);
		if (sqlState != null && (sqlState.startsWith("23") || sqlState.startsWith("22") || sqlState.equals("P0001"))) {
			log.error("{} unhandled database rule violation, SQLState {} (a validation gap): {}", SAFETY_NET_MARKER,
					sqlState, ex.getMostSpecificCause().getClass().getSimpleName());
			boolean conflict = sqlState.equals("23505") || sqlState.equals("P0001") || sqlState.equals("23503");
			HttpStatus status = conflict ? HttpStatus.CONFLICT : HttpStatus.UNPROCESSABLE_CONTENT;
			ProblemDetail problem = Problems.of(status, conflict ? "conflict" : "validation", Problems.titleOf(status),
					conflict ? "The request conflicts with the current state of the data"
							: "The request breaks a data rule");
			return handleExceptionInternal(ex, problem, new HttpHeaders(), status, request);
		}
		return internalError(ex, request);
	}

	@ExceptionHandler(Exception.class)
	ResponseEntity<Object> handleAny(Exception ex, WebRequest request) throws Exception {
		// Spring Security translates these into 401 and 403; do not swallow them into a 500.
		if (ex instanceof AccessDeniedException || ex instanceof AuthenticationException) {
			throw ex;
		}
		if (SqlErrors.isConcurrencyFailure(ex)) {
			return concurrentUpdate(ex, request);
		}
		return internalError(ex, request);
	}

	/** A deadlock or serialization failure that was not retried (or surfaced at commit): the caller may send it again. */
	private ResponseEntity<Object> concurrentUpdate(Exception ex, WebRequest request) {
		log.warn("Concurrent update lost a race (SQLState {})", SqlErrors.state(ex));
		ProblemDetail problem = Problems.of(HttpStatus.CONFLICT, "concurrent-update",
				Problems.titleOf(HttpStatus.CONFLICT), "The request lost a race with another update; send it again");
		return handleExceptionInternal(ex, problem, new HttpHeaders(), HttpStatus.CONFLICT, request);
	}

	private ResponseEntity<Object> internalError(Exception ex, WebRequest request) {
		log.error("Unhandled exception", ex);
		ProblemDetail problem = Problems.of(HttpStatus.INTERNAL_SERVER_ERROR, "internal-error",
				Problems.titleOf(HttpStatus.INTERNAL_SERVER_ERROR), "An unexpected error occurred");
		return handleExceptionInternal(ex, problem, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request);
	}

	private ResponseEntity<Object> validationProblem(Exception ex, List<FieldViolation> violations,
			WebRequest request) {
		ProblemDetail problem = Problems.of(HttpStatus.UNPROCESSABLE_CONTENT, "validation",
				Problems.titleOf(HttpStatus.UNPROCESSABLE_CONTENT),
				"The request has " + violations.size() + " invalid field(s)");
		problem.setProperty("errors", violations);
		return handleExceptionInternal(ex, problem, new HttpHeaders(), HttpStatus.UNPROCESSABLE_CONTENT, request);
	}

	private static String sqlStateOf(Throwable ex) {
		for (Throwable t = ex; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && sql.getSQLState() != null) {
				return sql.getSQLState();
			}
		}
		return null;
	}

	private static String slugFor(HttpStatusCode status) {
		return switch (status.value()) {
			case 400 -> "malformed-request";
			case 401 -> "unauthorized";
			case 403 -> "forbidden";
			case 404 -> "not-found";
			case 405 -> "method-not-allowed";
			case 406 -> "not-acceptable";
			case 413 -> "payload-too-large";
			case 415 -> "unsupported-media-type";
			case 422 -> "validation";
			case 500 -> "internal-error";
			default -> "error";
		};
	}

}
