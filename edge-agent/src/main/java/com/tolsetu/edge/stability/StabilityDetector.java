package com.tolsetu.edge.stability;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns a stream of {@link Reading}s into at most one {@link CaptureEvent} per occupancy of the scale.
 *
 * <h2>Clock rules</h2>
 * <ul>
 * <li>{@code Reading.at} drives all window, dropout and return-to-empty logic.</li>
 * <li>The injected {@link Clock} is used for staleness only: {@code onReading} records when a valid reading was
 * received, and {@code tick()} compares that with the clock. The clock never influences a window.</li>
 * <li>Readings should be stamped from the same clock that is injected here.</li>
 * </ul>
 *
 * <h2>Arming</h2>
 * The detector always starts unarmed (a truck already on the scale at startup is never captured). It is armed
 * only after the scale stayed empty for {@code returnToEmptyDuration}, or after an armed settling window was
 * abandoned because of a long dropout. A capture unarms it again. FAULT remembers whether the detector was
 * armed, so a truck parked through a cable blip is not captured twice.
 *
 * <h2>Classification</h2>
 * A weight is empty when {@code <= emptyThresholdKg}, otherwise occupied. A window keeps its readings while
 * {@code max - min <= toleranceKg}; a reading that would exceed the range restarts the window from itself.
 * A window with {@code deviceStable == FALSE} is cleared; {@code null} means unknown and is never treated as FALSE.
 *
 * <h2>Invalid input</h2>
 * Negative weights, weights above {@code maxWeightKg} and readings older than the last accepted one are ignored.
 * They do not refresh staleness. A warning is logged once per run of ignored readings, never per reading.
 *
 * <p>All methods are synchronized: the serial reader thread calls {@code onReading}, a scheduler calls
 * {@code tick()}.
 */
public final class StabilityDetector {

	private static final Logger log = LoggerFactory.getLogger(StabilityDetector.class);

	/** Facts about the window that produced the latest capture (a seam for invariant tests). */
	record WindowStats(Duration span, int range, int size) {
	}

	private final StabilityConfig config;
	private final Clock clock;
	private final Supplier<UUID> idSupplier;

	private final List<Reading> window = new ArrayList<>();
	private int windowMin;
	private int windowMax;

	private StabilityState state = StabilityState.EMPTY;
	private boolean armed = false;

	private StabilityState restoreState = StabilityState.EMPTY;
	private boolean restoreArmed = false;

	private Instant lastAcceptedAt;
	private Instant lastReceivedAt;
	private Instant emptySince;
	private Instant dropoutStart;
	private int capturedWeightKg;

	private boolean ignoredWarned;
	private boolean unarmedWarned;
	private boolean capturedWarned;
	private WindowStats lastCaptureWindow;

	public StabilityDetector(StabilityConfig config, Clock clock) {
		this(config, clock, UUID::randomUUID);
	}

	StabilityDetector(StabilityConfig config, Clock clock, Supplier<UUID> idSupplier) {
		this.config = Objects.requireNonNull(config, "config");
		this.clock = Objects.requireNonNull(clock, "clock");
		this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
		// a detector that never receives a reading goes to FAULT after staleTimeout
		this.lastReceivedAt = clock.instant();
	}

	public synchronized Optional<CaptureEvent> onReading(Reading reading) {
		Objects.requireNonNull(reading, "reading");
		if (!accept(reading)) {
			return Optional.empty();
		}
		if (state == StabilityState.FAULT) {
			recover();
		}
		return switch (state) {
			case EMPTY -> onEmpty(reading);
			case SETTLING -> onSettling(reading);
			case CAPTURED -> onCaptured(reading);
			case FAULT -> throw new IllegalStateException("FAULT must have been recovered");
		};
	}

	/**
	 * Staleness check. Never emits. Moves to FAULT when no valid reading was received for
	 * {@code staleTimeout} (measured with the injected clock). Does nothing while already in FAULT.
	 * Call it periodically, for example every quarter of {@code staleTimeout}.
	 */
	public synchronized void tick() {
		if (state == StabilityState.FAULT) {
			return;
		}
		if (atLeast(lastReceivedAt, clock.instant(), config.staleTimeout())) {
			enterFault();
		}
	}

	public synchronized StabilityState state() {
		return state;
	}

	public synchronized boolean armed() {
		return armed;
	}

	synchronized WindowStats lastCaptureWindow() {
		return lastCaptureWindow;
	}

	// ---------------------------------------------------------------- input validation

	private boolean accept(Reading r) {
		String reason = null;
		if (r.weightKg() < 0) {
			reason = "negative weight";
		}
		else if (r.weightKg() > config.maxWeightKg()) {
			reason = "weight above maxWeightKg";
		}
		else if (lastAcceptedAt != null && r.at().isBefore(lastAcceptedAt)) {
			reason = "timestamp older than the last accepted reading";
		}
		if (reason != null) {
			if (!ignoredWarned) {
				ignoredWarned = true;
				log.warn("Ignoring invalid reading ({}); further ignored readings are not logged until a valid one arrives",
						reason);
			}
			return false;
		}
		ignoredWarned = false;
		lastAcceptedAt = r.at();
		lastReceivedAt = clock.instant();
		return true;
	}

	// ---------------------------------------------------------------- state handlers

