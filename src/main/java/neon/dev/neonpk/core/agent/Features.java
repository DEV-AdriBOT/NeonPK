package neon.dev.neonpk.core.agent;

import neon.dev.neonpk.core.route.Vec3d;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import neon.dev.neonpk.core.sim.PlayerState;
import neon.dev.neonpk.core.sim.SimMath;

/**
 * Turns a player state and its surroundings into the fixed-size vector the network reads.
 *
 * <p>Everything is expressed in the frame of the goal rather than in world coordinates, and
 * heights are relative to the player's feet. That is what lets a network trained on one
 * course be useful on another: a three-block gap to the north looks exactly like a
 * three-block gap to the south-west.
 */
public final class Features {

	/** Width of the square height map sampled around the player. */
	public static final int MAP_SIZE = 7;
	private static final int MAP_RADIUS = MAP_SIZE / 2;
	/** How far up and down the height map looks before clamping. */
	private static final int MAP_VERTICAL_RANGE = 5;

	private static final int MAP_VALUES = MAP_SIZE * MAP_SIZE;
	private static final int SCALAR_VALUES = 11;

	public static final int SIZE = MAP_VALUES + SCALAR_VALUES;

	private Features() {
	}

	/**
	 * Fills {@code out} with {@link #SIZE} values, all roughly in [-1, 1].
	 *
	 * <p>The height map is sampled along the direction of travel: the +z axis of the sample
	 * grid points at the goal.
	 */
	public static void extract(PlayerState state, Vec3d goal, BlockGrid grid, double[] out) {
		double dx = goal.x() - state.x;
		double dz = goal.z() - state.z;
		double horizontal = Math.sqrt(dx * dx + dz * dz);

		// Unit vector toward the goal, and the one at right angles to it.
		double forwardX;
		double forwardZ;
		if (horizontal < 1.0E-6) {
			forwardX = 0.0;
			forwardZ = 1.0;
		} else {
			forwardX = dx / horizontal;
			forwardZ = dz / horizontal;
		}
		double sideX = -forwardZ;
		double sideZ = forwardX;

		int at = 0;

		// --- local terrain, as surface heights relative to the feet
		int feetY = SimMath.floor(state.y);
		for (int row = -MAP_RADIUS; row <= MAP_RADIUS; row++) {
			for (int column = -MAP_RADIUS; column <= MAP_RADIUS; column++) {
				double worldX = state.x + forwardX * row + sideX * column;
				double worldZ = state.z + forwardZ * row + sideZ * column;
				int blockX = SimMath.floor(worldX);
				int blockZ = SimMath.floor(worldZ);
				out[at++] = surfaceHeight(grid, blockX, feetY, blockZ);
			}
		}

		// --- where the goal is, in the goal's own frame
		out[at++] = clamp(horizontal / 16.0);
		out[at++] = clamp((goal.y() - state.y) / 8.0);
		// A second, finer reading of the distance: parkour decisions are made at short range.
		out[at++] = clamp(horizontal / 4.0);

		// --- velocity, split into "toward the goal" and "sideways"
		double speedForward = state.vx * forwardX + state.vz * forwardZ;
		double speedSide = state.vx * sideX + state.vz * sideZ;
		out[at++] = clamp(speedForward / 0.3);
		out[at++] = clamp(speedSide / 0.3);
		out[at++] = clamp(state.vy / 0.5);

		// --- how we are standing
		out[at++] = state.onGround ? 1.0 : -1.0;
		out[at++] = state.sprinting ? 1.0 : -1.0;
		out[at++] = state.crouching ? 1.0 : -1.0;
		out[at++] = clamp(state.fallDistance / 8.0);

		// --- how far off the direction we are facing is from the goal
		float yawToGoal = (float) Math.toDegrees(Math.atan2(-dx, dz));
		double yawError = Math.toRadians(wrapDegrees(state.yaw - yawToGoal));
		out[at++] = Math.sin(yawError);

		if (at != SIZE) {
			throw new IllegalStateException("feature count drifted: wrote " + at + " of " + SIZE);
		}
	}

	/**
	 * The height of the first surface at or below {@code fromY} in a column, relative to
	 * {@code fromY} and scaled into [-1, 1]. Returns -1 for a bottomless column.
	 */
	private static double surfaceHeight(BlockGrid grid, int blockX, int fromY, int blockZ) {
		for (int y = fromY + MAP_VERTICAL_RANGE; y >= fromY - MAP_VERTICAL_RANGE; y--) {
			BlockProps props = grid.at(blockX, y, blockZ);
			if (!props.hasCollision()) {
				continue;
			}
			if (props.isDangerous()) {
				// Mark hazards as unambiguously bad rather than as a surface to aim for.
				return -1.0;
			}
			// A block at y has its surface at y+1.
			return clamp((double) (y + 1 - fromY) / MAP_VERTICAL_RANGE);
		}
		return -1.0;
	}

	private static double clamp(double value) {
		return value < -1.0 ? -1.0 : Math.min(value, 1.0);
	}

	private static double wrapDegrees(double degrees) {
		double wrapped = degrees % 360.0;
		if (wrapped >= 180.0) {
			wrapped -= 360.0;
		}
		if (wrapped < -180.0) {
			wrapped += 360.0;
		}
		return wrapped;
	}
}
