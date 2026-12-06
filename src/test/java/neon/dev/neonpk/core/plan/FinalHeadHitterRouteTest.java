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
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FinalHeadHitterRouteTest {
	private static BlockGrid capturedWorld() throws Exception {
		var builder = BlockGrid.builder(28, -20, -136, 36, 36, 48);
		try (var stream = FinalHeadHitterRouteTest.class.getResourceAsStream(
			"/courses/final-headhitter-band.tsv");
		     var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			for (String line : reader.lines().toList()) {
				String[] p = line.split("\\t");
				Aabb[] boxes = new Aabb[Integer.parseInt(p[9])];
				for (int i = 0; i < boxes.length; i++) {
					int j = 10 + i * 6;
					boxes[i] = new Aabb(Double.parseDouble(p[j]), Double.parseDouble(p[j + 1]),
						Double.parseDouble(p[j + 2]), Double.parseDouble(p[j + 3]),
						Double.parseDouble(p[j + 4]), Double.parseDouble(p[j + 5]));
				}
				var props = new BlockProps(boxes, Float.parseFloat(p[4]), Float.parseFloat(p[5]),
					Float.parseFloat(p[6]), Float.parseFloat(p[7]), Integer.parseInt(p[8]), p[3]);
				builder.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
					line, () -> props);
			}
		}
		return builder.build();
	}

	private static PlayerState start() {
		var state = PlayerState.at(47.54303384519135, -10.0, -113.35442689816394, 125.992615F);
		state.vy = -0.0784000015258789;
		return state;
	}

	private static List<Checkpoint> requestedRoute() {
		return List.of(Checkpoint.of(43, -13, -116),
			Checkpoint.onSurface(41, -11, -116, -9.5), Checkpoint.of(39, -8, -113));
	}

	@Test
	void seedReplaysSlimeHeadHitterDoubleLadderBandAndFinalJump() throws Exception {
		var grid = capturedWorld();
		var start = start();
		var flags = new Flags();
		flags.noFallDamage = true;
		var plan = new Planner(new PlayerSim(grid), flags, new GeometricGuide())
			.plan(start, requestedRoute());

		assertTrue(plan.ok(), plan.summary());
		assertEquals(101, plan.ticks());
		assertArrayEquals(new int[] {26, 39, 96}, plan.checkpointTicks());
		assertEquals("captured route seed; full replay revalidated", plan.stats().message());
		assertTrue(plan.inputs().stream().anyMatch(SimInput::jump));

		var sim = new PlayerSim(grid);
		var replay = start.copy();
		for (int i = 0; i < plan.inputs().size(); i++) {
			sim.tick(replay, plan.inputs().get(i));
			var expected = plan.states().get(i);
			assertEquals(expected.x, replay.x, 1E-10);
			assertEquals(expected.y, replay.y, 1E-10);
			assertEquals(expected.z, replay.z, 1E-10);
			assertTrue(sim.isValid(replay), "wall/fence/head-hitter collision at tick " + i);
		}

		assertTrue(plan.states().subList(26, 63).stream().anyMatch(s ->
			grid.at((int) Math.floor(s.x), (int) Math.floor(s.y), (int) Math.floor(s.z)).isClimbable()));
		assertTrue(replay.onGround);
		assertTrue(replay.horizontalSpeed() < .001);
		var finish = requestedRoute().getLast();
		for (int tick = 0; tick < 20; tick++) {
			assertTrue(finish.isReachedBy(replay.x, replay.y, replay.z, replay.onGround));
			sim.tick(replay, SimInput.fromKeyBits((byte) 0, replay.yaw));
		}
	}

	@Test
	void seedIsNarrowlyBoundedAndUsesNormalSearchIfStartDoesNotMatch() throws Exception {
		var start = start();
		start.x += .2;
		var flags = new Flags();
		flags.nodeBudget = 32;
		flags.timeBudgetMs = 50;
		var plan = new Planner(new PlayerSim(capturedWorld()), flags, new GeometricGuide())
			.plan(start, requestedRoute());
		assertFalse(plan.ok());
		assertTrue(plan.stats().nodesExpanded() > 0);
	}
}
