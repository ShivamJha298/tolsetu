package com.tolsetu.server.common;

import java.util.function.Predicate;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

/**
 * Repeats a whole unit of work (one transaction per attempt) when it fails with a retryable error. It must wrap the
 * transactional call from outside: retrying inside a transaction would reuse a transaction that is already aborted.
 * When the retries are used up the caller gets a 409 {@code concurrent-update}, never a 500.
 */
public final class RetryPolicy {

	/** Pause between attempts; tests pass a no-op. */
	@FunctionalInterface
	public interface Backoff {

		void pause(int attempt);

	}

	private static final Logger log = LoggerFactory.getLogger(RetryPolicy.class);

	private final int retries;

	private final Predicate<Throwable> retryable;

	private final Backoff backoff;

	public RetryPolicy(int retries, Predicate<Throwable> retryable, Backoff backoff) {
		this.retries = retries;
		this.retryable = retryable;
		this.backoff = backoff;
	}

	public <T> T run(String what, Supplier<T> attempt) {
		for (int n = 0;; n++) {
			try {
				return attempt.get();
			}
			catch (RuntimeException ex) {
				if (!retryable.test(ex)) {
					throw ex;
				}
				if (n >= retries) {
					log.warn("{}: giving up after {} attempts (SQLState {})", what, n + 1, SqlErrors.state(ex));
					throw new ApiProblemException(HttpStatus.CONFLICT, "concurrent-update",
							"The request lost a race with another update; send it again");
				}
				log.info("{}: retrying after SQLState {} (attempt {} of {})", what, SqlErrors.state(ex), n + 1,
						retries + 1);
				backoff.pause(n + 1);
			}
		}
	}

}
