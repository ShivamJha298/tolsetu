package com.tolsetu.edge.stability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The shipped application.yaml must bind and validate, and the detector must start unarmed. */
@SpringBootTest
class StabilityBindingTest {

	@Autowired
	StabilityConfig config;

	@Autowired
	StabilityDetector detector;

	@Test
	void applicationYamlBindsAndTheDetectorStartsUnarmed() {
		assertThat(config.emptyThresholdKg()).isEqualTo(500);
		assertThat(config.toleranceKg()).isEqualTo(20);
		assertThat(config.settleDuration()).isEqualTo(Duration.ofSeconds(3));
		assertThat(config.returnToEmptyDuration()).isEqualTo(Duration.ofSeconds(5));
		assertThat(config.dropoutGrace()).isEqualTo(Duration.ofMillis(500));
		assertThat(config.staleTimeout()).isEqualTo(Duration.ofSeconds(5));
		assertThat(config.maxWeightKg()).isEqualTo(200_000);
		assertThat(detector.state()).isEqualTo(StabilityState.EMPTY);
		assertThat(detector.armed()).isFalse();
	}

}
