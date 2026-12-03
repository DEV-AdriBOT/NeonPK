package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.route.Vec3d;
import neon.dev.neonpk.core.sim.PlayerState;

/**
 * The hand-written heuristic: how long the remaining distance would take at full sprint,
 * plus a floor on the cost of climbing.
 *
 * <p>This is what runs with {@code --no-nn}, and it is also the baseline the trained guide
 * has to beat before it is worth using.
 */
public final class GeometricGuide implements Guide {

	/** Blocks per tick at a full sprint, as the simulator reproduces it. */
	public static final double SPRINT_SPEED = 0.2806;
	/** The most a single jump can gain in height. */
	private static final double JUMP_HEIGHT = 1.2522;
	/** A jump that gains height takes at least this long to get back to standing. */
	private static final double TICKS_PER_CLIMB = 11.0;

	@Override
	public double estimateTicks(PlayerState state, Vec3d goal) {
		double dx = goal.x() - state.x;
		double dz = goal.z() - state.z;
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		double ticks = horizontal / SPRINT_SPEED;

		double dy = goal.y() - state.y;
		if (dy > 0) {
			// Each jump buys at most one jump height, and costs a jump's worth of ticks.
			ticks = Math.max(ticks, Math.ceil(dy / JUMP_HEIGHT) * TICKS_PER_CLIMB);
		}

		return ticks;
	}

	@Override
	public double bias(PlayerState state, Vec3d goal, Primitive primitive) {
		// Prefer moves that point roughly at the goal; discourage spinning in place.
		if (primitive.kind() == Primitive.Kind.HOLD && primitive.keys() == 0) {
			return 2.0;
		}
		return 0.0;
	}

	@Override
	public String describe() {
		return "geometric";
	}
}
