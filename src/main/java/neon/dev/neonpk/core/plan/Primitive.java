package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.sim.SimInput;

/**
 * A multi-tick move the search treats as one step.
 *
 * <p>Searching one tick at a time would be hopeless: a four-block jump is 25 ticks deep and
 * the branching factor is 128. Parkour is naturally made of whole moves — "sprint jump and
 * hold forward until you land" — so the search expands those instead, which collapses a jump
 * into a single edge.
 *
 * @param keys      the keys held for the body of the move
 * @param launchKeys the keys for the first tick (a jump press, usually)
 * @param yawOffset degrees added to the direction of the goal
 * @param ticks     how long a {@link Kind#HOLD} runs
 * @param kind      whether the move runs for a fixed time or until the player lands
 * @param trackGoal whether the yaw is recomputed toward the goal every tick
 * @param runUpTicks how many grounded approach ticks precede the launch
 */
public record Primitive(
	String name,
	byte keys,
	byte launchKeys,
	float yawOffset,
	int ticks,
	Kind kind,
	boolean trackGoal,
	int runUpTicks
) {
	public Primitive(String name, byte keys, byte launchKeys, float yawOffset, int ticks,
	                 Kind kind, boolean trackGoal) {
		this(name, keys, launchKeys, yawOffset, ticks, kind, trackGoal, 0);
	}

	public enum Kind {
		/** Hold the keys for a fixed number of ticks. */
		HOLD,
		/** Press jump, then hold until the player is back on the ground. */
		JUMP,
		/** Hold climb input for a bounded segment starting on a climbable block. */
		CLIMB
	}

	public static final byte FORWARD = 1;
	public static final byte BACKWARD = 2;
	public static final byte LEFT = 4;
	public static final byte RIGHT = 8;
	public static final byte JUMP_KEY = 16;
	public static final byte SHIFT = 32;
	public static final byte SPRINT = 64;

	public SimInput input(float yaw, boolean first) {
		return SimInput.fromKeyBits(first ? launchKeys : keys, yaw);
	}

	public boolean usesSprint() {
		return (keys & SPRINT) != 0 || (launchKeys & SPRINT) != 0;
	}

	public boolean usesSneak() {
		return (keys & SHIFT) != 0 || (launchKeys & SHIFT) != 0;
	}

	public boolean isJump() {
		return kind == Kind.JUMP;
	}

	@Override
	public String toString() {
		return name + (yawOffset == 0 ? "" : String.format("@%+.0f", yawOffset));
	}
}
