package com.tolsetu.edge.stability;

/** States of the {@link StabilityDetector}. Whether the detector may capture is a separate "armed" flag. */
public enum StabilityState {

	/** Nothing on the scale (or a truck that must not be captured while unarmed). */
	EMPTY,

	/** Weight present; collecting a window of readings that stay within tolerance. */
	SETTLING,

	/** One event was emitted for this occupancy; nothing more is emitted until the scale is empty again. */
	CAPTURED,

	/** No valid reading for too long. The previous situation is remembered for recovery. */
	FAULT

}
