package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.sim.PlayerState;
import neon.dev.neonpk.core.sim.SimInput;

import java.util.List;

/**
 * A finished route: the exact input to send on every tick, plus where each checkpoint falls
 * in that sequence so the executor can report progress and detect drift.
 *
 * @param inputs          one entry per tick
 * @param checkpointTicks tick index at which each checkpoint is reached
 * @param states          the simulated state after each tick, aligned one-to-one with
 *                        {@code inputs}, so {@code states[i]} is where the player should be
 *                        once {@code inputs[i]} has been applied. The executor compares the
 *                        real player against this to notice drift.
 */
public record Plan(
	List<SimInput> inputs,
	int[] checkpointTicks,
	List<PlayerState> states,
	Stats stats
) {

	/** What the search had to do to find this, for {@code --debug} and for training reports. */
	public record Stats(long nodesExpanded, long millis, int legs, int failedLeg, String message) {

		public boolean ok() {
			return failedLeg < 0;
		}
	}

	public static Plan failed(int leg, long nodes, long millis, String message) {
		return new Plan(List.of(), new int[0], List.of(),
			new Stats(nodes, millis, 0, leg, message));
	}

	public boolean ok() {
		return stats.ok();
	}

	public int ticks() {
		return inputs.size();
	}

	public double seconds() {
		return inputs.size() / 20.0;
	}

	public PlayerState stateAt(int tick) {
		if (states.isEmpty()) {
			return null;
		}
		return states.get(Math.max(0, Math.min(tick, states.size() - 1)));
	}

	public String summary() {
		if (!ok()) {
			return "no route: " + stats.message();
		}
		return String.format("%d ticks (%.1fs), %d checkpoints, %,d nodes in %dms",
			ticks(), seconds(), checkpointTicks.length, stats.nodesExpanded(), stats.millis());
	}
}
