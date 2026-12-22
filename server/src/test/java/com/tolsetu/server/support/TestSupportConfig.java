package com.tolsetu.server.support;

import java.time.Instant;

import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Test-only beans: the controllable Clock, and endpoints that fail on purpose to exercise the error handler. */
@TestConfiguration(proxyBeanMethods = false)
public class TestSupportConfig {

	public static final Instant START = Instant.parse("2026-01-01T12:00:00Z");

	@Bean
	@Primary
	MutableClock testClock() {
		return new MutableClock(START);
	}

	// A nested @RestController of a configuration class is registered as a bean by that configuration (no @Bean
	// method, which would add a second one and make the mapping ambiguous). @TestComponent keeps component
	// scanning from registering it in contexts that do not import this configuration.
	@TestComponent
	@RestController
	@RequestMapping("/api/v1/test")
	public static class FailingController {

		private final JdbcClient jdbc;

		FailingController(JdbcClient jdbc) {
			this.jdbc = jdbc;
		}

		@GetMapping("/boom")
		String boom() {
			throw new IllegalStateException("secret internal detail: select * from weight_capture password=hunter2");
		}

		/** Breaks a CHECK constraint that request validation is supposed to prevent. */
		@GetMapping("/check-violation")
		String checkViolation() {
			jdbc.sql("""
					INSERT INTO weight_capture (event_id, weighbridge_id, weight_kg, captured_at, received_at, payload_hash)
					SELECT gen_random_uuid(), id, 0, now(), now(), repeat('a', 64) FROM weighbridge LIMIT 1
					""").update();
			return "unreachable";
		}

		/** Fires a trigger RAISE EXCEPTION (SQLState P0001). */
		@GetMapping("/trigger-violation")
		String triggerViolation() {
			jdbc.sql("UPDATE weight_capture SET weight_kg = weight_kg + 1").update();
			return "unreachable";
		}

	}

}
