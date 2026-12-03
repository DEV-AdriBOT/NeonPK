package neon.dev.neonpk.core.sim;

/**
 * Replicas of the few {@code net.minecraft.util.Mth} helpers the movement code touches.
 *
 * <p>These are not conveniences: Minecraft's {@code sin}/{@code cos} read from a 65536-entry
 * lookup table, so they differ from {@link Math#sin} by up to ~1e-4. That error feeds straight
 * into the per-tick velocity, and over a 40-tick jump it is enough to turn a landing into a miss.
 * The simulator must make the same rounding errors the game makes.
 */
public final class SimMath {

	private static final double SIN_SCALE = 10430.378350470453;
	private static final float[] SIN = new float[65536];

	static {
		for (int i = 0; i < SIN.length; i++) {
			SIN[i] = (float) Math.sin(i / SIN_SCALE);
		}
	}

	private SimMath() {
	}

	public static float sin(double radians) {
		return SIN[(int) ((long) (radians * SIN_SCALE) & 65535L)];
	}

	public static float cos(double radians) {
		return SIN[(int) ((long) (radians * SIN_SCALE + 16384.0) & 65535L)];
	}

	public static float sqrt(float x) {
		return (float) Math.sqrt(x);
	}

	public static double clamp(double value, double min, double max) {
		return value < min ? min : Math.min(value, max);
	}

	public static float clamp(float value, float min, float max) {
		return value < min ? min : Math.min(value, max);
	}

	public static float square(float x) {
		return x * x;
	}

	/** {@code Mth.equal}: the tolerance Entity.move uses to decide whether an axis collided. */
	public static boolean equal(double a, double b) {
		return Math.abs(b - a) < 1.0E-5;
	}

	public static int floor(double value) {
		int i = (int) value;
		return value < i ? i - 1 : i;
	}

	/** {@code LivingEntity.computeModifiedFriction} with a modifier of 1.0 is the identity. */
	public static float computeModifiedFriction(float friction, float modifier) {
		return clamp(1.0F - (1.0F - friction) * modifier, 0.0F, 1.0F);
	}
}
