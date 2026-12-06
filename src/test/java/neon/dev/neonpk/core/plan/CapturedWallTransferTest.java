package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.Aabb;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import neon.dev.neonpk.core.sim.SimInput;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CapturedWallTransferTest {
	/** Collision boxes and physics captured from the running game, not block-name approximations. */
	private static BlockGrid capturedGrid(boolean withRetreat) throws Exception {
		var builder = BlockGrid.builder(46, -26, -116, 28, 22, 14);
		try (var stream = CapturedWallTransferTest.class.getResourceAsStream("/courses/wall-57-to-slab-52.tsv");
		     var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			for (String line : reader.lines().toList()) {
				String[] p = line.split("\t");
				int x = Integer.parseInt(p[0]);
				int y = Integer.parseInt(p[1]);
				int z = Integer.parseInt(p[2]);
				if (!withRetreat && x == 60 && y == -19 && z == -111) continue;
				Aabb[] boxes = new Aabb[Integer.parseInt(p[9])];
				for (int i = 0; i < boxes.length; i++) {
					int j = 10 + i * 6;
					boxes[i] = new Aabb(Double.parseDouble(p[j]), Double.parseDouble(p[j + 1]),
						Double.parseDouble(p[j + 2]), Double.parseDouble(p[j + 3]),
						Double.parseDouble(p[j + 4]), Double.parseDouble(p[j + 5]));
				}
				var props = new BlockProps(boxes, Float.parseFloat(p[4]), Float.parseFloat(p[5]),
					Float.parseFloat(p[6]), Float.parseFloat(p[7]), Integer.parseInt(p[8]), p[3]);
				builder.set(x, y, z, line, () -> props);
			}
		}
		return builder.build();
	}

	@Test
	void preparesMomentumForTheCapturedWallToSlabTransfer() throws Exception {
		var grid = capturedGrid(true);
		var target = Checkpoint.onSurface(52, -18, -111, -17.5);
		for (double[] position : new double[][] {
			{57.55390025588946, -110.57023802593761, 90.85267},
			{57.5014675514984, -110.62921132191484, 92.69105}
		}) {
			var start = PlayerState.at(position[0], -17.5, position[1], (float) position[2]);
			start.vy = -0.0784000015258789;
			var flags = new Flags();
			flags.noFallDamage = true;
			var plan = new Planner(new PlayerSim(grid), flags, new GeometricGuide())
				.plan(start, List.of(target));
			assertTrue(plan.ok(), start + ": " + plan.summary());
			assertEquals(1, plan.checkpointTicks().length, "preparation is not a user checkpoint");
			assertEquals(1, plan.stats().legs());
			assertTrue(plan.stats().nodesExpanded() <= flags.nodeBudget);
			assertTrue(plan.states().stream().anyMatch(s -> s.onGround && s.x >= 60 && s.x < 61),
				"the plan must physically visit the rear slab to prepare momentum");
			var sim = new PlayerSim(grid);
			var replay = start.copy();
			for (int i = 0; i < plan.inputs().size(); i++) {
				sim.tick(replay, plan.inputs().get(i));
				var expected = plan.states().get(i);
				assertEquals(expected.x, replay.x, 1E-10);
				assertEquals(expected.y, replay.y, 1E-10);
				assertEquals(expected.z, replay.z, 1E-10);
			}
			assertTrue(target.isReachedBy(replay.x, replay.y, replay.z, replay.onGround));
			assertTrue(replay.horizontalSpeed() < .001);
			for (int tick = 0; tick < 20; tick++) {
				sim.tick(replay, SimInput.fromKeyBits((byte) 0, replay.yaw));
				assertTrue(target.isReachedBy(replay.x, replay.y, replay.z, replay.onGround));
			}
		}
	}

	@Test
	void preparesTheFullBlockToRaisedSlabTransfer() throws Exception {
		var grid = capturedGrid(true);
		var start = PlayerState.at(51.52764041605018, -12, -108.3769784255934, -271.7F);
		start.vy = -0.0784000015258789;
		var target = Checkpoint.onSurface(51, -12, -104, -11.5);
		var flags = new Flags();
		flags.noFallDamage = true;
		var plan = new Planner(new PlayerSim(grid), flags, new GeometricGuide())
			.plan(start, List.of(target));
		assertTrue(plan.ok(), plan.summary());
		var replay = start.copy();
		var sim = new PlayerSim(grid);
		for (int i = 0; i < plan.inputs().size(); i++) {
			sim.tick(replay, plan.inputs().get(i));
			assertEquals(plan.states().get(i).x, replay.x, 1E-10);
			assertEquals(plan.states().get(i).y, replay.y, 1E-10);
			assertEquals(plan.states().get(i).z, replay.z, 1E-10);
		}
		assertEquals(1, plan.checkpointTicks().length);
		assertTrue(plan.stats().nodesExpanded() <= flags.nodeBudget);
		assertTrue(replay.horizontalSpeed() < .001, "the transfer must stop on the raised slab");
		for (int i = 0; i < 20; i++) {
			assertTrue(target.isReachedBy(replay.x, replay.y, replay.z, replay.onGround));
			sim.tick(replay, SimInput.fromKeyBits((byte) 0, replay.yaw));
		}
	}

	@Test
	void takeoffWindowSearchHonoursASmallNodeBudget() throws Exception {
		var flags = new Flags();
		flags.noFallDamage = true;
		flags.nodeBudget = 64;
		flags.timeBudgetMs = 100;
		var start = PlayerState.at(51.52764041605018, -12, -108.3769784255934, -271.7F);
		var plan = new Planner(new PlayerSim(capturedGrid(true)), flags, new GeometricGuide())
			.plan(start, List.of(Checkpoint.onSurface(51, -12, -104, -11.5)));
		assertTrue(plan.stats().nodesExpanded() <= flags.nodeBudget, () -> "nodes=" + plan.stats().nodesExpanded());
	}

	@Test
	void cannotInventTheMissingRearSupport() throws Exception {
		var flags = new Flags();
		flags.timeBudgetMs = 100;
		flags.nodeBudget = 64;
		var start = PlayerState.at(57.55390025588946, -17.5, -110.57023802593761, 90.85267F);
		var target = Checkpoint.onSurface(52, -18, -111, -17.5);
		var plan = new Planner(new PlayerSim(capturedGrid(false)), flags, new GeometricGuide())
			.plan(start, List.of(target));
		assertFalse(plan.ok(), "no preparation may assume a slab that is not present");
		assertTrue(plan.stats().nodesExpanded() <= flags.nodeBudget);
	}
}
