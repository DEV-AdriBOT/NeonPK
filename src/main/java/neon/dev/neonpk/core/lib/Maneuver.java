package neon.dev.neonpk.core.lib;

import neon.dev.neonpk.core.sim.PlayerState;
import neon.dev.neonpk.core.sim.SimInput;

import java.util.ArrayList;
import java.util.List;

/**
 * One move that was found by search and then actually landed, with everything needed to
 * decide whether it applies somewhere else.
 *
 * <p>This is what practice produces and what a server run consumes. It is deliberately not a
 * learned model: it is a recording of inputs plus the exact conditions under which that
 * recording was observed to work. Replaying it anywhere those conditions do not hold would be
 * a guess, so {@link #matches} is strict and the planner falls back to searching.
 *
 * @param entry     the state the player must be in for this to be worth trying
 * @param geometry  the blocks around the move, so it is not reused on different terrain
 * @param keys      the key bits to hold, one entry per tick
 * @param yawOffsets per-tick relative yaw, or original absolute yaw for a {@code :absolute}
 *                  course recording
 * @param margin    how much spare room the landing had, in blocks; bigger is more reliable
 * @param measuredDrift the worst simulation-versus-game drift seen while verifying this, or
 *                  -1 if it has only ever been checked in simulation
 * @param verifiedRuns how many times the real player completed it
 */
public record Maneuver(
	String name,
	Entry entry,
	Geometry geometry,
	byte[] keys,
	float[] yawOffsets,
	double margin,
	double measuredDrift,
	int verifiedRuns
) {

	/** The entry conditions, quantised so that near-identical states match. */
	public record Entry(
		/** Landing position relative to the launch position, in blocks. */
		double dx,
		double dy,
		double dz,
		/** Horizontal speed at launch, blocks per tick. */
		double speed,
		/** Launch velocity direction relative to the launch-to-landing bearing, degrees. */
		double driftAngle,
		boolean onGround,
		boolean sprinting
	) {

		/** How much slack each field gets when matching. Tight on purpose. */
		private static final double POSITION_SLACK = 0.20;
		static final double SPEED_SLACK = 0.02;
		private static final double ANGLE_SLACK = 8.0;

		public static Entry of(PlayerState launch, double landX, double landY, double landZ) {
			double dx = landX - launch.x;
			double dy = landY - launch.y;
			double dz = landZ - launch.z;
			double bearing = Math.toDegrees(Math.atan2(-dx, dz));
			double speed = Math.sqrt(launch.vx * launch.vx + launch.vz * launch.vz);
			double drift = speed < 1.0E-4
				? 0.0
				: wrap(Math.toDegrees(Math.atan2(-launch.vx, launch.vz)) - bearing);
			return new Entry(dx, dy, dz, speed, drift, launch.onGround, launch.sprinting);
		}

		/** Whether {@code other} is close enough that this recording is worth replaying. */
		public boolean accepts(Entry other) {
			// Sprint and groundedness are categorical: a recording made at a sprint simply
			// does not describe what a walking player will do.
			if (onGround != other.onGround || sprinting != other.sprinting) {
				return false;
			}
			return Math.abs(dx - other.dx) <= POSITION_SLACK
				&& Math.abs(dy - other.dy) <= POSITION_SLACK
				&& Math.abs(dz - other.dz) <= POSITION_SLACK
				&& Math.abs(speed - other.speed) <= SPEED_SLACK
				&& Math.abs(wrap(driftAngle - other.driftAngle)) <= ANGLE_SLACK;
		}

		/** The bearing a replay should be rotated onto. */
		public double bearing() {
			return Math.toDegrees(Math.atan2(-dx, dz));
		}

		private static double wrap(double degrees) {
			double d = (degrees + 180.0) % 360.0;
			return (d < 0 ? d + 360.0 : d) - 180.0;
		}
	}

	/** Whether the recorded geometry and entry state both fit {@code candidate}. */
	public boolean matches(Entry candidate, Geometry candidateGeometry) {
		return entry.accepts(candidate) && geometry.sameAs(candidateGeometry);
	}

	public int ticks() {
		return keys.length;
	}

	/** Whether the real player has ever completed this, as opposed to only the simulator. */
	public boolean verifiedInGame() {
		return verifiedRuns > 0;
	}

	/**
	 * Rebuilds the per-tick input for a replay aimed along {@code bearing}.
	 *
	 * <p>Yaw is stored relative to the launch-to-landing bearing, so the same recording
	 * serves a course running north as one running south-east.
	 */
	public List<SimInput> replay(double bearing) {
		List<SimInput> inputs = new ArrayList<>(keys.length);
		boolean absolute = name.startsWith("course-route:") && name.endsWith(":absolute");
		for (int i = 0; i < keys.length; i++) {
			float yaw = absolute ? yawOffsets[i] : (float) (bearing + yawOffsets[i]);
			inputs.add(SimInput.fromKeyBits(keys[i], yaw));
		}
		return inputs;
	}

	/** Prefer verified, high-margin, short manoeuvres — in that order. */
	public double quality() {
		double wholeCourse = name.startsWith("course-route:") ? 2_000.0 : 0.0;
		return wholeCourse + (verifiedInGame() ? 100.0 : 0.0) + margin * 10.0 - ticks() * 0.1;
	}

	public Maneuver withVerification(double drift, int runs, double observedMargin) {
		return new Maneuver(name, entry, geometry, keys, yawOffsets,
			observedMargin, drift, runs);
	}

	@Override
	public String toString() {
		return String.format("%s d=(%.2f %.2f %.2f) v=%.3f %s %dt margin=%.2f %s",
			name, entry.dx(), entry.dy(), entry.dz(), entry.speed(),
			entry.sprinting() ? "sprint" : "walk", ticks(), margin,
			verifiedInGame() ? String.format("verified x%d drift=%.4f", verifiedRuns, measuredDrift)
				: "simulated only");
	}
}
