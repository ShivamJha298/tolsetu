package com.tolsetu.server.schema;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import javax.sql.DataSource;

/**
 * Runs a psql-style smoke script over JDBC. Supported: "--" comments, "\echo" lines, ';'-terminated
 * statements and BEGIN ... COMMIT blocks. A "\echo --- EXPECT-ERROR n" line means the next statement
 * (or the whole next transaction block) must fail with an integrity or trigger error.
 * Everything else must succeed. SELECT results are kept in {@link Report#selects()}.
 */
final class SqlScriptRunner {

	record Report(List<Integer> expectedErrorsSeen, List<Map<String, Object>> selects) {
	}

	private SqlScriptRunner() {
	}

	static Report run(DataSource dataSource, List<String> lines) throws SQLException {
		List<Integer> expectedSeen = new ArrayList<>();
		List<Map<String, Object>> selects = new ArrayList<>();
		Integer pendingExpect = null;
		// true when the section after the marker contains a BEGIN block: the expectation then applies
		// to that block, and the statements before it in the section are setup that must succeed
		boolean expectOnBlock = false;
		String echo = "";
		StringBuilder current = new StringBuilder();
		List<String> block = null;

		try (Connection c = dataSource.getConnection()) {
			c.setAutoCommit(true);
			for (int i = 0; i < lines.size(); i++) {
				String line = lines.get(i).strip();
				if (line.isEmpty() || line.startsWith("--")) {
					continue;
				}
				if (line.startsWith("\\echo")) {
					echo = line.substring(5).strip();
					if (echo.contains("EXPECT-ERROR")) {
						pendingExpect = Integer.parseInt(echo.replaceAll(".*EXPECT-ERROR\\s+(\\d+).*", "$1"));
						expectOnBlock = sectionHasBlock(lines, i + 1);
					}
					continue;
				}
				current.append(line).append(' ');
				if (!line.endsWith(";")) {
					continue;
				}
				String sql = current.toString().strip();
				current.setLength(0);
				sql = sql.substring(0, sql.length() - 1).strip();

				if (sql.equalsIgnoreCase("BEGIN")) {
					block = new ArrayList<>();
					continue;
				}
				if (block != null && !sql.equalsIgnoreCase("COMMIT")) {
					block.add(sql);
					continue;
				}
				if (block != null) {
					Integer expect = pendingExpect;
					pendingExpect = null;
					expectOnBlock = false;
					List<String> statements = block;
					block = null;
					execute(c, statements, true, expect, echo, expectedSeen, selects);
					continue;
				}
				Integer expect = expectOnBlock ? null : pendingExpect;
				if (!expectOnBlock) {
					pendingExpect = null;
				}
				execute(c, List.of(sql), false, expect, echo, expectedSeen, selects);
			}
		}
		if (block != null || current.length() > 0) {
			throw new IllegalStateException("Script ended inside an unfinished statement or block");
		}
		return new Report(expectedSeen, selects);
	}

	/** True if a BEGIN statement appears before the next \echo line. */
	private static boolean sectionHasBlock(List<String> lines, int from) {
		for (int i = from; i < lines.size(); i++) {
			String line = lines.get(i).strip();
			if (line.startsWith("\\echo")) {
				return false;
			}
			if (line.equalsIgnoreCase("BEGIN;")) {
				return true;
			}
		}
		return false;
	}

	private static void execute(Connection c, List<String> statements, boolean transaction, Integer expect,
			String echo, List<Integer> expectedSeen, List<Map<String, Object>> selects) throws SQLException {
		try {
			if (transaction) {
				c.setAutoCommit(false);
			}
			try (Statement st = c.createStatement()) {
				for (String sql : statements) {
					if (st.execute(sql)) {
						try (ResultSet rs = st.getResultSet()) {
							while (rs.next()) {
								Map<String, Object> row = new LinkedHashMap<>();
								for (int i = 1; i <= rs.getMetaData().getColumnCount(); i++) {
									row.put(rs.getMetaData().getColumnLabel(i), rs.getObject(i));
								}
								selects.add(row);
							}
						}
					}
				}
			}
			if (transaction) {
				c.commit();
			}
			if (expect != null) {
				throw new AssertionError("EXPECT-ERROR " + expect + " (" + echo + ") succeeded: " + statements);
			}
		}
		catch (SQLException e) {
			if (transaction) {
				c.rollback();
			}
			if (expect == null) {
				throw new AssertionError("Unexpected error in '" + echo + "' " + statements + ": " + e.getMessage(), e);
			}
			String state = e.getSQLState();
			boolean intended = state != null && (state.startsWith("23") || state.equals("P0001"));
			if (!intended) {
				throw new AssertionError("EXPECT-ERROR " + expect + " failed for the wrong reason (SQLState "
						+ state + "): " + e.getMessage(), e);
			}
			expectedSeen.add(expect);
		}
		finally {
			if (transaction) {
				c.setAutoCommit(true);
			}
		}
	}

}
