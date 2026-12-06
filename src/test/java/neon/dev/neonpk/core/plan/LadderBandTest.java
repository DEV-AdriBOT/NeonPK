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

class LadderBandTest {
	/** Wall, ladder and fence collision dimensions read from the running game. */
	private static BlockGrid capturedBand() throws Exception {
		var b = BlockGrid.builder(42, -26, -118, 32, 24, 22);
		try (var stream = LadderBandTest.class.getResourceAsStream("/courses/ladder-band.tsv");
		     var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
			for (String line : reader.lines().toList()) {
				String[] p = line.split("\t");
				Aabb[] boxes = new Aabb[Integer.parseInt(p[9])];
				for (int i = 0; i < boxes.length; i++) {
					int j = 10 + i * 6;
					boxes[i] = new Aabb(Double.parseDouble(p[j]), Double.parseDouble(p[j + 1]),
						Double.parseDouble(p[j + 2]), Double.parseDouble(p[j + 3]),
						Double.parseDouble(p[j + 4]), Double.parseDouble(p[j + 5]));
				}
				var props = new BlockProps(boxes, Float.parseFloat(p[4]), Float.parseFloat(p[5]),
					Float.parseFloat(p[6]), Float.parseFloat(p[7]), Integer.parseInt(p[8]), p[3]);
				b.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), line, () -> props);
			}
		}
		return b.build();
	}

	private static PlayerState capturedStart() {
		var start = PlayerState.at(49.676760641875305, -12, -101.6738051741102, 123.478004F);
		start.vy = -0.0784000015258789;
		return start;
	}

	@Test
	void jumpsOntoTraversesAndExitsTheFencedLadderBand() throws Exception {
		var grid = capturedBand();
		var target = Checkpoint.of(47, -11, -114);
		var flags = new Flags();
		flags.noFallDamage = true;
		var start = capturedStart();
		var plan = new Planner(new PlayerSim(grid), flags, new GeometricGuide())
			.plan(start, List.of(target));
		assertTrue(plan.ok(), plan.summary());
		assertEquals(1, plan.checkpointTicks().length, "entry and exit are internal waypoints");
		assertEquals(1, plan.stats().legs());
		assertTrue(plan.stats().nodesExpanded() <= flags.nodeBudget);
		assertTrue(plan.inputs().stream().anyMatch(SimInput::jump));
		assertTrue(plan.states().stream().anyMatch(s ->
			grid.at((int) Math.floor(s.x), (int) Math.floor(s.y), (int) Math.floor(s.z)).isClimbable()
				&& s.z < -108.5), "the character must actually traverse the band");
		assertTrue(plan.states().stream().anyMatch(s ->
			(int) Math.floor(s.x) == 47 && (int) Math.floor(s.y) == -11
				&& (int) Math.floor(s.z) == -113),
			"the final jump must grab the ladder attached to the destination block");
		var sim = new PlayerSim(grid);
		var replay = start.copy();
		for (int i = 0; i < plan.inputs().size(); i++) {
			sim.tick(replay, plan.inputs().get(i));
			assertEquals(plan.states().get(i).x, replay.x, 1E-10);
			assertEquals(plan.states().get(i).y, replay.y, 1E-10);
			assertEquals(plan.states().get(i).z, replay.z, 1E-10);
			assertTrue(sim.isValid(replay), "the route cannot pass through a fence");
		}
		assertTrue(replay.horizontalSpeed() < .001);
		for (int i = 0; i < 20; i++) {
			assertTrue(target.isReachedBy(replay.x, replay.y, replay.z, replay.onGround));
			sim.tick(replay, SimInput.fromKeyBits((byte) 0, replay.yaw));
		}
	}

	@Test
	void canAlsoSearchTheBandWithoutCatalogueSeeds() throws Exception {
		var flags = new Flags();
		flags.noFallDamage = true;
		flags.useLibrary = false;
		// Deterministic: limited by nodes, not by how busy the machine is.
		flags.nodeBudget = 20_000;
		flags.timeBudgetMs = 120_000;
		var plan = new Planner(new PlayerSim(capturedBand()), flags, new GeometricGuide())
			.plan(capturedStart(), List.of(Checkpoint.of(47, -11, -114)));
		assertTrue(plan.ok(), plan.summary());
	}

	@Test
	void bandGuidanceHonoursASmallNodeBudget() throws Exception {
		var flags = new Flags();
		flags.noFallDamage = true;
		flags.nodeBudget = 64;
		flags.timeBudgetMs = 100;
		var plan = new Planner(new PlayerSim(capturedBand()), flags, new GeometricGuide())
			.plan(capturedStart(), List.of(Checkpoint.of(47, -11, -114)));
		assertTrue(plan.stats().nodesExpanded() <= flags.nodeBudget);
	}

	@Test
	void shimmyDoesNotJumpOrIgnoreTheSneakFlag() {
		var flags = new Flags();
		var shimmy = Primitives.forFlags(flags).stream()
			.filter(p -> p.name().equals("ladder-shimmy") && p.yawOffset() == 180)
			.findFirst().orElseThrow();
		assertTrue(shimmy.kind().isClimb());
		assertTrue(shimmy.usesSneak());
		assertFalse(SimInput.fromKeyBits(shimmy.keysAt(0), 180).jump());
		flags.allowSneak = false;
		assertFalse(Primitives.forFlags(flags).stream().anyMatch(p -> p.name().equals("ladder-shimmy")));
	}
}
