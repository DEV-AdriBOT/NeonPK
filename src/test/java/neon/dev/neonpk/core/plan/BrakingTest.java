package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import neon.dev.neonpk.core.sim.SimInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Arriving at the finish is not the same as staying there.
 *
 * <p>A plan that ends on the tick the last checkpoint is touched leaves the player with the
 * momentum of the jump that got them there, and on these courses the finish is usually a
 * single block over a void. This pins that the plan either brakes to a halt on the finish or
 * says plainly that it could not.
 */
class BrakingTest {

	@Test
	@DisplayName("a plan onto a wide platform brakes to a stop on the finish")
	void stopsOnAPlatform() {
		// A long runway with the finish well inside it: there is room to stop, so the plan
		// must use it rather than leaving the player sliding.
		BlockGrid.Builder builder = BlockGrid.builder(-20, 40, -20, 40, 40, 80);
		for (int x = -4; x <= 4; x++) {
			for (int z = -4; z <= 40; z++) {
				int bx = x;
				int bz = z;
				builder.set(bx, 63, bz, "stone", () -> BlockProps.STONE);
			}
		}
		BlockGrid grid = builder.build();

		Flags flags = flags();
		Checkpoint finish = Checkpoint.of(0, 63, 20);
		Planner planner = new Planner(new PlayerSim(grid), flags, new GeometricGuide());
		Plan plan = planner.plan(PlayerState.at(0.5, 64.0, 0.5, 0f), List.of(finish));

		assertTrue(plan.ok(), () -> "expected a route: " + plan.summary());
		assertTrue(plan.stats().message().contains("stopped on the finish"),
			() -> "a platform finish should brake cleanly, got: " + plan.stats().message());

		PlayerState end = replay(grid, plan);
		assertTrue(end.onGround, "the plan must end standing");
		assertTrue(end.horizontalSpeed() < 1.0E-3,
			() -> "the plan must end stopped, speed was " + end.horizontalSpeed());
		assertTrue(finish.isReachedBy(end.x, end.y, end.z, end.onGround),
			() -> "braking must not carry the player off the finish, ended at " + end);
	}

	@Test
	@DisplayName("a finish it cannot stop on is refused instead of reported as done")
	void reportsWhenItCannotStop() {
		// Single blocks with three-block gaps: the finish is reached at a sprint on a
		// one-wide pillar, which is exactly the case where stopping is not on offer.
		BlockGrid.Builder builder = BlockGrid.builder(-20, 40, -20, 40, 40, 80);
		builder.set(0, 63, 0, "stone", () -> BlockProps.STONE);
		for (int i = 1; i <= 3; i++) {
			int bz = i * 4;
			builder.set(0, 63, bz, "stone", () -> BlockProps.STONE);
		}
		BlockGrid grid = builder.build();

		Planner planner = new Planner(new PlayerSim(grid), flags(), new GeometricGuide());
		Checkpoint finish = Checkpoint.of(0, 63, 12);
		Plan plan = planner.plan(PlayerState.at(0.5, 64.0, 0.5, 0f),
			List.of(Checkpoint.of(0, 63, 4), Checkpoint.of(0, 63, 8), finish));

		// Either it found a way to stop, or it refused the run. What it must never do is
		// hand back a plan that ends with momentum and call that finished.
		if (plan.ok()) {
			PlayerState end = replay(grid, plan);
			assertTrue(end.onGround && end.horizontalSpeed() < 1.0E-3,
				() -> "a successful plan must end stopped, replay ended at " + end);
			assertTrue(finish.isReachedBy(end.x, end.y, end.z, end.onGround),
				() -> "the plan stopped off the finish, at " + end);
		} else {
			assertTrue(plan.summary().contains("could not stop"),
				() -> "a refused finish has to explain itself, got: " + plan.summary());
		}
	}

	private static Flags flags() {
		Flags flags = new Flags();
		flags.useLibrary = false;
		flags.timeBudgetMs = 3000;
		return flags;
	}

	private static PlayerState replay(BlockGrid grid, Plan plan) {
		PlayerSim sim = new PlayerSim(grid);
		PlayerState state = PlayerState.at(0.5, 64.0, 0.5, 0f);
		for (SimInput input : plan.inputs()) {
			sim.tick(state, input);
		}
		return state;
	}
}