	private Optional<CaptureEvent> onEmpty(Reading r) {
		if (!armed) {
			if (isEmpty(r)) {
				if (emptySince == null) {
					emptySince = r.at();
				}
				if (atLeast(emptySince, r.at(), config.returnToEmptyDuration())) {
					armed = true;
					emptySince = null;
					unarmedWarned = false;
					log.info("Scale empty for {}: detector armed", config.returnToEmptyDuration());
				}
			}
			else {
				emptySince = null;
				if (!unarmedWarned) {
					unarmedWarned = true;
					log.warn("Weight on the scale while the detector is unarmed; waiting for the scale to empty");
				}
			}
			return Optional.empty();
		}
		if (isEmpty(r)) {
			return Optional.empty();
		}
		state = StabilityState.SETTLING;
		dropoutStart = null;
		clearWindow();
		extendWindow(r);
		return maybeCapture();
	}

	private Optional<CaptureEvent> onSettling(Reading r) {
		if (isEmpty(r)) {
			if (dropoutStart == null) {
				dropoutStart = r.at();
			}
			if (atLeast(dropoutStart, r.at(), config.dropoutGrace())) {
				state = StabilityState.EMPTY;
				armed = true;
				clearWindow();
				dropoutStart = null;
				emptySince = null;
				log.info("Weight gone for {}: settling window dropped", config.dropoutGrace());
			}
			return Optional.empty();
		}
		dropoutStart = null;
		extendWindow(r);
		return maybeCapture();
	}

	private Optional<CaptureEvent> onCaptured(Reading r) {
		if (isEmpty(r)) {
			if (emptySince == null) {
				emptySince = r.at();
			}
			if (atLeast(emptySince, r.at(), config.returnToEmptyDuration())) {
				state = StabilityState.EMPTY;
				armed = true;
				emptySince = null;
				capturedWarned = false;
				log.info("Scale empty for {}: detector armed", config.returnToEmptyDuration());
			}
			return Optional.empty();
		}
		emptySince = null;
		if (!capturedWarned && Math.abs(r.weightKg() - capturedWeightKg) > config.toleranceKg()) {
			capturedWarned = true;
			log.warn("Weight changed while captured without passing through empty; ignored until the scale empties");
		}
		return Optional.empty();
	}

	// ---------------------------------------------------------------- window

	private void extendWindow(Reading r) {
		if (Boolean.FALSE.equals(r.deviceStable())) {
			clearWindow();
			return;
		}
		if (!window.isEmpty()) {
			int min = Math.min(windowMin, r.weightKg());
			int max = Math.max(windowMax, r.weightKg());
			if (max - min > config.toleranceKg()) {
				clearWindow();
			}
		}
		if (window.isEmpty()) {
			windowMin = r.weightKg();
			windowMax = r.weightKg();
		}
		else {
			windowMin = Math.min(windowMin, r.weightKg());
			windowMax = Math.max(windowMax, r.weightKg());
		}
		window.add(r);
	}

	private Optional<CaptureEvent> maybeCapture() {
		if (window.isEmpty()) {
			return Optional.empty();
		}
		Instant first = window.get(0).at();
		Instant last = window.get(window.size() - 1).at();
		if (!atLeast(first, last, config.settleDuration())) {
			return Optional.empty();
		}
		int median = median();
		lastCaptureWindow = new WindowStats(Duration.between(first, last), windowMax - windowMin, window.size());
		CaptureEvent event = new CaptureEvent(idSupplier.get(), median, last);
		state = StabilityState.CAPTURED;
		armed = false;
		capturedWeightKg = median;
		capturedWarned = false;
		clearWindow();
		emptySince = null;
		dropoutStart = null;
		log.info("Captured {} kg from {} readings", median, lastCaptureWindow.size());
		return Optional.of(event);
	}

	private int median() {
		int[] weights = window.stream().mapToInt(Reading::weightKg).sorted().toArray();
		int mid = weights.length / 2;
		if (weights.length % 2 == 1) {
			return weights[mid];
		}
		return (int) Math.floorDiv((long) weights[mid - 1] + weights[mid], 2L);
	}

	private void clearWindow() {
		window.clear();
	}

	// ---------------------------------------------------------------- fault handling

	private void enterFault() {
		if (state == StabilityState.CAPTURED) {
			restoreState = StabilityState.CAPTURED;
			restoreArmed = false;
		}
		else {
			restoreState = StabilityState.EMPTY;
			restoreArmed = armed;
		}
		state = StabilityState.FAULT;
		clearWindow();
		emptySince = null;
		dropoutStart = null;
		log.warn("No valid reading for {}: FAULT (will resume as {}, {})", config.staleTimeout(), restoreState,
				restoreArmed ? "armed" : "unarmed");
	}

	private void recover() {
		state = restoreState;
		armed = restoreArmed;
		clearWindow();
		// silent time must never count toward returnToEmptyDuration or dropoutGrace
		emptySince = null;
		dropoutStart = null;
		log.info("Feed recovered: resuming as {}, {}", state, armed ? "armed" : "unarmed");
	}

	// ---------------------------------------------------------------- helpers

	private boolean isEmpty(Reading r) {
		return r.weightKg() <= config.emptyThresholdKg();
	}

	private static boolean atLeast(Instant from, Instant to, Duration duration) {
		return Duration.between(from, to).compareTo(duration) >= 0;
	}

}
