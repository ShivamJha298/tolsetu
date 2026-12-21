package com.tolsetu.edge.stability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/** Warnings are logged once per episode, never once per reading. */
class StabilityDetectorLoggingTest {

	private Logger logger;
	private ListAppender<ILoggingEvent> appender;

	@BeforeEach
	void attach() {
		logger = (Logger) LoggerFactory.getLogger(StabilityDetector.class);
		appender = new ListAppender<>();
		appender.start();
		logger.addAppender(appender);
	}

	@AfterEach
	void detach() {
		logger.detachAppender(appender);
	}

	private List<ILoggingEvent> warnings() {
		return appender.list.stream().filter(e -> e.getLevel().isGreaterOrEqual(Level.WARN)).toList();
	}

	@Test
	void aThousandInvalidReadingsLogOneWarning() {
		Rig rig = new Rig().armed();
		for (int i = 0; i < 1_000; i++) {
			rig.read(6_000 + i, -1);
		}
		for (int i = 0; i < 1_000; i++) {
			rig.read(8_000 + i, 250_000);
		}

		assertThat(warnings()).hasSize(1);
	}

	@Test
	void aNewRunOfInvalidReadingsAfterAValidOneWarnsAgain() {
		Rig rig = new Rig().armed();
		rig.read(6_000, -1);
		rig.read(6_100, -1);
		rig.read(6_200, 0);
		rig.read(6_300, -1);

		assertThat(warnings()).hasSize(2);
	}

	@Test
	void weightChangeWhileCapturedWarnsOncePerEpisode() {
		Rig rig = new Rig().armed();
		rig.read(6_000, 27_000);
		rig.read(9_000, 27_000); // captured
		for (int i = 0; i < 500; i++) {
			rig.read(10_000 + i * 10L, 12_000); // a different weight, never empty
		}
		assertThat(warnings()).hasSize(1);

		rig.read(20_000, 0);
		rig.read(25_000, 0); // armed again: a new episode
		rig.read(26_000, 27_000);
		rig.read(29_000, 27_000); // captured again
		for (int i = 0; i < 500; i++) {
			rig.read(30_000 + i * 10L, 12_000);
		}
		assertThat(warnings()).hasSize(2);
	}

	@Test
	void aTruckPresentWhileUnarmedWarnsOnce() {
		Rig rig = new Rig();
		for (int i = 0; i < 300; i++) {
			rig.read(i * 100L, 27_000);
		}

		assertThat(warnings()).hasSize(1);
	}

	@Test
	void anOrdinaryWeighingLogsNoWarnings() {
		Rig rig = new Rig();
		script().empty(6_000).hold(27_000, 3, 4_000).empty(6_000).play(rig);

		assertThat(warnings()).isEmpty();
	}

	private static SimulatedIndicator script() {
		return new SimulatedIndicator(100, 7);
	}

}
