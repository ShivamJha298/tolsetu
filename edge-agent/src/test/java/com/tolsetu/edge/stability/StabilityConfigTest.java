package com.tolsetu.edge.stability;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class StabilityConfigTest {

	private static final Duration SETTLE = Duration.ofSeconds(3);
	private static final Duration RETURN = Duration.ofSeconds(5);
	private static final Duration GRACE = Duration.ofMillis(500);
	private static final Duration STALE = Duration.ofSeconds(5);

	private static StabilityConfig config(int threshold, int tolerance, Duration settle, Duration ret,
			Duration grace, Duration stale, int max) {
		return new StabilityConfig(threshold, tolerance, settle, ret, grace, stale, max);
	}

	@Test
	void aValidConfigIsAccepted() {
		assertThatCode(() -> config(500, 20, SETTLE, RETURN, GRACE, STALE, 200_000)).doesNotThrowAnyException();
	}

	@Test
	void maxWeightAboveTheSchemaLimitIsRejected() {
		assertThatIllegalArgumentException().isThrownBy(() -> config(500, 20, SETTLE, RETURN, GRACE, STALE, 200_001))
			.withMessageContaining("200000");
	}

	@Test
	void maxWeightMustBeAboveTheEmptyThreshold() {
		assertThatIllegalArgumentException().isThrownBy(() -> config(500, 20, SETTLE, RETURN, GRACE, STALE, 500));
		assertThatCode(() -> config(500, 20, SETTLE, RETURN, GRACE, STALE, 501)).doesNotThrowAnyException();
	}

	@Test
	void returnToEmptyDurationMustNotBeShorterThanDropoutGrace() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> config(500, 20, SETTLE, Duration.ofMillis(499), GRACE, STALE, 200_000));
		assertThatCode(() -> config(500, 20, SETTLE, GRACE, GRACE, STALE, 200_000)).doesNotThrowAnyException();
	}

	@Test
	void dropoutGraceMustBeShorterThanSettleDuration() {
		assertThatIllegalArgumentException().isThrownBy(() -> config(500, 20, SETTLE, RETURN, SETTLE, STALE, 200_000));
	}

	@Test
	void negativeThresholdAndToleranceAreRejected() {
		assertThatIllegalArgumentException().isThrownBy(() -> config(-1, 20, SETTLE, RETURN, GRACE, STALE, 200_000));
		assertThatIllegalArgumentException().isThrownBy(() -> config(500, -1, SETTLE, RETURN, GRACE, STALE, 200_000));
	}

	@Test
	void zeroNegativeOrMissingDurationsAreRejected() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> config(500, 20, Duration.ZERO, RETURN, GRACE, STALE, 200_000));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> config(500, 20, SETTLE, RETURN, GRACE, Duration.ofSeconds(-1), 200_000));
		assertThatIllegalArgumentException().isThrownBy(() -> config(500, 20, SETTLE, null, GRACE, STALE, 200_000));
	}

}
