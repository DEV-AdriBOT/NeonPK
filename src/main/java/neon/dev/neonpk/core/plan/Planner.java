package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.route.Vec3d;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import neon.dev.neonpk.core.sim.SimInput;
import neon.dev.neonpk.core.sim.SimMath;
import neon.dev.neonpk.core.util.LongHashSet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Finds a route by searching over simulated moves, one checkpoint at a time.
 *
 * <p>Weighted A* over {@link Primitive}s, where the cost is simply elapsed ticks (plus
 * whatever the flags say about damage and safety) and every edge is a real simulated move.
 * Because the state carried between legs includes velocity, momentum is preserved across
 * checkpoints — the bot does not come to a halt at each one.
 *
 * <p>The search never trusts the guide about feasibility, only about ordering, so a plan it
 * returns is always one the simulator agrees works.
 */
public final class Planner {

	/** Longest a single jump or fall may take before the move is abandoned. */
	private static final int MAX_AIR_TICKS = 120;

	/**
	 * Set to watch the search expand, node by node. Off in normal use; this exists because
	 * "why did it not find the obvious route" is otherwise impossible to answer.
	 */
	public static volatile java.util.function.Consumer<String> TRACE;

	private final PlayerSim sim;
	private final BlockGrid grid;
	private final Flags flags;
	private final Guide guide;
	private final List<Primitive> primitives;
	private final double damageAllowance;

	private volatile boolean cancelled;

	public Planner(PlayerSim sim, Flags flags, Guide guide) {
		this.sim = sim;
		this.grid = sim.grid();
		this.flags = flags;
		this.guide = guide;
		this.primitives = Primitives.forFlags(flags);
		this.damageAllowance = flags.noFallDamage
			? Double.MAX_VALUE
			: Math.max(0.0, Math.floor(flags.maxFall - PlayerSim.SAFE_FALL_DISTANCE + 1.0E-6));
	}

	/** Asks the search to stop; it returns a failed plan shortly after. */
	public void cancel() {
		cancelled = true;
	}

	public List<Primitive> primitives() {
		return primitives;
	}

	// ------------------------------------------------------------------- plan

	public Plan plan(PlayerState start, List<Checkpoint> checkpoints) {
		long startedAt = System.nanoTime();
		long nodes = 0;

		if (checkpoints.isEmpty()) {
			return Plan.failed(0, 0, 0, "no checkpoints marked");
		}

		List<SimInput> inputs = new ArrayList<>();
		List<PlayerState> states = new ArrayList<>();
		int[] checkpointTicks = new int[checkpoints.size()];
		PlayerState state = start.copy();

		for (int i = 0; i < checkpoints.size(); i++) {
			Leg leg = planLeg(state, checkpoints.get(i));
			nodes += leg.nodes;

			if (!leg.reached) {
				long millis = (System.nanoTime() - startedAt) / 1_000_000;
				String reason = cancelled
					? "cancelled"
					: "could not reach checkpoint " + (i + 1) + " at " + checkpoints.get(i)
						+ " (" + leg.failure + ")";
				return Plan.failed(i, nodes, millis, reason);
			}

			inputs.addAll(leg.inputs);
			states.addAll(leg.states);
			state = leg.end;
			checkpointTicks[i] = inputs.size();
		}

		long millis = (System.nanoTime() - startedAt) / 1_000_000;
		return new Plan(List.copyOf(inputs), checkpointTicks, List.copyOf(states),
			new Plan.Stats(nodes, millis, checkpoints.size(), -1, "ok"));
	}

	/** The result of searching a single checkpoint-to-checkpoint leg. */
	private static final class Leg {
		boolean reached;
		String failure = "";
		long nodes;
		List<SimInput> inputs = List.of();
		List<PlayerState> states = List.of();
		PlayerState end;
	}

	private static final class Node {
		final PlayerState state;
		final Node parent;
		final Primitive via;
		final double g;
		final double f;

		Node(PlayerState state, Node parent, Primitive via, double g, double f) {
			this.state = state;
			this.parent = parent;
			this.via = via;
			this.g = g;
			this.f = f;
		}
	}

