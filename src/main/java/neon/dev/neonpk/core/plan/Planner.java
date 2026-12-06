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
	private final neon.dev.neonpk.core.lib.ManeuverLibrary library;

	private volatile boolean cancelled;
	/** Counted so {@code --debug} can say whether the library actually helped. */
	private int libraryHits;

	/**
	 * How far the search has got, readable from another thread.
	 *
	 * <p>A long course is many seconds of work, and without this the caller cannot tell a
	 * search in progress from a hung one — which is exactly how a 16-checkpoint route looked
	 * the first time one was tried.
	 */
	private volatile int legsDone;
	private volatile int legsTotal;

	public int legsDone() {
		return legsDone;
	}

	public int legsTotal() {
		return legsTotal;
	}

	public Planner(PlayerSim sim, Flags flags, Guide guide) {
		this(sim, flags, guide, null);
	}

	public Planner(PlayerSim sim, Flags flags, Guide guide,
	               neon.dev.neonpk.core.lib.ManeuverLibrary library) {
		this.sim = sim;
		this.grid = sim.grid();
		this.flags = flags;
		this.guide = guide;
		this.primitives = Primitives.forFlags(flags);
		this.library = flags.useLibrary ? library : null;
		this.damageAllowance = flags.noFallDamage
			? Double.MAX_VALUE
			: Math.max(0.0, Math.floor(flags.maxFall - PlayerSim.SAFE_FALL_DISTANCE + 1.0E-6));
	}

	public int libraryHits() {
		return libraryHits;
	}

	/** Asks the search to stop; it returns a failed plan shortly after. */
	public void cancel() {
		cancelled = true;
	}

	/** Whether this search was stopped rather than finishing on its own. */
	public boolean wasCancelled() {
		return cancelled;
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

		legsTotal = checkpoints.size();
		legsDone = 0;

		for (int i = 0; i < checkpoints.size(); i++) {
			boolean finalLeg = i == checkpoints.size() - 1;
			Leg leg = checkpoints.size() == 1
				? planPointToPoint(state, checkpoints.get(i))
				: planLeg(state, checkpoints.get(i), finalLeg);
			nodes += leg.nodes;

			// A checkpoint is a region, not a single state. The first landing may
			// carry the wrong momentum for the next jump, even on a marked route.
			// Try a few different grabs on ladders: matching position alone says
			// nothing about whether the incoming velocity lets us stay attached.
			if (!leg.reached && i > 0 && !cancelled && !Thread.currentThread().isInterrupted()) {
				int previousStartTick = i > 1 ? checkpointTicks[i - 2] : 0;
				PlayerState previousStart = previousStartTick == 0 ? start : states.get(previousStartTick - 1);
				Checkpoint previous = checkpoints.get(i - 1);
				int attempts = previous.mustLand() ? 1 : 3;
				List<PlayerState> rejected = new ArrayList<>();
				rejected.add(state);
				long retryDeadline = System.nanoTime() + flags.timeBudgetMs * 2_000_000L;
				for (int retry = 0; retry < attempts && !cancelled
					&& !Thread.currentThread().isInterrupted() && System.nanoTime() < retryDeadline; retry++) {
					Leg alternate = planLeg(previousStart, previous, rejected, false,
						flags.nodeBudget, retryDeadline, false);
					nodes += alternate.nodes;
					if (!alternate.reached) {
						break;
					}
					Leg onward = planLeg(alternate.end, checkpoints.get(i), List.of(), false,
						flags.nodeBudget, retryDeadline, finalLeg);
					nodes += onward.nodes;
					if (onward.reached) {
						inputs.subList(previousStartTick, inputs.size()).clear();
						states.subList(previousStartTick, states.size()).clear();
						inputs.addAll(alternate.inputs);
						states.addAll(alternate.states);
						checkpointTicks[i - 1] = inputs.size();
						leg = onward;
						break;
					}
					rejected.add(alternate.end);
				}
				if (!leg.reached && rejected.size() > 1) {
					leg.failure += "; " + (rejected.size() - 1) + " alternate arrivals also failed";
				}
			}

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
			legsDone = i + 1;
		}

		// Arriving is not the same as stopping. The last checkpoint is reached with whatever
		// momentum the final jump left, and on these courses the block it lands on is often
		// surrounded by void: a plan that ends on the arrival tick slides the player off it
		// a moment later. Baritone guards the equivalent case with checkOvershootSafety;
		// here there is a simulator, so the plan can simply be told how to stop.
		Checkpoint finish = checkpoints.get(checkpoints.size() - 1);
		Brake brake = finish.mustLand() ? brakeToStop(state, finish)
			: new Brake(List.of(), List.of());

		long millis = (System.nanoTime() - startedAt) / 1_000_000;
		if (brake == null) {
			// Running this plan would print "finished" and then let the player slide
			// off the last block. A finish that cannot be stood on is not a finish.
			return Plan.failed(checkpoints.size() - 1, nodes, millis,
				"reached checkpoint " + checkpoints.size() + " at " + finish
					+ " but could not stop there without leaving the block; move the finish "
					+ "to a wider landing or leave more room before it");
		}
		inputs.addAll(brake.inputs());
		states.addAll(brake.states());
		// The final leg already brakes before reporting success, so reaching this point
		// with a landing finish means the plan ends standing still on the marked block.
		String message = finish.mustLand() ? "ok, stopped on the finish" : "ok";

		return new Plan(List.copyOf(inputs), checkpointTicks, List.copyOf(states),
			new Plan.Stats(nodes, millis, checkpoints.size(), -1, message));
	}

	/** The extra ticks that bring the player to a halt after the finish. */
	private record Brake(List<SimInput> inputs, List<PlayerState> states) {
	}

	/** Longest braking tail worth appending; stopping takes a handful of ticks at most. */
	private static final int MAX_BRAKE_TICKS = 20;

	/**
	 * Finds inputs that stop the player where they are.
	 *
	 * <p>A brake that merely stops eventually is not good enough: coasting at sprint speed
	 * off a one-block pillar and halting on the next one "stops" the player somewhere the
	 * route never asked for. So every braking tick has to stay on the finish.
	 *
	 * @return null if the player cannot be stopped on the finish, which is worth reporting
	 */
	private Brake brakeToStop(PlayerState from, Checkpoint finish) {
		if (from.horizontalSpeed() < 1.0E-3 && from.onGround) {
			return new Brake(List.of(), List.of());
		}

		// Coasting and sneaking are the natural ways to stop, but a landing that is
		// already sliding towards the edge needs a counter-push. Try the moves from
		// least to most intrusive, with the character heading along its motion so a
		// backward step genuinely opposes it.
		List<BrakeCandidate> candidates = new ArrayList<>();
		candidates.add(new BrakeCandidate(false, false));
		if (flags.allowSneak) {
			candidates.add(new BrakeCandidate(false, true));
		}
		candidates.add(new BrakeCandidate(true, false));
		if (flags.allowSneak) {
			candidates.add(new BrakeCandidate(true, true));
		}

		for (BrakeCandidate candidate : candidates) {
			List<SimInput> inputs = new ArrayList<>();
			List<PlayerState> states = new ArrayList<>();
			PlayerState state = from.copy();
			float heading = motionHeading(state);
			boolean stopped = false;

			for (int i = 0; i < MAX_BRAKE_TICKS; i++) {
				SimInput input = new SimInput(candidate.backward, false, false, false,
					false, candidate.sneak, false, heading);
				sim.tick(state, input);
				inputs.add(input);
				states.add(state.copy());

				// The point of the brake is not to finish on the exact centre: it is
				// that the character stops while still on the marked landing. Leaving
				// the ground is a fall; stopping on a neighbouring block is a miss.
				if (!isAcceptable(state) || !state.onGround) {
					stopped = false;
					break;
				}
				if (state.horizontalSpeed() < 1.0E-3) {
					stopped = finish.isReachedBy(state.x, state.y, state.z, true);
					break;
				}
			}

			if (stopped) {
				return new Brake(inputs, states);
			}
		}
		return null;
	}

	private record BrakeCandidate(boolean backward, boolean sneak) {
	}

	/** The yaw that points along the current horizontal velocity. */
	private static float motionHeading(PlayerState state) {
		if (state.horizontalSpeed() < 1.0E-4) {
			return state.yaw;
		}
		return (float) Math.toDegrees(Math.atan2(-state.vx, state.vz));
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

	/**
	 * One search node. An edge is either a catalogue primitive or a recorded manoeuvre
	 * replayed at a bearing; exactly one of the two is set on any node but the root.
	 */
	private static final class Node {
		final PlayerState state;
		final Node parent;
		final Primitive via;
		final neon.dev.neonpk.core.lib.Maneuver viaManeuver;
		final double bearing;
		final double g;
		final double f;

		Node(PlayerState state, Node parent, Primitive via, double g, double f) {
			this(state, parent, via, null, 0.0, g, f);
		}

		Node(PlayerState state, Node parent, Primitive via,
		     neon.dev.neonpk.core.lib.Maneuver viaManeuver, double bearing, double g, double f) {
			this.state = state;
			this.parent = parent;
			this.via = via;
			this.viaManeuver = viaManeuver;
			this.bearing = bearing;
			this.g = g;
			this.f = f;
		}

		String edgeName() {
			if (via != null) {
				return via.name();
			}
			return viaManeuver == null ? "start" : "library:" + viaManeuver.name();
		}

		boolean hasEdge() {
			return via != null || viaManeuver != null;
		}
	}

	/** A library-sourced child, kept with its state so the goal test can run immediately. */
	private record ManeuverChild(Node node, PlayerState state) {
	}

	private boolean acceptableArrival(Checkpoint checkpoint, PlayerState state,
	                                  List<PlayerState> rejected) {
		if (!checkpoint.isReachedBy(state.x, state.y, state.z, state.onGround)
			|| (!checkpoint.mustLand() && !onClimbable(state))) {
			return false;
		}
		for (PlayerState avoid : rejected) {
			if (state.distanceSqTo(avoid.x, avoid.y, avoid.z) < 0.0625
				&& Math.hypot(state.vx - avoid.vx, state.vz - avoid.vz) < 0.06
				&& Math.abs(state.vy - avoid.vy) < 0.06
				&& state.sprinting == avoid.sprinting) {
				return false;
			}
		}
		return rejected.isEmpty() || checkpoint.mustLand() || canHoldLadder(state);
	}

	/** On retry, skip momentary brushes that slide off the sides before the next jump. */
	private boolean canHoldLadder(PlayerState arrival) {
		int x = SimMath.floor(arrival.x);
		int z = SimMath.floor(arrival.z);
		PlayerState probe = arrival.copy();
		for (int angle = 0; angle < 360; angle += 45) {
			probe.copyFrom(arrival);
			SimInput hold = SimInput.fromKeyBits((byte) (Primitive.JUMP_KEY | Primitive.FORWARD), angle);
			boolean held = true;
			for (int tick = 0; tick < 4; tick++) {
				sim.tick(probe, hold);
				if (!isAcceptable(probe)) {
					held = false;
					break;
				}
				if (probe.onGround) {
					return true;
				}
				if (SimMath.floor(probe.x) != x || SimMath.floor(probe.z) != z
					|| (!onClimbable(probe) && probe.y <= arrival.y)) {
					held = false;
					break;
				}
			}
			if (held) {
				return true;
			}
		}
		return false;
	}

	private Leg planLeg(PlayerState start, Checkpoint checkpoint, boolean finalLeg) {
		return planLeg(start, checkpoint, List.of(), false, flags.nodeBudget,
			System.nanoTime() + flags.timeBudgetMs * 1_000_000L, finalLeg);
	}

	private Leg planPointToPoint(PlayerState start, Checkpoint checkpoint) {
		long now = System.nanoTime();
		long budget = flags.timeBudgetMs * 1_000_000L;
		long deadline = now + budget;
		// Reserve almost all of the original budget for parkour if there is a gap
		// or a climb. Keep this out of multi-leg routes, where the quickest arrival
		// on foot could sacrifice the momentum needed by the next leg.
		int walkingNodes = Math.min(256, flags.nodeBudget / 4);
		long walkingTime = Math.min(80_000_000L, budget / 8);
		if (!start.onGround || !checkpoint.mustLand() || walkingNodes == 0 || walkingTime == 0) {
			return planLeg(start, checkpoint, List.of(), false, flags.nodeBudget, deadline, true);
		}
		Leg walking = planLeg(start, checkpoint, List.of(), true, walkingNodes, now + walkingTime, true);
		if (walking.reached || cancelled || Thread.currentThread().isInterrupted()) {
			return walking;
		}
		Leg full = planLeg(start, checkpoint, List.of(), false,
			flags.nodeBudget - (int) walking.nodes, deadline, true);
		full.nodes += walking.nodes;
		return full;
	}

	private Leg planLeg(PlayerState start, Checkpoint checkpoint, List<PlayerState> rejected,
	                    boolean walkingOnly, int nodeBudget, long deadline, boolean finalLeg) {
		Leg leg = new Leg();
		Vec3d target = checkpoint.target();

		if (acceptableArrival(checkpoint, start, rejected)) {
			if (!finalLeg || !checkpoint.mustLand()) {
				leg.reached = true;
				leg.end = start.copy();
				return leg;
			}
			Brake brake = brakeToStop(start, checkpoint);
			if (brake != null) {
				leg.reached = true;
				leg.end = start.copy();
				leg.inputs = new ArrayList<>(brake.inputs());
				leg.states = new ArrayList<>(brake.states());
				if (!leg.states.isEmpty()) {
					leg.end = leg.states.get(leg.states.size() - 1);
				}
				return leg;
			}
		}
		FloorGuide floor = walkingOnly ? FloorGuide.build(grid, start, target, deadline) : null;

		PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(n -> n.f));
		LongHashSet closed = new LongHashSet(Math.min(nodeBudget, 1 << 20));

		int originX = (int) Math.floor(start.x);
		int originY = (int) Math.floor(start.y);
		int originZ = (int) Math.floor(start.z);

		PlayerState rootState = start.copy();
		rootState.tick = 0;
		Node root = new Node(rootState, null, null, 0.0,
			guide.estimateTicks(rootState, target) * flags.searchWeight);
		open.add(root);

		Node closestNode = root;
		double closestDistance = Double.MAX_VALUE;
		int expanded = 0;

		while (!open.isEmpty()) {
			if (cancelled || Thread.currentThread().isInterrupted()) {
				leg.failure = "cancelled";
				leg.nodes = expanded;
				return leg;
			}
			boolean outOfTime = System.nanoTime() > deadline;
			if (expanded >= nodeBudget || outOfTime) {
				// Say plainly that this is a budget, not a verdict: a route reported as
				// impossible when the search merely gave up is worse than no answer.
				leg.failure = String.format(
					"%s after %,d nodes, got within %.1f blocks (%s) - this is a budget "
						+ "limit, not proof it cannot be done; try %s",
					outOfTime ? "ran out of time" : "ran out of search budget",
					expanded, Math.sqrt(closestDistance), describe(closestNode),
					outOfTime ? "%pk set time " + (flags.timeBudgetMs * 3)
						: "%pk set budget " + (flags.nodeBudget * 3));
				leg.nodes = expanded;
				return leg;
			}

			Node node = open.poll();

			if (acceptableArrival(checkpoint, node.state, rejected)
				&& acceptArrival(start, node, target, checkpoint, finalLeg, leg, expanded)) {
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

			// A recording that fits is tried before the catalogue, which is the entire
			// point of practising: on a course that has been practised the search finds the
			// jump immediately instead of rediscovering it.
			if (!walkingOnly && library != null && node.state.onGround) {
				for (ManeuverChild child : libraryChildren(node, target)) {
					if (acceptableArrival(checkpoint, child.state, rejected)
						&& acceptArrival(start, child.node, target, checkpoint, finalLeg, leg, expanded)) {
						return leg;
					}
					open.add(child.node);
				}
			}

			boolean climbing = onClimbable(node.state);
			for (Primitive primitive : primitives) {
				if (walkingOnly && primitive.kind() != Primitive.Kind.HOLD) {
					continue;
				}
				if (checkpoint.mustLand() && primitive.kind() == Primitive.Kind.JUMP
					&& (primitive.keys() & Primitive.JUMP_KEY) != 0) {
					continue;
				}
				if (primitive.kind().isClimb() && !climbing) {
					continue;
				}
				// Mid-air, the only decision left is where to steer, and a move that runs
				// until landing already covers that: its yaw tracks the goal every tick.
				// Expanding short air-control moves instead buries the search in thousands
				// of nearly identical falling states that all differ in the fourth decimal.
				// On a ladder, expand bounded climb edges instead of jumps that would
				// end immediately on the same ladder and become one-tick air controls.
				if (!node.state.onGround && (climbing ? !primitive.kind().isClimb()
					: primitive.kind() != Primitive.Kind.JUMP)) {
					continue;
				}

				PlayerState next = apply(node.state, primitive, target, null, walkingOnly);
				if (next == null) {
					continue;
				}

				double elapsed = next.tick - node.state.tick;
				double cost = elapsed
					+ damagePenalty(next.damage - node.state.damage)
					+ safetyPenalty(next)
					+ guide.bias(node.state, target, primitive);

				double g = node.g + cost;
				double estimate = guide.estimateTicks(next, target);
				double f = g + (floor == null ? estimate : floor.estimate(next, estimate)) * flags.searchWeight;
				Node child = new Node(next, node, primitive, g, f);

				// Take the first route that works rather than waiting for this node to
				// surface in the queue. The heuristic has no way to know that a descending
				// player can never climb back, so it rates thousands of doomed states far
				// cheaper than a real landing that costs a few ticks of fall damage — and
				// the solution would sit in the queue until the budget ran out. The search
				// is already weighted, so it was never promising an optimal route.
				if (acceptableArrival(checkpoint, next, rejected)
					&& acceptArrival(start, child, target, checkpoint, finalLeg, leg, expanded)) {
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

	/**
	 * Queue order bonus for a recording the real player has landed. It deliberately touches
	 * only {@code f}, never {@code g}: the reported route length stays the true number of
	 * ticks, so a plan never claims to be faster than it is.
	 */
	private static final double LIBRARY_PREFERENCE = 12.0;

	/** How far a replay may land from where it was recorded before it is thrown away. */
	private static final double REPLAY_TOLERANCE = 0.25;

	/**
	 * Replays every recording that fits this state and keeps the ones the simulator agrees
	 * with. A recording is evidence, not permission: if the replay does not land where it
	 * was recorded to land, the terrain is not really the same and the search carries on.
	 */
	private List<ManeuverChild> libraryChildren(Node node, Vec3d target) {
		double dx = target.x() - node.state.x;
		double dz = target.z() - node.state.z;
		if (dx * dx + dz * dz < 1.0E-6) {
			return List.of();
		}
		double bearing = Math.toDegrees(Math.atan2(-dx, dz));

		var geometry = neon.dev.neonpk.core.lib.Geometry.sample(grid,
			node.state.x, node.state.y, node.state.z, bearing,
			neon.dev.neonpk.core.lib.Geometry.DEFAULT_RADIUS,
			neon.dev.neonpk.core.lib.Geometry.DEFAULT_FORWARD);

		var candidates = library.candidatesFor(geometry, node.state.horizontalSpeed(),
			node.state.onGround, node.state.sprinting);
		if (candidates.isEmpty()) {
			return List.of();
		}

		List<ManeuverChild> out = new ArrayList<>(candidates.size());
		for (var maneuver : candidates) {
			PlayerState next = applyManeuver(node.state, maneuver, bearing, null);
			if (next == null) {
				continue;
			}

			// Did it actually go where the recording says? If not, this is different ground.
			var entry = maneuver.entry();
			if (Math.abs(next.x - (node.state.x + entry.dx())) > REPLAY_TOLERANCE
				|| Math.abs(next.y - (node.state.y + entry.dy())) > REPLAY_TOLERANCE
				|| Math.abs(next.z - (node.state.z + entry.dz())) > REPLAY_TOLERANCE) {
				continue;
			}

			libraryHits++;
			double elapsed = next.tick - node.state.tick;
			double g = node.g + elapsed
				+ damagePenalty(next.damage - node.state.damage)
				+ safetyPenalty(next);
			double bonus = maneuver.verifiedInGame() ? LIBRARY_PREFERENCE : LIBRARY_PREFERENCE / 4.0;
			double f = g + guide.estimateTicks(next, target) * flags.searchWeight - bonus;
			out.add(new ManeuverChild(
				new Node(next, node, null, maneuver, bearing, g, f), next));
		}
		return out;
	}

	/** Ticks a recording through the simulator, rotated onto {@code bearing}. */
	private PlayerState applyManeuver(PlayerState from, neon.dev.neonpk.core.lib.Maneuver maneuver,
	                                  double bearing, Sink sink) {
		PlayerState state = from.copy();
		List<SimInput> inputs = maneuver.replay(bearing);

		for (SimInput input : inputs) {
			sim.tick(state, input);
			if (sink != null) {
				sink.inputs().add(input);
				sink.states().add(state.copy());
			}
			if (!isAcceptable(state)) {
				return null;
			}
		}

		// A recording ends on the landing tick, so anything still airborne did not reproduce.
		return state.onGround ? state : null;
	}

	/** The closest the search got, which is the single most useful thing to report. */
	private static String describe(Node node) {
		PlayerState s = node.state;
		return String.format("%.1f %.1f %.1f%s via %s",
			s.x, s.y, s.z, s.onGround ? "" : " airborne", node.edgeName());
	}

	/**
	 * Turns a search node that satisfies the checkpoint into a leg. On the final
	 * landing the brake is run right here, while the arrival is fresh: waiting for
	 * it to surface from the priority queue lets cheaper doomed nodes starve it.
	 */
	private boolean acceptArrival(PlayerState start, Node goal, Vec3d target,
	                              Checkpoint checkpoint, boolean finalLeg, Leg leg, int expanded) {
		if (finalLeg && checkpoint.mustLand()) {
			Brake brake = brakeToStop(goal.state, checkpoint);
			if (brake == null) {
				return false; // this arrival would fall off; let the search find another
			}
			leg.reached = true;
			leg.nodes = expanded;
			rebuild(start, goal, target, leg);
			if (!brake.inputs().isEmpty()) {
				List<SimInput> inputs = new ArrayList<>(leg.inputs);
				inputs.addAll(brake.inputs());
				List<PlayerState> states = new ArrayList<>(leg.states);
				states.addAll(brake.states());
				leg.inputs = inputs;
				leg.states = states;
				leg.end = states.get(states.size() - 1);
			}
			return true;
		}
		leg.reached = true;
		leg.nodes = expanded;
		rebuild(start, goal, target, leg);
		return true;
	}

	/** Replays the chain of moves from the start so the plan holds real per-tick inputs. */
	private void rebuild(PlayerState start, Node goal, Vec3d target, Leg leg) {
		List<Node> chain = new ArrayList<>();
		for (Node node = goal; node != null && node.hasEdge(); node = node.parent) {
			chain.add(node);
		}
		java.util.Collections.reverse(chain);

		List<SimInput> inputs = new ArrayList<>();
		List<PlayerState> states = new ArrayList<>();
		PlayerState state = start.copy();
		state.tick = 0;

		for (Node step : chain) {
			Sink sink = new Sink(inputs, states);
			PlayerState next = step.via != null
				? apply(state, step.via, target, sink)
				: applyManeuver(state, step.viaManeuver, step.bearing, sink);
			if (next == null) {
				// Cannot happen: the same call succeeded during the search, and the
				// simulator is deterministic. Guard anyway rather than ship a silent desync.
				throw new IllegalStateException(
					"NeonPK: replaying the plan diverged at " + step.edgeName());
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
		return apply(from, primitive, target, sink, false);
	}

	private PlayerState apply(PlayerState from, Primitive primitive, Vec3d target, Sink sink,
	                          boolean walkingOnly) {
		PlayerState state = from.copy();
		boolean jump = primitive.kind() == Primitive.Kind.JUMP;
		boolean climb = primitive.kind().isClimb();
		int limit = jump ? MAX_AIR_TICKS : primitive.ticks();
		for (int i = 0; i < primitive.runUpTicks(); i++) {
			if (!state.onGround) {
				return null;
			}
			float yaw = yawFor(state, primitive, target, i == 0, primitive.yawOffset());
			SimInput approach = primitive.input(yaw, true).withJump(false);
			sim.tick(state, approach);
			if (!isAcceptable(state)) {
				return null;
			}
			if (sink != null) {
				sink.inputs().add(approach);
				sink.states().add(state.copy());
			}
		}
		if (primitive.runUpTicks() != 0 && !state.onGround) {
			return null;
		}

		for (int i = 0; i < limit; i++) {
			boolean wasGrounded = state.onGround;
			float yaw = yawFor(state, primitive, target, i == 0, primitive.yawOffsetAt(i));
			SimInput input = SimInput.fromKeyBits(primitive.keysAt(i), yaw);

			sim.tick(state, input);

			if (sink != null) {
				sink.inputs().add(input);
				sink.states().add(state.copy());
			}

			if (!isAcceptable(state) || (walkingOnly && !state.onGround)) {
				return null;
			}

			if (climb && state.onGround && !wasGrounded) {
				break; // let the next edge decide whether to jump off the ladder's lip
			}
			// A fixed steering window can leave the wall a few ticks before landing.
			// Continue the same input to the next support rather than enqueueing
			// a falling state halfway through the transfer.
			if (climb && i + 1 == limit && !state.onGround && !onClimbable(state)) {
				if (limit < MAX_AIR_TICKS) {
					limit = MAX_AIR_TICKS;
				} else {
					return null;
				}
			}
			// A ladder is a stable handoff to a climb edge, not an ordinary air node.
			if (jump && !state.onGround && onClimbable(state)) {
				break;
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

		if (jump && !state.onGround && !onClimbable(state)) {
			return null; // still falling after MAX_AIR_TICKS: into the void
		}

		return state;
	}

	private boolean onClimbable(PlayerState state) {
		return grid.at(SimMath.floor(state.x), SimMath.floor(state.y), SimMath.floor(state.z)).isClimbable();
	}

	/** The yaw a move uses on a given tick. */
	private float yawFor(PlayerState state, Primitive primitive, Vec3d target, boolean first, float offset) {
		if (primitive.kind() == Primitive.Kind.CLIMB_FACE) {
			return offset;
		}
		if (!primitive.trackGoal() && !first) {
			return state.yaw;
		}
		double dx = target.x() - state.x;
		double dz = target.z() - state.z;
		if (dx * dx + dz * dz < 1.0E-6) {
			return state.yaw;
		}
		float toGoal = (float) Math.toDegrees(Math.atan2(-dx, dz));
		return toGoal + offset;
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
		if (!state.onGround && state.vy < 0.0 && grid.nothingBelow(state.box()) && !onClimbable(state)) {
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
