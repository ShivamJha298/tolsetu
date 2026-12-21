package com.tolsetu.server.schema;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.stream.IntStream;
import javax.sql.DataSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import com.tolsetu.server.TestcontainersConfiguration;

/**
 * Applies V1__init.sql (through Flyway, on postgres:18) and replays docs/schema/V1_smoke_test.sql:
 * every EXPECT-ERROR case must fail with an integrity or trigger error, every other statement must succeed.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class V1SchemaSmokeTest {

	private static final Path DOCS_SCHEMA = Path.of("..", "docs", "schema");
	private static final int EXPECTED_ERROR_CASES = 14;

	@Autowired
	DataSource dataSource;

	@BeforeEach
	void resetData() throws SQLException {
		// TRUNCATE skips row triggers; DELETE is blocked on weight_capture and audit_log.
		try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
			st.execute("TRUNCATE weighbridge RESTART IDENTITY CASCADE");
		}
	}

	@Test
	void smokeScriptBehavesAsDocumented() throws Exception {
		List<String> lines = Files.readAllLines(DOCS_SCHEMA.resolve("V1_smoke_test.sql"));

		SqlScriptRunner.Report report = SqlScriptRunner.run(dataSource, lines);

		assertThat(report.expectedErrorsSeen())
			.containsExactlyElementsOf(IntStream.rangeClosed(1, EXPECTED_ERROR_CASES).boxed().toList());

		// ticket_summary after closing ticket 1: 27000 and 12000 give a net weight of 15000
		assertThat(report.selects().get(0))
			.containsEntry("first_weight_kg", 27000)
			.containsEntry("second_weight_kg", 12000)
			.containsEntry("net_weight_kg", 15000)
			.containsEntry("status", "CLOSED");
		// cancelling a closed ticket keeps closed_at
		assertThat(report.selects().get(1))
			.containsEntry("status", "CANCELLED")
			.containsEntry("kept_closed_at", true);
		assertThat(report.selects()).hasSize(2);
	}

	@Test
	void migrationIsAnUnchangedCopyOfTheSchemaSource() throws IOException {
		String source = normalise(Files.readString(DOCS_SCHEMA.resolve("V1__init.sql")));
		String migration = normalise(Files.readString(
				Path.of("src", "main", "resources", "db", "migration", "V1__init.sql")));

		assertThat(migration).isEqualTo(source);
	}

	private static String normalise(String text) {
		return text.replace("\r\n", "\n");
	}

}
