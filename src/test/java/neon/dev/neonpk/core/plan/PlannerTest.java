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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Courses the planner has to solve, and ones it has to refuse.
 *
 * <p>Every plan is replayed through a fresh simulator and checked to actually arrive, so
 * these also guard against the planner and the executor drifting apart.
 */
class PlannerTest {

	/** Single blocks in a line with {@code gap} empty blocks between them. */
	private static Course pillars(int count, int gap, int rise) {
		BlockGrid.Builder builder = BlockGrid.builder(-40, 40, -40, 120, 60, 160);
		List<Checkpoint> checkpoints = new ArrayList<>();
		int z = 0;
		int y = 63;
		builder.set(0, y, 0, "stone", () -> BlockProps.STONE);
		for (int i = 0; i < count; i++) {
			z += gap + 1;
			y += rise;
			int blockY = y;
			int blockZ = z;
			builder.set(0, blockY, blockZ, "stone", () -> BlockProps.STONE);
			checkpoints.add(Checkpoint.of(0, blockY, blockZ));
		}
		return new Course(builder.build(), checkpoints, PlayerState.at(0.5, 64.0, 0.5, 0f));
	}

	private record Course(BlockGrid grid, List<Checkpoint> checkpoints, PlayerState start) {
	}

	@Test
	void pointToPointGoesAroundAWallWithoutJumping() {
		BlockGrid.Builder grid = BlockGrid.builder(-8, 60, -4, 17, 10, 23);
		for (int x = -6; x <= 6; x++) {
			for (int z = -2; z <= 16; z++) {
				grid.set(x, 63, z, "stone", () -> BlockProps.STONE);
			}
		}
		for (int x = -1; x <= 1; x++) {
			for (int y = 64; y <= 66; y++) {
				grid.set(x, y, 5, "stone", () -> BlockProps.STONE);
			}
		}
		Course course = new Course(grid.build(), List.of(Checkpoint.of(0, 63, 12)),
			PlayerState.at(0.5, 64.0, 0.5, 0F));
		Plan plan = solve(course, fastFlags());
		assertReplayArrives(course, plan);
		assertFalse(plan.inputs().stream().anyMatch(SimInput::jump));
		assertTrue(plan.states().stream().allMatch(s -> s.onGround));
	}

	@Test
	void stagedMovesChangeInputAndYawAtTheConfiguredTick() {
		var moves = Primitives.forFlags(fastFlags());
		var delayed = moves.stream().filter(p -> p.name().equals("jump-then-forward")
			&& p.earlyAir().ticks() == 2).findFirst().orElseThrow();
		assertEquals(Primitive.JUMP_KEY, delayed.keysAt(0));
		assertEquals(0, delayed.keysAt(1));
		assertEquals(0, delayed.keysAt(2));
		assertEquals(Primitive.FORWARD, delayed.keysAt(3));

		var arc = moves.stream().filter(p -> p.name().equals("arc-jump")).findFirst().orElseThrow();
		assertEquals(-45.0F, arc.yawOffsetAt(0));
		assertEquals(-45.0F, arc.yawOffsetAt(2));
		assertEquals(0.0F, arc.yawOffsetAt(3));
		var brake = moves.stream().filter(p -> p.name().equals("jump-then-brake")).findFirst().orElseThrow();
		assertTrue(SimInput.fromKeyBits(brake.keysAt(2), 0).forward());
		assertTrue(SimInput.fromKeyBits(brake.keysAt(3), 0).backward());
	}

	@Test
	void findsRunUpAndJumpInOneExpansion() {
		Course pillars = pillars(1, 3, 0);
		Course course = new Course(pillars.grid(), pillars.checkpoints(),
			PlayerState.at(0.5, 64.0, 0.4, 0F));
		Flags flags = fastFlags();
		flags.nodeBudget = 1;
		Plan plan = solve(course, flags);
		assertReplayArrives(course, plan);
		assertFalse(plan.inputs().getFirst().jump(), "the plan must take a run-up");
		assertTrue(plan.inputs().stream().anyMatch(SimInput::jump));
		assertEquals(1, plan.stats().nodesExpanded());
	}

