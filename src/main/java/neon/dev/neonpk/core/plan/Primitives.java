package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.plan.Primitive.Kind;

import java.util.ArrayList;
import java.util.List;

/**
 * The move catalogue the search expands, assembled once per run from the flags.
 *
 * <p>The yaw offsets are relative to whichever direction the goal is in, so the same
 * catalogue works regardless of which way the course runs. Jumps come in several flavours
 * because real parkour does: a straight sprint jump, a diagonal one for extra reach, a
 * standing jump for stepping up, and a jump that sneaks on the way down so the landing does
 * not overshoot a one-block pillar.
 */
public final class Primitives {

	private static final byte NONE = 0;

	private Primitives() {
	}

	public static List<Primitive> forFlags(Flags flags) {
		List<Primitive> out = new ArrayList<>();

		// Hold jump across the transfer so entering a ladder can boost immediately,
		// before a descending player slips out of its bottom on the next tick.
		for (float offset : new float[] {0, -15, 15}) {
			byte grab = (byte) (Primitive.FORWARD | Primitive.JUMP_KEY);
			add(out, "jump-grab", grab, grab, offset, 0, Kind.JUMP, true);
			if (flags.allowSprint) {
				byte sprintGrab = (byte) (grab | Primitive.SPRINT);
				add(out, "sprintjump-grab", sprintGrab, sprintGrab, offset, 0, Kind.JUMP, true);
			}
		}

		// ---- jumps first: the search tries them in order, and jumps are what makes progress
		float[] jumpOffsets = flags.objective == Flags.Objective.SPEED
			? new float[] { 0, -15, 15, -30, 30, -45, 45 }
			: new float[] { 0, -10, 10, -20, 20, -30, 30, -45, 45 };

		if (flags.allowSprint) {
			for (float offset : jumpOffsets) {
				add(out, "sprintjump", (byte) (Primitive.FORWARD | Primitive.SPRINT),
					(byte) (Primitive.FORWARD | Primitive.SPRINT | Primitive.JUMP_KEY),
					offset, 0, Kind.JUMP, true);
				add(out, "sprintjump-fixed", (byte) (Primitive.FORWARD | Primitive.SPRINT),
					(byte) (Primitive.FORWARD | Primitive.SPRINT | Primitive.JUMP_KEY),
					offset, 0, Kind.JUMP, false);
			}

			// Diagonal launches reach marginally further, because a two-key input vector is
			// scaled to the unit square rather than the unit circle.
			for (float offset : new float[] { -30, 0, 30 }) {
				add(out, "sprintjump-left",
					(byte) (Primitive.FORWARD | Primitive.LEFT | Primitive.SPRINT),
					(byte) (Primitive.FORWARD | Primitive.LEFT | Primitive.SPRINT | Primitive.JUMP_KEY),
					offset, 0, Kind.JUMP, true);
				add(out, "sprintjump-right",
					(byte) (Primitive.FORWARD | Primitive.RIGHT | Primitive.SPRINT),
					(byte) (Primitive.FORWARD | Primitive.RIGHT | Primitive.SPRINT | Primitive.JUMP_KEY),
					offset, 0, Kind.JUMP, true);
			}

			if (flags.allowSneak) {
				// Sneaking mid-air kills most of the air control, which is exactly what you
				// want when landing on a single block.
				for (float offset : new float[] { -15, 0, 15 }) {
					add(out, "sprintjump-sneakland",
						(byte) (Primitive.FORWARD | Primitive.SHIFT),
						(byte) (Primitive.FORWARD | Primitive.SPRINT | Primitive.JUMP_KEY),
						offset, 0, Kind.JUMP, true);
				}
			}
		}

		for (float offset : new float[] { 0, -20, 20, -40, 40 }) {
			add(out, "walkjump", Primitive.FORWARD,
				(byte) (Primitive.FORWARD | Primitive.JUMP_KEY),
				offset, 0, Kind.JUMP, true);
		}

		// Straight up, for stepping onto something a block higher.
		add(out, "standjump", NONE, Primitive.JUMP_KEY, 0, 0, Kind.JUMP, false);
		// Backwards hop, occasionally the only way to reposition on a tight ledge.
		add(out, "backjump", Primitive.BACKWARD,
			(byte) (Primitive.BACKWARD | Primitive.JUMP_KEY), 0, 0, Kind.JUMP, false);

		// Try takeoff timings as whole edges. A short approach can be essential on
		// ice or a narrow platform, but separately ranked walking nodes lose that
		// connection between approach speed and the jump it enables.
		for (int runUp : new int[] {1, 2, 3, 4, 6, 8}) {
			for (float angle : new float[] {0, -15, 15}) {
				byte forward = flags.allowSprint
					? (byte) (Primitive.FORWARD | Primitive.SPRINT) : Primitive.FORWARD;
				byte launch = (byte) (forward | Primitive.JUMP_KEY);
				out.add(new Primitive("run-up+jump", forward, launch, angle, 0, Kind.JUMP, true, runUp));
				out.add(new Primitive("run-up+grab", launch, launch, angle, 0, Kind.JUMP, true, runUp));
			}
		}

		// On a wall post, sprinting throughout the approach can leave the support
		// between two takeoff timings. Walk first, then sprint to the lip and
		// straighten at takeoff; keep the approach and transfer in one search edge.
		if (flags.allowSprint) {
			for (int runUp : new int[] {5, 6, 7}) {
				for (float angle : new float[] {0, -15, 15, -30, 30}) {
					byte sprint = (byte) (Primitive.FORWARD | Primitive.SPRINT);
					out.add(new Primitive("ledge-jump", sprint,
						(byte) (sprint | Primitive.JUMP_KEY), angle, 0, Kind.JUMP, true, runUp,
						new Primitive.AirPhase(120, sprint, 0)));
				}
			}
		}

		// Treat each timing as one search edge; changing keys in flight need not
		// introduce one A* node per tick. The names describe the inputs, not a
		// guarantee that a historical strategy works on modern physics.
		for (int delay : new int[] {0, 1, 2}) {
			out.add(new Primitive("jump-then-forward", Primitive.FORWARD, Primitive.JUMP_KEY,
				0, 0, Kind.JUMP, true, 0, new Primitive.AirPhase(delay, NONE, 0)));
		}
		byte forward = flags.allowSprint
			? (byte) (Primitive.FORWARD | Primitive.SPRINT) : Primitive.FORWARD;
		byte launch = (byte) (forward | Primitive.JUMP_KEY);
		for (int turnTick : new int[] {2, 4, 6}) {
			for (float away : new float[] {-45, 45}) {
				out.add(new Primitive("arc-jump", forward, launch, 0, 0, Kind.JUMP, true,
					0, new Primitive.AirPhase(turnTick, forward, away)));
			}
			out.add(new Primitive("jump-then-brake", Primitive.BACKWARD, launch, 0,
				0, Kind.JUMP, true, 0, new Primitive.AirPhase(turnTick, forward, 0)));
		}

		// ---- ground movement
		for (int ticks : new int[] { 1, 2, 4, 8 }) {
			for (float offset : new float[] { 0, -30, 30, -60, 60, -90, 90 }) {
				if (flags.allowSprint) {
					add(out, "sprint", (byte) (Primitive.FORWARD | Primitive.SPRINT), (byte) 0,
						offset, ticks, Kind.HOLD, true);
				}
				add(out, "walk", Primitive.FORWARD, (byte) 0, offset, ticks, Kind.HOLD, true);
			}
		}

		if (flags.allowSneak) {
			for (int ticks : new int[] { 1, 2, 4 }) {
				for (float offset : new float[] { 0, -30, 30 }) {
					add(out, "sneak", (byte) (Primitive.FORWARD | Primitive.SHIFT), (byte) 0,
						offset, ticks, Kind.HOLD, true);
				}
			}
		}

		// ---- momentum preparation
		// A hard jump often needs a run-up rather than the straight line between two
		// checkpoints: back off the ledge, turn round, and come at it with speed. Without
		// these the search can only ever approach a gap from wherever it happens to stand,
		// and a four-block jump from a standstill is not possible at all.
		for (int ticks : new int[] { 2, 4, 8 }) {
			// Walking away from the goal to make room for a run-up. Yaw still tracks the
			// goal, so "backward" is genuinely retreating from it.
			add(out, "backoff", Primitive.BACKWARD, (byte) 0, 0, ticks, Kind.HOLD, true);
			if (flags.allowSprint) {
				// Turning right round and sprinting away, which is how you gain the most
				// room on a short platform.
				add(out, "runup", (byte) (Primitive.FORWARD | Primitive.SPRINT), (byte) 0,
					180, ticks, Kind.HOLD, true);
			}
			// Sidestepping, for lining up a jump whose landing is off the direct line.
			add(out, "strafe-left", Primitive.LEFT, (byte) 0, 0, ticks, Kind.HOLD, true);
			add(out, "strafe-right", Primitive.RIGHT, (byte) 0, 0, ticks, Kind.HOLD, true);
		}

		// Letting go: needed to bleed off speed before a short jump, and to wait out a tick.
		for (int ticks : new int[] { 1, 2, 4 }) {
			add(out, "coast", NONE, (byte) 0, 0, ticks, Kind.HOLD, false);
		}

		// Holding jump requests upward movement even without a wall collision.
		for (int ticks : new int[] {4, 8, 16}) {
			add(out, "climb-up", Primitive.JUMP_KEY, Primitive.JUMP_KEY, 0, ticks, Kind.CLIMB, false);
			byte forwardJump = (byte) (Primitive.FORWARD | Primitive.JUMP_KEY);
			add(out, "climb-exit", forwardJump, forwardJump, 0, ticks, Kind.CLIMB, true);
		}
		// The shortest way to the next checkpoint may start by climbing onto
		// the current ladder's backing block, not by steering straight for it.
		for (int ticks : new int[] {2, 6, 12}) {
			byte boost = (byte) (Primitive.FORWARD | Primitive.JUMP_KEY);
			for (float angle : new float[] {0, -45, 45, -90, 90, -135, 135, 180}) {
				add(out, "climb-line", boost, boost, angle, ticks, Kind.CLIMB, false);
			}
			for (float heading : new float[] {0, 90, 180, -90}) {
				add(out, "climb-face", boost, boost, heading, ticks, Kind.CLIMB_FACE, false);
			}
		}
		// Traverse a horizontal ladder band without continually climbing out
		// of it. Absolute headings keep the player parallel to the wall.
		for (int ticks : new int[] {4, 8, 16, 32, 64, 96}) {
			for (float heading : new float[] {0, 90, 180, -90}) {
				if (flags.allowSneak) {
					byte shimmy = (byte) (Primitive.FORWARD | Primitive.SHIFT);
					add(out, "ladder-shimmy", shimmy, shimmy, heading, ticks, Kind.CLIMB_FACE, false);
				}
				if (ticks <= 32) {
					add(out, "ladder-traverse", Primitive.FORWARD, Primitive.FORWARD,
						heading, ticks, Kind.CLIMB_FACE, false);
					if (flags.allowSprint) {
						byte exit = (byte) (Primitive.FORWARD | Primitive.SPRINT | Primitive.JUMP_KEY);
						add(out, "ladder-sprint-exit", exit, exit, heading, ticks, Kind.CLIMB_FACE, false);
					}
				}
			}
		}
		return List.copyOf(out);
	}

	private static void add(List<Primitive> out, String name, byte keys, byte launchKeys,
	                        float yawOffset, int ticks, Kind kind, boolean trackGoal) {
		// A HOLD move's first tick is no different from the rest.
		byte launch = kind == Kind.HOLD ? keys : launchKeys;
		out.add(new Primitive(name, keys, launch, yawOffset, ticks, kind, trackGoal));
	}
}
