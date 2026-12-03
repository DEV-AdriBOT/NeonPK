package neon.dev.neonpk.core.train;

import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerState;

import java.util.List;

/** One generated parkour course to plan: a world, a place to start, and a route to run. */
public record TrainingCourse(
	String name,
	BlockGrid grid,
	PlayerState start,
	List<Checkpoint> checkpoints
) {

	public PlayerState freshStart() {
		return start.copy();
	}
}