	@Test
	void jumpsAcrossGapAndClimbsToHigherLanding() {
		BlockGrid.Builder grid = BlockGrid.builder(-5, 58, -5, 12, 18, 15);
		grid.set(0, 63, 0, "stone", () -> BlockProps.STONE);
		for (int y = 63; y <= 66; y++) {
			grid.set(0, y, 4, "stone", () -> BlockProps.STONE);
		}
		BlockProps ladder = new BlockProps(new neon.dev.neonpk.core.sim.Aabb[0],
			0.6F, 1F, 1F, 0F, BlockProps.FLAG_CLIMBABLE | BlockProps.FLAG_NO_COLLISION, "ladder");
		for (int y = 64; y <= 66; y++) {
			grid.set(0, y, 3, "ladder", () -> ladder);
		}
		Checkpoint grab = Checkpoint.onClimbable(0, 64, 3);
		Course course = new Course(grid.build(), List.of(grab, Checkpoint.of(0, 66, 4)),
			PlayerState.at(0.5, 64.0, 0.5, 0F));
		Plan plan = solve(course, fastFlags());
		assertReplayArrives(course, plan);
		PlayerState caught = plan.states().get(plan.checkpointTicks()[0] - 1);
		assertFalse(caught.onGround);
		assertTrue(grab.isReachedBy(caught.x, caught.y, caught.z, false));
		assertFalse(grab.isReachedBy(caught.x, 65.0, caught.z, false));
	}

	private static Plan solve(Course course, Flags flags) {
		Planner planner = new Planner(new PlayerSim(course.grid()), flags, new GeometricGuide());
		return planner.plan(course.start(), course.checkpoints());
	}

	@Test
	void transfersBetweenTheFirstTwoLaddersOfTheSavedCourse() {
		BlockGrid.Builder grid = BlockGrid.builder(130, -50, 64, 18, 19, 16);
		BlockProps northLadder = new BlockProps(new neon.dev.neonpk.core.sim.Aabb[] {
			new neon.dev.neonpk.core.sim.Aabb(0, 0, 13.0 / 16, 1, 1, 1)
		}, 0.6F, 1F, 1F, 0F, BlockProps.FLAG_CLIMBABLE, "ladder[north]");
		for (int y = -45; y <= -43; y++) {
			grid.set(136, y, 70, "quartz", () -> BlockProps.STONE);
		}
		for (int y = -43; y <= -41; y++) {
			grid.set(139, y, 72, "quartz", () -> BlockProps.STONE);
		}
		grid.set(136, -44, 69, "ladder[north]", () -> northLadder);
		grid.set(139, -41, 71, "ladder[north]", () -> northLadder);
		Checkpoint first = Checkpoint.onClimbable(136, -44, 69);
		Checkpoint second = Checkpoint.onClimbable(139, -41, 71);
		BlockGrid terrain = grid.build();
		for (double vx : new double[] {0, -0.12, 0.12}) {
			for (double vz : new double[] {0, -0.10, 0.10}) {
				if (vx < 0 && vz < 0) {
					continue; // outward momentum on both axes can already be unrecoverable
				}
				PlayerState start = PlayerState.at(136.2, -43.2, 69.15, 0);
				start.onGround = false;
				start.vx = vx;
				start.vz = vz;
				Course course = new Course(terrain, List.of(first, second), start);
				Plan plan = solve(course, fastFlags());
				assertTrue(plan.ok(), () -> "arrival vx=" + vx + ", vz=" + vz + ": " + plan.summary());
				assertReplayArrives(course, plan);
				assertTrue(plan.states().stream().anyMatch(s -> s.onGround && s.y >= -43 && s.y <= -42),
					"the transfer must find a takeoff surface before jumping to the next ladder");
			}
		}
	}

