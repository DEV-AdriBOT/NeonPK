package neon.dev.neonpk.client.exec;

import neon.dev.neonpk.core.plan.Plan;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.SimInput;

import java.util.ArrayList;
import java.util.List;
import neon.dev.neonpk.core.sim.PlayerState;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;

/**
 * Replays a plan on the real player, one tick at a time, and watches for it going wrong.
 *
 * <p>The simulator is exact, but the game is not alone in deciding where the player ends up:
 * a server can correct the position, another mod can nudge it, lag can drop a tick. So every
 * tick the real position is compared against what the plan predicted, and once the two have
 * drifted far enough that the next jump would miss, the run is declared desynced rather than
 * carrying on and falling off.
 */
public final class Executor {

	/** How far the player may stray from the plan before the run is abandoned, in blocks. */
	private static final double DRIFT_LIMIT = 0.35;

	/** State of a run, as the session sees it. */
	public enum Status {
		RUNNING,
		FINISHED,
		DESYNCED
	}

	/** Drift worth correcting while it is still small; far below what the eye can see. */
	private static final double CORRECTION_DRIFT = 1.0E-4;

	private final Plan plan;
	private final LocalPlayer player;
	/** The inputs and expected states still to come; rewritten when a correction is made. */
	private final List<SimInput> inputs;
	private final List<PlayerState> states;
	private final PlayerSim sim;
	private final Checkpoint goal;
	private int corrections;
	private int lastCorrection = -10;
	private final PlanInput input;
	private final ClientInput originalInput;

	private int tick;
	private int nextCheckpoint;
	private double worstDrift;
	private Status status = Status.RUNNING;
	private String message = "";

	public Executor(Plan plan, LocalPlayer player) {
		this(plan, player, null, null);
	}

	/**
	 * With a simulator for the captured course, small drift is corrected instead of only
	 * measured: a server need not reproduce the client to the last bit, and an open-loop
	 * replay amplifies a millimetre into a missed edge a few jumps later.
	 */
	public Executor(Plan plan, LocalPlayer player, PlayerSim sim, Checkpoint goal) {
		this.plan = plan;
		this.player = player;
		this.inputs = new ArrayList<>(plan.inputs());
		this.states = new ArrayList<>(plan.states());
		this.sim = sim;
		this.goal = goal;
		this.originalInput = player.input;
		this.input = new PlanInput(player);
		player.input = this.input;
	}

	public Status status() {
		return status;
	}

	public String message() {
		return message;
	}

	public int tick() {
		return tick;
	}

	public int totalTicks() {
		return plan.ticks();
	}

	public int checkpointsReached() {
		return nextCheckpoint;
	}

	public double worstDrift() {
		return worstDrift;
	}

	/** How far the player currently is from where the plan says they should be. */
	public double drift() {
		if (tick <= 0) {
			return 0.0;
		}
		PlayerState expected = expectedAt(tick - 1);
		if (expected == null) {
			return 0.0;
		}
		double dx = player.getX() - expected.x;
		double dy = player.getY() - expected.y;
		double dz = player.getZ() - expected.z;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/**
	 * Called at the start of every client tick, before the player moves: checks the previous
	 * tick's outcome, then queues the next input.
	 */
	public void onClientTick() {
		if (status != Status.RUNNING) {
			return;
		}

		double drift = drift();
		worstDrift = Math.max(worstDrift, drift);
		if (drift > DRIFT_LIMIT) {
			status = Status.DESYNCED;
			PlayerState expected = expectedAt(tick - 1);
			message = String.format("drifted %.2f blocks off the plan at tick %d: "
					+ "delta xyz=(%+.3f,%+.3f,%+.3f), ground game/sim=%s/%s",
				drift, tick, player.getX() - expected.x, player.getY() - expected.y,
				player.getZ() - expected.z, player.onGround(), expected.onGround);
			input.set(null);
			return;
		}

		while (nextCheckpoint < plan.checkpointTicks().length
			&& tick >= plan.checkpointTicks()[nextCheckpoint]) {
			nextCheckpoint++;
		}

		// In the air too: ladders and long jumps leave too little ground time to wait for.
		if (sim != null && drift > CORRECTION_DRIFT && tick < inputs.size()
			&& (drift > 0.01 || tick - lastCorrection >= 3)) {
			lastCorrection = tick;
			correct();
		}

		if (tick >= inputs.size()) {
			status = Status.FINISHED;
			message = String.format("done in %.1fs, worst drift %.3f blocks%s",
				plan.seconds(), worstDrift,
				corrections == 0 ? "" : ", " + corrections + " corrections");
			input.set(null);
			return;
		}

		input.set(inputs.get(tick));
		tick++;
	}

	private PlayerState expectedAt(int index) {
		if (states.isEmpty()) {
			return null;
		}
		return states.get(Math.max(0, Math.min(index, states.size() - 1)));
	}

	/**
	 * Re-plans the rest from where the player really is. The hidden state (jump cooldown,
	 * sprint timers) is taken from the plan, which matched until this tick; position and
	 * velocity come from the game. Keeps the recording when it still finishes, otherwise
	 * tries small steering changes over the next few ticks, longest replay check first.
	 */
	private void correct() {
		PlayerState actual = expectedAt(tick - 1).copy();
		actual.x = player.getX();
		actual.y = player.getY();
		actual.z = player.getZ();
		actual.vx = player.getDeltaMovement().x;
		actual.vy = player.getDeltaMovement().y;
		actual.vz = player.getDeltaMovement().z;
		actual.onGround = player.onGround();

		List<SimInput> rest = inputs.subList(tick, inputs.size());
		List<PlayerState> replay = finish(actual, rest, 0, 0.0F);
		if (replay == null) {
			// Runs on the client thread; never stall a frame for long.
			long deadline = System.nanoTime() + 120_000_000L;
			search:
			for (int span : new int[] {4, 8, 14, 22}) {
				for (float step = 0.25F; step <= 6.0F; step += 0.25F) {
					for (float sign : new float[] {1.0F, -1.0F}) {
						if (System.nanoTime() > deadline) break search;
						replay = finish(actual, rest, span, sign * step);
						if (replay != null) {
							for (int i = 0; i < span && i < rest.size(); i++) {
								SimInput in = rest.get(i);
								rest.set(i, in.withYaw(in.yaw() + sign * step));
							}
							break search;
						}
					}
				}
			}
		}
		if (replay == null) {
			return; // nothing better; the drift check still stops a doomed run
		}
		states.subList(tick, states.size()).clear();
		states.addAll(replay);
		// Re-anchor the comparison for the tick just measured.
		states.set(tick - 1, actual);
		corrections++;
	}

	/** Simulates the rest with an optional yaw nudge; null unless it stops on the goal. */
	private List<PlayerState> finish(PlayerState from, List<SimInput> rest, int span, float nudge) {
		PlayerState s = from.copy();
		List<PlayerState> out = new ArrayList<>(rest.size());
		for (int i = 0; i < rest.size(); i++) {
			SimInput in = rest.get(i);
			sim.tick(s, i < span ? in.withYaw(in.yaw() + nudge) : in);
			if (s.hazard) {
				return null;
			}
			out.add(s.copy());
		}
		return goal.isReachedBy(s.x, s.y, s.z, s.onGround) && s.horizontalSpeed() < 0.003 ? out : null;
	}

	/** Hands the keyboard back to the player. */
	public void release() {
		input.set(null);
		if (player.input == input) {
			player.input = originalInput;
			player.input.keyPresses = net.minecraft.world.entity.player.Input.EMPTY;
		}
	}
}
