package neon.dev.neonpk.core.sim;

/**
 * One tick of control: the seven key states Minecraft sends in {@code Input}, plus the yaw
 * the player is facing.
 *
 * <p>This is deliberately the same shape as the real packet. Whatever the planner simulates
 * can be handed to the executor and replayed in the game verbatim — there is no second,
 * subtly different notion of "an action" anywhere in the codebase.
 */
public record SimInput(
	boolean forward,
	boolean backward,
	boolean left,
	boolean right,
	boolean jump,
	boolean shift,
	boolean sprint,
	float yaw
) {

	public static SimInput idle(float yaw) {
		return new SimInput(false, false, false, false, false, false, false, yaw);
	}

	public static SimInput of(boolean forward, boolean jump, boolean sprint, float yaw) {
		return new SimInput(forward, false, false, false, jump, false, sprint, yaw);
	}

	public SimInput withYaw(float yaw) {
		return new SimInput(forward, backward, left, right, jump, shift, sprint, yaw);
	}

	public SimInput withJump(boolean jump) {
		return new SimInput(forward, backward, left, right, jump, shift, sprint, yaw);
	}

	/** {@code ClientInput.hasForwardImpulse()}: the forward impulse is strictly positive. */
	public boolean hasForwardImpulse() {
		return forward && !backward;
	}

	/** Mirrors {@code KeyboardInput.calculateImpulse}. */
	public float forwardImpulse() {
		return forward == backward ? 0.0F : (forward ? 1.0F : -1.0F);
	}

	public float leftImpulse() {
		return left == right ? 0.0F : (left ? 1.0F : -1.0F);
	}

	/** A compact key for memoisation and for storing plans; yaw is kept separately. */
	public byte keyBits() {
		int bits = 0;
		if (forward) bits |= 1;
		if (backward) bits |= 2;
		if (left) bits |= 4;
		if (right) bits |= 8;
		if (jump) bits |= 16;
		if (shift) bits |= 32;
		if (sprint) bits |= 64;
		return (byte) bits;
	}

	public static SimInput fromKeyBits(byte bits, float yaw) {
		return new SimInput(
			(bits & 1) != 0,
			(bits & 2) != 0,
			(bits & 4) != 0,
			(bits & 8) != 0,
			(bits & 16) != 0,
			(bits & 32) != 0,
			(bits & 64) != 0,
			yaw
		);
	}
}