	@Test
	void approachesBothLaddersFromTheSavedCourseStartingPlatform() {
		BlockGrid.Builder grid = BlockGrid.builder(126, -52, 65, 26, 19, 16);
		var ladder = ladderShape(13.0 / 16, 1, "ladder[north]");
		var backLadder = ladderShape(0, 3.0 / 16, "ladder[south]");
		var frame = new BlockProps(new neon.dev.neonpk.core.sim.Aabb[] {
			new neon.dev.neonpk.core.sim.Aabb(0, 0, 0, 1, 13.0 / 16, 1)
		}, 0.6F, 1F, 1F, 0F, 0, "frame");
		var topSlab = new BlockProps(new neon.dev.neonpk.core.sim.Aabb[] {
			new neon.dev.neonpk.core.sim.Aabb(0, .5, 0, 1, 1, 1)
		}, 0.6F, 1F, 1F, 0F, 0, "slab");
		for (int x = 131; x <= 133; x++) {
			for (int z = 71; z <= 73; z++) {
				if (x == 132 && z == 72) {
					grid.set(x, -45, z, "frame", () -> frame);
				} else {
					grid.set(x, -45, z, "quartz", () -> BlockProps.STONE);
				}
			}
		}
		for (int y = -45; y <= -43; y++) {
			grid.set(136, y, 70, "quartz", () -> BlockProps.STONE);
			grid.set(136, y, 74, "quartz", () -> BlockProps.STONE);
			grid.set(139, y + 2, 72, "quartz", () -> BlockProps.STONE);
		}
		grid.set(136, -44, 69, "ladder[north]", () -> ladder);
		grid.set(136, -44, 75, "ladder[south]", () -> backLadder);
		grid.set(139, -41, 71, "ladder[north]", () -> ladder);
		grid.set(139, -41, 73, "ladder[south]", () -> backLadder);
		for (int z = 69; z <= 75; z++) {
			grid.set(144, -43, z, "slab", () -> topSlab);
			for (int x = 145; x <= 146; x++) {
				if (z == 69 || z == 75) {
					grid.set(x, -43, z, "slab", () -> topSlab);
				} else {
					grid.set(x, -43, z, "quartz", () -> BlockProps.STONE);
				}
			}
		}
		var first = Checkpoint.onClimbable(136, -44, 69);
		var second = Checkpoint.onClimbable(139, -41, 71);
		var finish = Checkpoint.of(144, -43, 72);
		BlockGrid terrain = grid.build();
		for (PlayerState start : List.of(
			PlayerState.at(132.68431377443233, -44.1875, 72.4573391784075, -89.7024F),
			PlayerState.at(132.5, -44.1875, 72.5, 0F),
			PlayerState.at(133.5, -44.0, 72.5, 90F))) {
			start.vy = -0.0784000015258789;
			var course = new Course(terrain, List.of(first, second, finish), start);
			Plan plan = solve(course, fastFlags());
			assertTrue(plan.ok(), () -> "start " + start + ": " + plan.summary());
			assertReplayArrives(course, plan);
			for (int i = 0; i < 2; i++) {
				PlayerState arrived = plan.stateAt(plan.checkpointTicks()[i] - 1);
				assertTrue(course.checkpoints().get(i).isReachedBy(arrived.x, arrived.y, arrived.z, arrived.onGround));
			}
		}
	}

	private static BlockProps ladderShape(double minZ, double maxZ, String name) {
		return new BlockProps(new neon.dev.neonpk.core.sim.Aabb[] {
			new neon.dev.neonpk.core.sim.Aabb(0, 0, minZ, 1, 1, maxZ)
		}, 0.6F, 1F, 1F, 0F, BlockProps.FLAG_CLIMBABLE, name);
	}