	private Leg planLeg(PlayerState start, Checkpoint checkpoint) {
		Leg leg = new Leg();
		Vec3d target = checkpoint.target();

		if (checkpoint.isReachedBy(start.x, start.y, start.z, start.onGround)) {
			leg.reached = true;
			leg.end = start.copy();
			return leg;
		}

		PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.f));
		LongHashSet closed = new LongHashSet(Math.min(flags.nodeBudget, 1 << 20));

		int originX = (int) Math.floor(start.x);
		int originY = (int) Math.floor(start.y);
		int originZ = (int) Math.floor(start.z);

		PlayerState rootState = start.copy();
		rootState.tick = 0;
		rootState.damage = 0;
		Node root = new Node(rootState, null, null, 0.0,
			guide.estimateTicks(rootState, target) * flags.searchWeight);
		open.add(root);

		Node closestNode = root;
		double closestDistance = Double.MAX_VALUE;
		int expanded = 0;
		long deadline = System.nanoTime() + flags.timeBudgetMs * 1_000_000L;

		while (!open.isEmpty()) {
			if (cancelled) {
				leg.failure = "cancelled";
				leg.nodes = expanded;
				return leg;
			}
			boolean outOfTime = (expanded & 0x3FF) == 0 && System.nanoTime() > deadline;
			if (expanded >= flags.nodeBudget || outOfTime) {
				leg.failure = String.format("%s, got within %.1f blocks (%s)",
					outOfTime ? "ran out of time" : "ran out of search budget",
					Math.sqrt(closestDistance), describe(closestNode));
				leg.nodes = expanded;
				return leg;
			}

			Node node = open.poll();

			if (checkpoint.isReachedBy(node.state.x, node.state.y, node.state.z, node.state.onGround)) {
				leg.reached = true;
				leg.nodes = expanded;
				rebuild(start, node, target, leg);
				return leg;
			}

			if (node.state.tick > flags.legTimeout) {
				continue;
			}
			if (!closed.add(key(node.state, originX, originY, originZ))) {
				continue;
			}
			expanded++;
			if (TRACE != null) {
				TRACE.accept(String.format("expand #%d f=%.1f g=%.1f %s",
					expanded, node.f, node.g, describe(node)));
			}

			double distance = node.state.distanceSqTo(target.x(), target.y(), target.z());
			if (distance < closestDistance) {
				closestDistance = distance;
				closestNode = node;
			}

			for (Primitive primitive : primitives) {
				// Mid-air, the only decision left is where to steer, and a move that runs
				// until landing already covers that: its yaw tracks the goal every tick.
				// Expanding short air-control moves instead buries the search in thousands
				// of nearly identical falling states that all differ in the fourth decimal.
				if (!node.state.onGround && primitive.kind() != Primitive.Kind.JUMP) {
					continue;
				}

				PlayerState next = apply(node.state, primitive, target, null);
				if (next == null) {
					continue;
				}

				double elapsed = next.tick - node.state.tick;
				double cost = elapsed
					+ damagePenalty(next.damage - node.state.damage)
					+ safetyPenalty(next)
					+ guide.bias(node.state, target, primitive);

				double g = node.g + cost;
				double f = g + guide.estimateTicks(next, target) * flags.searchWeight;
				Node child = new Node(next, node, primitive, g, f);

				// Take the first route that works rather than waiting for this node to
				// surface in the queue. The heuristic has no way to know that a descending
				// player can never climb back, so it rates thousands of doomed states far
				// cheaper than a real landing that costs a few ticks of fall damage — and
				// the solution would sit in the queue until the budget ran out. The search
				// is already weighted, so it was never promising an optimal route.
				if (checkpoint.isReachedBy(next.x, next.y, next.z, next.onGround)) {
					leg.reached = true;
					leg.nodes = expanded;
					rebuild(start, child, target, leg);
					return leg;
				}

				open.add(child);
			}
		}

		leg.failure = closestDistance == Double.MAX_VALUE
			? "no move was possible from the start"
			: String.format("explored everything reachable, got within %.1f blocks (%s)",
				Math.sqrt(closestDistance), describe(closestNode));
		leg.nodes = expanded;
		return leg;
	}

	/** The closest the search got, which is the single most useful thing to report. */
	private static String describe(Node node) {
		PlayerState s = node.state;
		return String.format("%.1f %.1f %.1f%s via %s",
			s.x, s.y, s.z, s.onGround ? "" : " airborne",
			node.via == null ? "start" : node.via.name());
	}

	/** Replays the chain of moves from the start so the plan holds real per-tick inputs. */
	private void rebuild(PlayerState start, Node goal, Vec3d target, Leg leg) {
		List<Primitive> chain = new ArrayList<>();
		for (Node node = goal; node != null && node.via != null; node = node.parent) {
			chain.add(node.via);
		}
		java.util.Collections.reverse(chain);

		List<SimInput> inputs = new ArrayList<>();
		List<PlayerState> states = new ArrayList<>();
		PlayerState state = start.copy();
		state.tick = 0;

		for (Primitive primitive : chain) {
			PlayerState next = apply(state, primitive, target, new Sink(inputs, states));
			if (next == null) {
				// Cannot happen: the same call succeeded during the search, and the
				// simulator is deterministic. Guard anyway rather than ship a silent desync.
				throw new IllegalStateException("NeonPK: replaying the plan diverged at " + primitive);
			}
			state = next;
		}

		leg.inputs = inputs;
		leg.states = states;
		leg.end = state;
	}

	/** Collects the per-tick inputs and states while a move is replayed. */
	private record Sink(List<SimInput> inputs, List<PlayerState> states) {
	}

	// -------------------------------------------------------------- expansion

	/**
	 * Runs one move from {@code from}, returning the state afterwards, or null if the move
	 * is impossible or lands somewhere the flags forbid.
	 */
	private PlayerState apply(PlayerState from, Primitive primitive, Vec3d target, Sink sink) {
		PlayerState state = from.copy();
		boolean jump = primitive.kind() == Primitive.Kind.JUMP;
		int limit = jump ? MAX_AIR_TICKS : primitive.ticks();

		for (int i = 0; i < limit; i++) {
			float yaw = yawFor(state, primitive, target, i == 0);
			SimInput input = primitive.input(yaw, i == 0);

			sim.tick(state, input);

			if (sink != null) {
				sink.inputs().add(input);
				sink.states().add(state.copy());
			}

			if (!isAcceptable(state)) {
				return null;
			}

			if (jump) {
				if (i == 0) {
					// If we are still grounded the jump never happened: no headroom, or we
					// were not standing to begin with.
					if (state.onGround) {
						return null;
					}
				} else if (state.onGround) {
					break;
				}
			}
		}

		if (jump && !state.onGround) {
			return null; // still falling after MAX_AIR_TICKS: into the void
		}

		return state;
	}

	/** The yaw a move uses on a given tick. */
	private float yawFor(PlayerState state, Primitive primitive, Vec3d target, boolean first) {
		if (!primitive.trackGoal() && !first) {
			return state.yaw;
		}
		double dx = target.x() - state.x;
		double dz = target.z() - state.z;
		if (dx * dx + dz * dz < 1.0E-6) {
			return state.yaw + primitive.yawOffset();
		}
		float toGoal = (float) Math.toDegrees(Math.atan2(-dx, dz));
		return toGoal + primitive.yawOffset();
	}

	/** Whether a simulated state is one the flags allow the bot to be in. */
	private boolean isAcceptable(PlayerState state) {
		if (state.hazard) {
			return false;
		}
		if (state.damage > damageAllowance) {
			return false;
		}
		if (state.y < grid.minY() + 1) {
			return false;
		}
		// Already falling past everything: the move is over, whatever the heuristic thinks.
		if (!state.onGround && state.vy < 0.0 && grid.nothingBelow(state.box())) {
			return false;
		}
		// --no-sprint has to be enforced on the state, not just on the keys: releasing and
		// re-pressing forward within the sprint window starts a sprint with no sprint key
		// at all, exactly as it does in the game.
		if (!flags.allowSprint && state.sprinting) {
			return false;
		}
		if (!flags.allowSneak && state.crouching) {
			return false;
		}
		// Water is a dead end: the simulator does not model swimming, so a plan that goes
		// through it would not survive contact with the game.
		BlockProps feet = grid.at(SimMath.floor(state.x), SimMath.floor(state.y), SimMath.floor(state.z));
		return !feet.isLiquid();
	}

	private double damagePenalty(double damage) {
		if (damage <= 0) {
			return 0.0;
		}
		// Taking a hit is allowed when the flags permit it, but it should never look free.
		return flags.noFallDamage ? damage * 2.0 : damage * 60.0;
	}

	/** Under {@code --safe}, prefers landings with room to spare. */
	private double safetyPenalty(PlayerState state) {
		if (flags.objective != Flags.Objective.SAFE || !state.onGround) {
			return 0.0;
		}
		double offsetX = state.x - (Math.floor(state.x) + 0.5);
		double offsetZ = state.z - (Math.floor(state.z) + 0.5);
		return 6.0 * Math.sqrt(offsetX * offsetX + offsetZ * offsetZ);
	}

	// ------------------------------------------------------------------- keys

	/**
	 * Packs a state into the 58 bits the closed set needs: eighth-of-a-block position
	 * relative to the leg's start, coarse velocity, and the three flags that change what
	 * moves are available.
	 */
	private static long key(PlayerState state, int originX, int originY, int originZ) {
		long x = quantize(state.x - originX, 8.0, 1 << 12);
		long y = quantize(state.y - originY, 8.0, 1 << 12);
		long z = quantize(state.z - originZ, 8.0, 1 << 12);
		long vx = quantize(state.vx, 25.0, 1 << 4);
		long vz = quantize(state.vz, 25.0, 1 << 4);
		long vy = quantize(state.vy, 16.0, 1 << 5);

		long key = x;
		key = key * 8192L + y;
		key = key * 8192L + z;
		key = key * 32L + vx;
		key = key * 32L + vz;
		key = key * 64L + vy;
		key = key * 2L + (state.onGround ? 1 : 0);
		key = key * 2L + (state.sprinting ? 1 : 0);
		key = key * 2L + (state.crouching ? 1 : 0);
		return key;
	}

	private static long quantize(double value, double scale, int halfRange) {
		long quantized = Math.round(value * scale) + halfRange;
		if (quantized < 0) {
			return 0;
		}
		return Math.min(quantized, halfRange * 2L - 1);
	}
}
