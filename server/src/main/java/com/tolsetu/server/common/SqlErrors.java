package com.tolsetu.server.common;

import java.sql.SQLException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the PostgreSQL SQLState and constraint name out of whatever exception wrapper reached us (Hibernate, Spring,
 * a commit-time transaction exception). It walks the whole cause chain, so an error raised by a deferred trigger at
 * commit is classified like one raised by a statement. Pure functions, no state.
 */
public final class SqlErrors {

	public static final String UNIQUE_VIOLATION = "23505";

	public static final String DEADLOCK = "40P01";

	public static final String SERIALIZATION_FAILURE = "40001";

	public static final String RAISE_EXCEPTION = "P0001";

	private static final Pattern CONSTRAINT = Pattern.compile("constraint \"([^\"]+)\"");

	private SqlErrors() {
	}

	/** The SQLState of the first database error in the cause chain, or null. */
	public static String state(Throwable ex) {
		for (Throwable t = ex; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && sql.getSQLState() != null) {
				return sql.getSQLState();
			}
		}
		return null;
	}

	/** The constraint named in the database error ({@code violates unique constraint "x"}), or null. */
	public static String constraint(Throwable ex) {
		for (Throwable t = ex; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && sql.getMessage() != null) {
				Matcher m = CONSTRAINT.matcher(sql.getMessage());
				if (m.find()) {
					return m.group(1);
				}
			}
		}
		return null;
	}

	/** Deadlock or serialization failure: the statement lost a race and may succeed if the transaction is repeated. */
	public static boolean isConcurrencyFailure(Throwable ex) {
		String state = state(ex);
		return DEADLOCK.equals(state) || SERIALIZATION_FAILURE.equals(state);
	}

}