	@Test
	void routesBetweenOffsetLaddersOnTheSavedCourse() {
		BlockGrid.Builder grid = BlockGrid.builder(123, -30, 65, 17, 18, 14);
		var north = ladderShape(13.0 / 16, 1, "ladder[north]");
		var south = ladderShape(0, 3.0 / 16, "ladder[south]");
		var slab = new BlockProps(new neon.dev.neonpk.core.sim.Aabb[] {
			new neon.dev.neonpk.core.sim.Aabb(0, 0, 0, 1, .5, 1)
		}, .6F, 1F, 1F, 0F, 0, "bottom_slab");
		for (int[] pillar : new int[][] {
			{137, -26, -24, 72}, {133, -25, -23, 71}, {130, -23, -21, 74}, {130, -22, -20, 69}
		}) {
			for (int y = pillar[1]; y <= pillar[2]; y++) {
				grid.set(pillar[0], y, pillar[3], "quartz", () -> BlockProps.STONE);
			}
			grid.set(pillar[0], pillar[2] + 1, pillar[3], "bottom_slab", () -> slab);
		}
		grid.set(133, -24, 72, "ladder[south]", () -> south);
		grid.set(137, -25, 73, "ladder[south]", () -> south);
		grid.set(130, -22, 73, "ladder[north]", () -> north);
		grid.set(130, -21, 70, "ladder[south]", () -> south);
		PlayerState start = PlayerState.at(137.5, -24.45, 73.49, 90F);
		start.onGround = false;
		start.vy = 0.11760000228881836;
		Course course = new Course(grid.build(), List.of(
			Checkpoint.onClimbable(133, -24, 72), Checkpoint.onClimbable(130, -21, 70)), start);
		assertReplayArrives(course, solve(course, fastFlags()));
	}

	private static Flags fastFlags() {
		Flags flags = new Flags();
		flags.useLibrary = false;
		// Bound the search by nodes, not wall-clock time, so a loaded CI runner gets the
		// same answer as a fast desktop. The time limit is only a safety net.
		flags.nodeBudget = 20_000;
		flags.timeBudgetMs = 120_000;
		return flags;
	}

	/** Replays the plan in a fresh simulator and asserts it ends on the last checkpoint. */
	private static void assertReplayArrives(Course course, Plan plan) {
		assertTrue(plan.ok(), () -> "expected a route, got: " + plan.summary());

		PlayerSim sim = new PlayerSim(course.grid());
		PlayerState state = course.start().copy();
		for (SimInput input : plan.inputs()) {
			sim.tick(state, input);
		}

		Checkpoint last = course.checkpoints().get(course.checkpoints().size() - 1);
		assertTrue(last.isReachedBy(state.x, state.y, state.z, state.onGround),
			() -> "replaying the plan did not arrive at " + last + ", ended at " + state);
		assertFalse(state.hazard, "the replay walked into a hazard");
		if (last.mustLand()) {
			// A landing finish is only finished if the character can stay there: the plan
			// must not hand back control while it is still sliding towards the edge.
			assertTrue(state.horizontalSpeed() < 1.0E-3,
				() -> "the plan ended still moving at " + state.horizontalSpeed()
					+ " on a landing finish: " + state);
		}

		// The plan's own recorded states must match the replay, or the executor's drift
		// detection would be comparing against fiction.
		PlayerState predicted = plan.stateAt(plan.ticks() - 1);
		assertEquals(predicted.x, state.x, 1.0E-9, "plan state x");
		assertEquals(predicted.y, state.y, 1.0E-9, "plan state y");
		assertEquals(predicted.z, state.z, 1.0E-9, "plan state z");
	}

	@Test
	@DisplayName("hops a line of pillars with 2-block gaps")
	void twoBlockGaps() {
		Course course = pillars(6, 2, 0);
		Plan plan = solve(course, fastFlags());
		assertReplayArrives(course, plan);
		assertEquals(6, plan.checkpointTicks().length);
	}

	@Test
	@DisplayName("hops a line of pillars with 3-block gaps, the standard sprint jump")
	void threeBlockGaps() {
		Course course = pillars(5, 3, 0);
		Plan plan = solve(course, fastFlags());
		assertReplayArrives(course, plan);
	}

