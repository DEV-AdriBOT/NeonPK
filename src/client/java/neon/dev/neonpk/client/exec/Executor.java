package neon.dev.neonpk.client.exec;

import neon.dev.neonpk.core.plan.Plan;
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

	private final Plan plan;
	private final LocalPlayer player;
	private final PlanInput input;
	private final ClientInput originalInput;

	private int tick;
	private int nextCheckpoint;
	private double worstDrift;
	private Status status = Status.RUNNING;
	private String message = "";

	public Executor(Plan plan, LocalPlayer player) {
		this.plan = plan;
		this.player = player;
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
		PlayerState expected = plan.stateAt(tick - 1);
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
			PlayerState expected = plan.stateAt(tick - 1);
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

		if (tick >= plan.ticks()) {
			status = Status.FINISHED;
			message = String.format("done in %.1fs, worst drift %.3f blocks",
				plan.seconds(), worstDrift);
			input.set(null);
			return;
		}

		input.set(plan.inputs().get(tick));
		tick++;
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
