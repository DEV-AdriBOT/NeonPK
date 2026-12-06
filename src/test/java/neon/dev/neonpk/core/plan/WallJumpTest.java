package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.Aabb;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WallJumpTest {
	private static final BlockProps WALL = new BlockProps(
		new Aabb[] {new Aabb(.25, 0, .25, .75, 1.5, .75)},
		.6F, 1F, 1F, 0F, 0, "wall_post");
	private static final BlockProps SLAB = new BlockProps(
		new Aabb[] {new Aabb(0, 0, 0, 1, .5, 1)},
		.6F, 1F, 1F, 0F, 0, "bottom_slab");

	@Test
	void narrowWallToSlabOneBlockHigherIsOneWholeMove() {
		for (int direction = 0; direction < 4; direction++) {
			int dx = new int[] {1, 0, -1, 0}[direction];
			int dz = new int[] {0, 1, 0, -1}[direction];
			var b = BlockGrid.builder(-8, 58, -8, 17, 18, 17);
			b.set(0, 63, 0, "wall", () -> WALL);
			// Three empty block columns; actual feet rise is exactly 1.0.
			b.set(dx * 4, 65, dz * 4, "slab", () -> SLAB);
			var grid = b.build();
			var target = Checkpoint.onSurface(dx * 4, 65, dz * 4, 65.5);
			float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
			var start = PlayerState.at(.5 - dx * .2, 64.5, .5 - dz * .2, yaw);
			var flags = new Flags();
			flags.nodeBudget = 1;
			flags.timeBudgetMs = 1000;
			var plan = new Planner(new PlayerSim(grid), flags, new GeometricGuide())
				.plan(start, List.of(target));
			assertTrue(plan.ok(), plan.summary());
			assertEquals(1, plan.stats().nodesExpanded());
			assertFalse(plan.inputs().getFirst().jump());
			assertFalse(plan.inputs().getFirst().sprint(), "walk before accelerating on the post");
			int takeoff = 0;
			while (!plan.inputs().get(takeoff).jump()) takeoff++;
			assertEquals(5, takeoff);
			assertTrue(plan.inputs().get(takeoff).sprint());
			for (int i = 0; i < takeoff; i++) assertTrue(plan.states().get(i).onGround);

			var replay = start.copy();
			var sim = new PlayerSim(grid);
			for (int i = 0; i < plan.inputs().size(); i++) {
				sim.tick(replay, plan.inputs().get(i));
				assertEquals(plan.states().get(i).x, replay.x, 1E-10);
				assertEquals(plan.states().get(i).y, replay.y, 1E-10);
				assertEquals(plan.states().get(i).z, replay.z, 1E-10);
			}
			assertTrue(target.isReachedBy(replay.x, replay.y, replay.z, replay.onGround));
			assertTrue(replay.horizontalSpeed() < .01, "finish must remain stopped on the slab");
			for (int i = 0; i < 10; i++) {
				sim.tick(replay, neon.dev.neonpk.core.sim.SimInput.fromKeyBits((byte) 0, yaw));
				assertTrue(target.isReachedBy(replay.x, replay.y, replay.z, replay.onGround));
			}
		}
	}

	@Test
	void sprintDisabledDoesNotOfferLedgeSprintLaunches() {
		var flags = new Flags();
		flags.allowSprint = false;
		assertFalse(Primitives.forFlags(flags).stream().anyMatch(p -> p.name().equals("ledge-jump")));
	}
}