	@Test
	@DisplayName("climbs a staircase of pillars")
	void climbsUp() {
		Course course = pillars(5, 1, 1);
		Plan plan = solve(course, fastFlags());
		assertReplayArrives(course, plan);
	}

	@Test
	@DisplayName("descends a staircase of pillars without taking damage")
	void descends() {
		Course course = pillars(5, 2, -1);
		Plan plan = solve(course, fastFlags());
		assertReplayArrives(course, plan);

		PlayerState end = plan.stateAt(plan.ticks() - 1);
		assertEquals(0.0, end.damage, "a 1-block drop must not hurt");
	}

	@Test
	@DisplayName("refuses a gap nothing can clear")
	void refusesTheImpossible() {
		Course course = pillars(2, 6, 0);
		Flags flags = fastFlags();
		flags.timeBudgetMs = 1500;

		Plan plan = solve(course, flags);

		assertFalse(plan.ok(), "a 6-block gap is not jumpable");
		assertEquals(0, plan.stats().failedLeg(), "should fail on the first leg");
		assertTrue(plan.stats().message().contains("checkpoint 1"),
			() -> "the message should say which checkpoint: " + plan.stats().message());
	}

	@Test
	@DisplayName("a long drop is refused by default and allowed by --no-fall")
	void bigDropNeedsTheFlag() {
		BlockGrid.Builder builder = BlockGrid.builder(-40, 40, -40, 120, 60, 120);
		for (int x = -2; x <= 2; x++) {
			for (int z = -2; z <= 2; z++) {
				builder.set(x, 63, z, "stone", () -> BlockProps.STONE);
			}
		}
		for (int x = -2; x <= 2; x++) {
			for (int z = 8; z <= 12; z++) {
				builder.set(x, 51, z, "stone", () -> BlockProps.STONE);
			}
		}
		Course course = new Course(builder.build(), List.of(Checkpoint.of(0, 51, 10)),
			PlayerState.at(0.5, 64.0, -1.5, 0f));

		Flags careful = fastFlags();
		careful.timeBudgetMs = 1500;
		assertFalse(solve(course, careful).ok(), "a 12-block drop hurts, so it must be refused");

		Flags reckless = fastFlags();
		reckless.noFallDamage = true;
		Plan plan = solve(course, reckless);
		assertReplayArrives(course, plan);
		assertTrue(plan.stateAt(plan.ticks() - 1).damage > 0,
			"the route is only available because damage is allowed");
	}

	@Test
	@DisplayName("--no-sprint is respected, and makes long gaps unreachable")
	void respectsNoSprint() {
		Course course = pillars(3, 3, 0);

		Flags noSprint = fastFlags();
		noSprint.allowSprint = false;
		noSprint.timeBudgetMs = 1500;
		Plan plan = solve(course, noSprint);

		assertFalse(plan.ok(), "a 3-block gap needs a sprint jump");

		// And none of the moves offered to the search used sprint.
		Planner planner = new Planner(new PlayerSim(course.grid()), noSprint, new GeometricGuide());
		assertTrue(planner.primitives().stream().noneMatch(Primitive::usesSprint),
			"no move should sprint when --no-sprint is set");
	}

	@Test
	@DisplayName("the plan carries momentum through checkpoints instead of stopping at each")
	void keepsMomentum() {
		Course course = pillars(5, 2, 0);
		Plan plan = solve(course, fastFlags());
		assertTrue(plan.ok());

		// Sample the speed when passing the middle checkpoints: a bot that halted at every
		// checkpoint would be near zero at each one.
		int[] ticks = plan.checkpointTicks();
		double slowest = Double.MAX_VALUE;
		for (int i = 1; i < ticks.length - 1; i++) {
			slowest = Math.min(slowest, plan.stateAt(ticks[i] - 1).horizontalSpeed());
		}
		assertTrue(slowest > 0.05,
			"should still be moving at intermediate checkpoints, slowest was " + slowest);
	}
}
