package com.tolsetu.edge.stability;

import static com.tolsetu.edge.stability.Rig.T0;
import static com.tolsetu.edge.stability.StabilityState.CAPTURED;
import static com.tolsetu.edge.stability.StabilityState.EMPTY;
import static com.tolsetu.edge.stability.StabilityState.FAULT;
import static com.tolsetu.edge.stability.StabilityState.SETTLING;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

/**
 * Scenario tests (scripted by {@link SimulatedIndicator}) and boundary tests (absolute millisecond timeline
 * on a {@link Rig}). Defaults: empty threshold 500 kg, tolerance 20 kg, settle 3 s, return-to-empty 5 s,
 * dropout grace 500 ms, stale timeout 5 s. Every scenario starts with 6 s of empty so the detector is armed.
 */
class StabilityDetectorTest {

	private static SimulatedIndicator script() {
		return new SimulatedIndicator(100, 42);
	}

	// ------------------------------------------------------------------ scenarios

	@Test
	void emptyStaysEmpty() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(20_000).play(rig);

		assertThat(events).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		assertThat(rig.detector.armed()).isTrue();
	}

	@Test
	void cleanSettleEmitsOneEvent() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).ramp(0, 27_000, 2_000).hold(27_000, 5, 4_000).play(rig);

		assertThat(events).hasSize(1);
		assertThat(events.get(0).weightKg()).isBetween(26_995, 27_005);
		assertThat(events.get(0).capturedAt()).isEqualTo(rig.at(10_900));
		assertThat(rig.detector.state()).isEqualTo(CAPTURED);
		assertThat(rig.detector.armed()).isFalse();
	}

	@Test
	void jitterWithinToleranceStillSettles() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).hold(27_000, 10, 5_000).play(rig);

		assertThat(events).hasSize(1);
		assertThat(events.get(0).weightKg()).isBetween(26_990, 27_010);
	}

	@Test
	void driftRestartsTheWindowAndNothingIsCapturedUntilTheWeightHolds() {
		Rig rig = new Rig();
		SimulatedIndicator s = script().empty(6_000).hold(27_000, 0, 1_000).drift(27_000, 27_300, 5_000);

		assertThat(s.play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(SETTLING);

		List<CaptureEvent> events = s.hold(27_300, 0, 4_000).play(rig);
		assertThat(events).hasSize(1);
		assertThat(events.get(0).weightKg()).isEqualTo(27_300);
	}

	@Test
	void partialEntryThenTruckLeavesEmitsNothing() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).ramp(0, 20_000, 1_000).hold(20_000, 0, 2_000)
			.ramp(20_000, 0, 1_000).empty(6_000).play(rig);

		assertThat(events).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		assertThat(rig.detector.armed()).isTrue();
	}

	@Test
	void sittingOnTheScaleEmitsOneEventOnly() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).hold(27_000, 0, 60_000).play(rig);

		assertThat(events).hasSize(1);
	}

	@Test
	void secondTruckAfterSustainedEmptyEmitsASecondEvent() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).hold(27_000, 3, 4_000).empty(6_000).hold(12_000, 3, 4_000)
			.play(rig);

		assertThat(events).hasSize(2);
		assertThat(events.get(0).weightKg()).isBetween(26_997, 27_003);
		assertThat(events.get(1).weightKg()).isBetween(11_997, 12_003);
		assertThat(events.get(0).eventId()).isNotEqualTo(events.get(1).eventId());
	}

	@Test
	void secondTruckWithoutPassingThroughEmptyEmitsNothing() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).hold(27_000, 0, 4_000).hold(12_000, 0, 5_000).play(rig);

		assertThat(events).hasSize(1);
		assertThat(rig.detector.state()).isEqualTo(CAPTURED);
	}

	@Test
	void dropoutShorterThanGraceDoesNotResetTheWindow() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).hold(27_000, 0, 2_000).hold(0, 0, 300).hold(27_000, 0, 2_000)
			.play(rig);

		assertThat(events).hasSize(1);
		// the window kept its start at 6000 ms, so it closes 3 s later despite the dropout
		assertThat(events.get(0).capturedAt()).isEqualTo(rig.at(9_000));
	}

	@Test
	void dropoutLongerThanGraceResetsTheWindow() {
		Rig rig = new Rig();
		SimulatedIndicator s = script().empty(6_000).hold(27_000, 0, 2_000).hold(0, 0, 700).hold(27_000, 0, 2_000);

		assertThat(s.play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(SETTLING);

		List<CaptureEvent> events = s.hold(27_000, 0, 1_500).play(rig);
		assertThat(events).hasSize(1);
		assertThat(events.get(0).capturedAt()).isEqualTo(rig.at(11_700));
	}

	@Test
	void staleFeedGoesToFaultViaTickAndRecoversWhenReadingsReturn() {
		Rig rig = new Rig();
		SimulatedIndicator s = script().empty(6_000).silence(6_000);

		assertThat(s.play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(FAULT);
		rig.detector.tick(); // repeated ticks are harmless
		assertThat(rig.detector.state()).isEqualTo(FAULT);

		assertThat(s.empty(500).play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		assertThat(rig.detector.armed()).isTrue();

		assertThat(s.hold(27_000, 0, 4_000).play(rig)).hasSize(1);
	}

	@Test
	void faultWhileCapturedThenSameTruckDoesNotCaptureAgain() {
		Rig rig = new Rig();
		SimulatedIndicator s = script().empty(6_000).hold(27_000, 0, 4_000);
		assertThat(s.play(rig)).hasSize(1);

		s.silence(6_000);
		assertThat(s.play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(FAULT);

		assertThat(s.hold(27_000, 0, 10_000).play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(CAPTURED);
		assertThat(rig.detector.armed()).isFalse();

		// only a sustained return to empty re-arms it
		assertThat(s.empty(6_000).hold(27_000, 0, 4_000).play(rig)).hasSize(1);
	}

	@Test
	void faultWhileSettlingRecoversWithAFreshWindow() {
		Rig rig = new Rig();
		SimulatedIndicator s = script().empty(6_000).hold(27_000, 0, 1_500).silence(6_000);
		assertThat(s.play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(FAULT);

		List<CaptureEvent> events = s.hold(27_000, 0, 4_000).play(rig);
		assertThat(events).hasSize(1);
		// the pre-fault readings are gone: the window starts at the first reading after recovery (13500 ms)
		assertThat(events.get(0).capturedAt()).isEqualTo(rig.at(16_500));
	}

	@Test
	void startupWithATruckOnTheScaleIsNotCapturedUntilItLeaves() {
		Rig rig = new Rig();
		SimulatedIndicator s = script().hold(27_000, 0, 20_000);

		assertThat(s.play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		assertThat(rig.detector.armed()).isFalse();

		assertThat(s.empty(6_000).hold(27_000, 0, 4_000).play(rig)).hasSize(1);
	}

	@Test
	void unarmedStartupOnAnEmptyScaleArmsAfterReturnToEmptyDuration() {
		Rig rig = new Rig();

		rig.read(0, 0);
		rig.read(4_999, 0);
		assertThat(rig.detector.armed()).isFalse();
		rig.read(5_000, 0);
		assertThat(rig.detector.armed()).isTrue();
	}

	@Test
	void deviceStableFalseReadingsDoNotCountTowardAWindow() {
		Rig rig = new Rig();
		SimulatedIndicator s = script().empty(6_000).unstable(27_000, 10_000);

		assertThat(s.play(rig)).isEmpty();
		assertThat(rig.detector.state()).isEqualTo(SETTLING);

		assertThat(s.flap(27_000, 5_000).play(rig)).isEmpty();
		assertThat(s.hold(27_000, 0, 4_000).play(rig)).hasSize(1);
	}

	@Test
	void deviceStableFalseInTheMiddleOfAWindowClearsIt() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		rig.read(8_000, 27_000, false);
		assertThat(rig.read(9_000, 27_000)).isEmpty(); // the old window would have closed here
		assertThat(rig.read(11_999, 27_000)).isEmpty();
		assertThat(rig.read(12_000, 27_000)).isPresent();
	}

	@Test
	void nullDeviceStableMeansUnknownAndIsNeverTreatedAsFalse() {
		Rig unknown = new Rig().armed();
		unknown.read(6_000, 27_000, null);
		assertThat(unknown.read(9_000, 27_000, null)).isPresent();

		Rig stable = new Rig().armed();
		stable.read(6_000, 27_000, true);
		assertThat(stable.read(9_000, 27_000, true)).isPresent();

		Rig unstable = new Rig().armed();
		unstable.read(6_000, 27_000, null);
		assertThat(unstable.read(9_000, 27_000, false)).isEmpty();
	}

	// ------------------------------------------------------------------ invalid input

	@Test
	void negativeWeightIsIgnoredAndChangesNothing() {
		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).hold(27_000, 0, 2_000).glitch(-5).hold(27_000, 0, 3_000)
			.play(rig);

		assertThat(events).hasSize(1);
		assertThat(events.get(0).capturedAt()).isEqualTo(rig.at(9_000));
	}

	@Test
	void invalidReadingsDoNotRefreshStaleness() {
		Rig negative = new Rig().armed();
		for (long t = 5_500; t < 10_000; t += 500) {
			negative.read(t, -1);
			negative.tickAt(t);
		}
		assertThat(negative.detector.state()).isEqualTo(EMPTY);
		negative.tickAt(10_000);
		assertThat(negative.detector.state()).isEqualTo(FAULT);

		Rig tooHeavy = new Rig().armed();
		for (long t = 5_500; t < 10_000; t += 500) {
			tooHeavy.read(t, 250_000);
			tooHeavy.tickAt(t);
		}
		tooHeavy.tickAt(10_000);
		assertThat(tooHeavy.detector.state()).isEqualTo(FAULT);

		Rig outOfOrder = new Rig().armed();
		for (long t = 6_000; t < 10_000; t += 1_000) {
			outOfOrder.clock.set(outOfOrder.at(t));
			outOfOrder.detector.onReading(new Reading(0, outOfOrder.at(1_000), null)); // older than 5000
			outOfOrder.detector.tick();
		}
		assertThat(outOfOrder.detector.state()).isEqualTo(EMPTY);
		outOfOrder.tickAt(10_000);
		assertThat(outOfOrder.detector.state()).isEqualTo(FAULT);
	}

	@Test
	void weightAboveMaxIsInvalidButMaxItselfIsAccepted() {
		Rig atMax = new Rig().armed();
		atMax.read(6_000, 200_000);
		assertThat(atMax.detector.state()).isEqualTo(SETTLING);

		Rig above = new Rig().armed();
		above.read(6_000, 200_001);
		assertThat(above.detector.state()).isEqualTo(EMPTY);
	}

	@Test
	void olderTimestampIsIgnoredAndEqualTimestampIsAccepted() {
		Rig rig = new Rig().armed();
		rig.read(6_000, 27_000);
		rig.readWithoutClock(5_500, 0); // older: would otherwise start a dropout at 5500
		assertThat(rig.read(9_000, 27_000)).isPresent();

		Rig equal = new Rig().armed();
		equal.read(6_000, 0);
		equal.readWithoutClock(6_000, 27_000); // same timestamp: accepted
		assertThat(equal.detector.state()).isEqualTo(SETTLING);
	}

	// ------------------------------------------------------------------ boundaries

	@Test
	void weightEqualToTheEmptyThresholdIsEmpty() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 500);
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		rig.read(7_000, 501);
		assertThat(rig.detector.state()).isEqualTo(SETTLING);
	}

	@Test
	void settleDurationBoundary() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		assertThat(rig.read(8_999, 27_000)).isEmpty();
		assertThat(rig.read(9_000, 27_000)).isPresent();
	}

	@Test
	void rangeEqualToToleranceKeepsTheWindow() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		rig.read(7_000, 27_020); // range 20 == tolerance
		assertThat(rig.read(9_000, 27_000)).isPresent();
	}

	@Test
	void rangeAboveToleranceRestartsTheWindow() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		rig.read(7_000, 27_021); // range 21 > tolerance: restart at 7000
		assertThat(rig.read(9_000, 27_000)).isEmpty(); // range 21 again: restart at 9000
		assertThat(rig.read(11_999, 27_000)).isEmpty();
		assertThat(rig.read(12_000, 27_000)).isPresent();
	}

	@Test
	void readingsAtFirstMinusAndFirstPlusToleranceRestartTheWindow() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		rig.read(6_500, 26_980); // range 20: kept
		rig.read(7_000, 27_020); // range 40 between 26980 and 27020: restart from this reading
		// a distance-from-first rule would have closed the window at 9000; the range rule must not
		assertThat(rig.read(9_000, 27_020)).isEmpty();
		assertThat(rig.read(9_999, 27_020)).isEmpty();
		assertThat(rig.read(10_000, 27_020)).isPresent();
	}

	@Test
	void dropoutGraceBoundary() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		rig.read(7_000, 0);
		rig.read(7_499, 0);
		assertThat(rig.detector.state()).isEqualTo(SETTLING);
		rig.read(7_500, 0);
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		assertThat(rig.detector.armed()).isTrue();
	}

	@Test
	void returnToEmptyBoundaryAndOccupiedReadingResetsTheTimer() {
		Rig rig = new Rig().armed();
		rig.read(6_000, 27_000);
		assertThat(rig.read(9_000, 27_000)).isPresent();

		rig.read(10_000, 0);
		rig.read(14_999, 0);
		assertThat(rig.detector.state()).isEqualTo(CAPTURED);
		rig.read(15_000, 0);
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		assertThat(rig.detector.armed()).isTrue();

		Rig reset = new Rig().armed();
		reset.read(6_000, 27_000);
		reset.read(9_000, 27_000);
		reset.read(10_000, 0);
		reset.read(12_000, 27_000); // weight back: the empty period starts over
		reset.read(12_500, 0);
		reset.read(17_499, 0);
		assertThat(reset.detector.state()).isEqualTo(CAPTURED);
		reset.read(17_500, 0);
		assertThat(reset.detector.state()).isEqualTo(EMPTY);
	}

	@Test
	void staleTimeoutBoundary() {
		Rig rig = new Rig();
		rig.read(1_000, 0);

		rig.tickAt(5_999);
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		rig.tickAt(6_000);
		assertThat(rig.detector.state()).isEqualTo(FAULT);
	}

	@Test
	void aDetectorThatNeverReceivesAReadingGoesToFault() {
		Rig rig = new Rig();

		rig.tickAt(4_999);
		assertThat(rig.detector.state()).isEqualTo(EMPTY);
		rig.tickAt(5_000);
		assertThat(rig.detector.state()).isEqualTo(FAULT);
	}

	// ------------------------------------------------------------------ fault recovery

	@Test
	void faultRecoveryResetsTheEmptyTimerSoSilentTimeNeverCounts() {
		Rig rig = new Rig().armed();
		rig.read(6_000, 27_000);
		rig.read(9_000, 27_000); // captured
		rig.read(10_000, 0); // empty period starts at 10000
		rig.tickAt(15_000); // 5 s of silence: FAULT
		assertThat(rig.detector.state()).isEqualTo(FAULT);

		rig.read(20_000, 0); // first reading after the outage
		assertThat(rig.detector.state()).isEqualTo(CAPTURED);
		assertThat(rig.detector.armed()).isFalse();
		rig.read(24_999, 0);
		assertThat(rig.detector.armed()).isFalse();
		rig.read(25_000, 0);
		assertThat(rig.detector.armed()).isTrue();
	}

	@Test
	void faultRecoveryResetsTheDropoutTimerSoSilentTimeNeverCounts() {
		Rig rig = new Rig().armed();
		rig.read(6_000, 27_000);
		rig.read(7_000, 0); // dropout starts at 7000
		rig.tickAt(12_000); // FAULT
		assertThat(rig.detector.state()).isEqualTo(FAULT);

		rig.read(20_000, 27_000); // resumes as armed EMPTY, then SETTLING
		rig.read(20_100, 0); // a fresh, short dropout: must not be judged against the old one
		assertThat(rig.detector.state()).isEqualTo(SETTLING);
		rig.read(20_200, 27_000);
		assertThat(rig.read(23_000, 27_000)).isPresent();
	}

	// ------------------------------------------------------------------ event contents

	@Test
	void medianOfAnOddWindow() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		rig.read(7_500, 27_010);
		CaptureEvent event = rig.read(9_000, 27_004).orElseThrow();

		assertThat(event.weightKg()).isEqualTo(27_004);
	}

	@Test
	void medianOfAnEvenWindowIsTheFlooredMeanOfTheMiddlePair() {
		Rig rig = new Rig().armed();

		rig.read(6_000, 27_000);
		rig.read(7_000, 27_010);
		rig.read(8_000, 27_002);
		CaptureEvent event = rig.read(9_000, 27_008).orElseThrow();

		assertThat(event.weightKg()).isEqualTo(27_005);
		assertThat(event.capturedAt()).isEqualTo(rig.at(9_000)); // the last reading's timestamp
	}

	@Test
	void eventIdsComeFromTheSupplierAndDefaultIdsAreUnique() {
		AtomicLong counter = new AtomicLong();
		ManualClock clock = new ManualClock(T0);
		StabilityDetector detector = new StabilityDetector(Rig.defaultConfig(), clock,
				() -> new UUID(0, counter.incrementAndGet()));
		detector.onReading(new Reading(0, T0, null));
		detector.onReading(new Reading(0, T0.plusSeconds(5), null));
		detector.onReading(new Reading(27_000, T0.plusSeconds(6), null));
		CaptureEvent event = detector.onReading(new Reading(27_000, T0.plusSeconds(9), null)).orElseThrow();
		assertThat(event.eventId()).isEqualTo(new UUID(0, 1));

		Rig rig = new Rig();
		List<CaptureEvent> events = script().empty(6_000).hold(27_000, 0, 4_000).empty(6_000).hold(27_000, 0, 4_000)
			.play(rig);
		assertThat(events).hasSize(2);
		assertThat(events.get(0).eventId()).isNotEqualTo(events.get(1).eventId());
	}

	@Test
	void windowLogicUsesReadingTimestampsNotTheClock() {
		Rig rig = new Rig();
		rig.readWithoutClock(0, 0);
		rig.readWithoutClock(5_000, 0);
		rig.readWithoutClock(6_000, 27_000);

		assertThat(rig.readWithoutClock(9_000, 27_000)).isPresent();
		rig.detector.tick(); // the clock never moved, so nothing is stale
		assertThat(rig.detector.state()).isEqualTo(CAPTURED);
	}

}
