package neon.dev.neonpk.core.sim;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the simulator against quantities that are documented, exactly known properties of
 * vanilla movement. If any of these drift, a plan that works in the simulator will miss in
 * the game, so these are the tests that matter most in the project.
 */
class PlayerSimTest {

	private static final double TIGHT = 1.0E-4;

	@Test
	@DisplayName("a standing jump peaks at exactly 1.2522 blocks")
	void standingJumpHeight() {
		PlayerSim sim = new PlayerSim(TestWorlds.flat());
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, 0.5, 0f);

		sim.tick(p, TestWorlds.jumpOnly());
		double peak = p.y;
		for (int i = 0; i < 30; i++) {
			sim.tick(p, SimInput.idle(0f));
			peak = Math.max(peak, p.y);
			if (p.onGround && i > 2) {
				break;
			}
		}

		assertEquals(1.2522, peak - TestWorlds.STAND_Y, TIGHT, "vanilla jump height");
		assertTrue(p.onGround, "should land again");
		assertEquals(TestWorlds.STAND_Y, p.y, TIGHT, "should land back on the floor");
	}

	@Test
	@DisplayName("walking and sprinting reach the documented 4.317 and 5.612 blocks/second")
	void terminalSpeeds() {
		PlayerSim sim = new PlayerSim(TestWorlds.flat());

		assertEquals(4.317, terminalSpeed(sim, false) * 20.0, 1.0E-3, "walking blocks/second");
		assertEquals(5.612, terminalSpeed(sim, true) * 20.0, 1.0E-3, "sprinting blocks/second");
	}

	/** Displacement on one tick once the speed has settled. */
	private double terminalSpeed(PlayerSim sim, boolean sprint) {
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, -20.5, 0f);
		SimInput in = TestWorlds.run(sprint);
		for (int i = 0; i < 80; i++) {
			sim.tick(p, in);
		}
		double before = p.z;
		sim.tick(p, in);
		return p.z - before;
	}

	@Test
	@DisplayName("fall damage starts after 3 blocks and is one half-heart per block after that")
	void fallDamage() {
		assertEquals(0, fallDamageFrom(3.0), "3 blocks is safe");
		assertEquals(1, fallDamageFrom(4.0));
		assertEquals(2, fallDamageFrom(5.0));
		assertEquals(7, fallDamageFrom(10.0));
		assertEquals(17, fallDamageFrom(20.0));
	}

	private double fallDamageFrom(double height) {
		PlayerSim sim = new PlayerSim(TestWorlds.flat());
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y + height, 0.5, 0f);
		p.onGround = false;
		for (int i = 0; i < 200 && !p.onGround; i++) {
			sim.tick(p, SimInput.idle(0f));
		}
		assertTrue(p.onGround, "should have landed");
		return p.damage;
	}

	@Test
	@DisplayName("a sprint jump clears a 3-block gap but not a 4-block one")
	void sprintJumpReach() {
		// In parkour terms these are the "4-block jump" (standard) and the "5-block jump",
		// which vanilla cannot do with a plain sprint jump.
		assertTrue(clearsGap(3), "a 3-block gap is a standard sprint jump");
		assertFalse(clearsGap(4), "a 4-block gap needs momentum tricks, not a plain sprint jump");
	}

	/** Tries every jump timing and reports whether any of them lands safely across. */
	private boolean clearsGap(int emptyBlocks) {
		PlayerSim sim = new PlayerSim(TestWorlds.gapOf(emptyBlocks));
		for (int jumpAt = 55; jumpAt < 90; jumpAt++) {
			PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, -20.5, 0f);
			boolean fell = false;
			for (int t = 0; t < 160; t++) {
				sim.tick(p, t == jumpAt ? TestWorlds.runJump(true) : TestWorlds.run(true));
				if (p.y < TestWorlds.STAND_Y - 0.5) {
					fell = true;
					break;
				}
				if (t > jumpAt + 2 && p.onGround && p.z > emptyBlocks + 0.5) {
					return true;
				}
			}
			if (!fell && p.z > emptyBlocks + 0.5) {
				return true;
			}
		}
		return false;
	}

	@Test
	@DisplayName("a 2-block-high ceiling stops the jump short")
	void headBonk() {
		PlayerSim sim = new PlayerSim(TestWorlds.withCeiling(2));
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, 0.5, 0f);

		sim.tick(p, TestWorlds.jumpOnly());
		double peak = p.y;
		for (int i = 0; i < 20; i++) {
			sim.tick(p, SimInput.idle(0f));
			peak = Math.max(peak, p.y);
		}

		// The ceiling sits 0.2 above the player's head, so the jump is cut off well
		// below the free-air 1.2522.
		assertTrue(peak - TestWorlds.STAND_Y < 0.25,
			"head should hit the ceiling, peaked at " + (peak - TestWorlds.STAND_Y));
		assertTrue(p.onGround, "should come back down");
	}

	@Test
	@DisplayName("sneaking at a ledge refuses to walk off it")
	void sneakEdgeProtection() {
		PlayerSim sim = new PlayerSim(TestWorlds.ledge(BlockProps.STONE));
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, -5.5, 0f);

		for (int i = 0; i < 120; i++) {
			sim.tick(p, TestWorlds.sneakForward());
		}

		assertTrue(p.onGround, "sneaking should never leave the ground here");
		assertEquals(TestWorlds.STAND_Y, p.y, TIGHT, "should not have fallen");
		assertTrue(p.z < 1.3, "should stop at the edge, stopped at z=" + p.z);
		assertTrue(p.z > 0.5, "should still have walked up to the edge, stopped at z=" + p.z);
	}

	@Test
	@DisplayName("walking off the same ledge without sneaking does fall")
	void withoutSneakYouFall() {
		PlayerSim sim = new PlayerSim(TestWorlds.ledge(BlockProps.STONE));
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, -5.5, 0f);

		for (int i = 0; i < 120; i++) {
			sim.tick(p, TestWorlds.run(false));
		}

		assertFalse(p.onGround, "should have walked off the edge");
		assertTrue(p.y < TestWorlds.STAND_Y - 5, "should be falling, y=" + p.y);
	}

	@Test
	@DisplayName("ice keeps momentum: same top speed as stone, but it glides")
	void iceIsSlippery() {
		PlayerSim onIce = new PlayerSim(TestWorlds.flatOf(TestWorlds.ice()));
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, -30.5, 0f);
		for (int i = 0; i < 200; i++) {
			onIce.tick(p, TestWorlds.run(true));
		}

		// Ice is not actually faster to sprint on — acceleration drops by the same cube of
		// the friction that the per-tick decay gains, landing within a few percent of stone.
		double perTick = p.horizontalSpeed() / (0.98 * PlayerSim.AIR_DRAG_HORIZONTAL);
		assertEquals(0.270, perTick, 1.0E-3, "sprint speed on ice, blocks/tick");

		// What ice really does is hold onto that speed once the keys are released.
		PlayerState glide = p.copy();
		double before = glide.z;
		for (int i = 0; i < 10; i++) {
			onIce.tick(glide, SimInput.idle(0f));
		}
		double icedDistance = glide.z - before;

		PlayerSim onStone = new PlayerSim(TestWorlds.flatOf(BlockProps.STONE));
		PlayerState stone = PlayerState.at(0.5, TestWorlds.STAND_Y, -30.5, 0f);
		for (int i = 0; i < 200; i++) {
			onStone.tick(stone, TestWorlds.run(true));
		}
		double stoneBefore = stone.z;
		for (int i = 0; i < 10; i++) {
			onStone.tick(stone, SimInput.idle(0f));
		}
		double stoneDistance = stone.z - stoneBefore;

		assertTrue(icedDistance > stoneDistance * 3.0,
			"ice should coast far further than stone: " + icedDistance + " vs " + stoneDistance);
	}

	@Test
	@DisplayName("slime cancels fall damage and bounces")
	void slimeBounces() {
		BlockGrid.Builder b = BlockGrid.builder(-5, 40, -5, 12, 60, 12);
		for (int x = -5; x < 7; x++) {
			for (int z = -5; z < 7; z++) {
				b.set(x, TestWorlds.FLOOR_Y, z, "slime", TestWorlds::slime);
			}
		}
		PlayerSim sim = new PlayerSim(b.build());
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y + 20, 0.5, 0f);
		p.onGround = false;

		for (int i = 0; i < 100 && !p.onGround; i++) {
			sim.tick(p, SimInput.idle(0f));
		}

		assertEquals(0.0, p.damage, "slime should cancel all fall damage");
		assertTrue(p.vy > 0.5, "should bounce back up, vy=" + p.vy);
	}

	@Test
	@DisplayName("the player steps up onto a slab without jumping")
	void stepUpOntoSlab() {
		BlockGrid.Builder b = BlockGrid.builder(-10, 50, -10, 30, 20, 40);
		for (int x = -10; x < 20; x++) {
			for (int z = -10; z < 30; z++) {
				b.set(x, TestWorlds.FLOOR_Y, z, "stone", () -> BlockProps.STONE);
				if (z >= 5) {
					b.set(x, TestWorlds.FLOOR_Y + 1, z, "slab", TestWorlds::slab);
				}
			}
		}
		PlayerSim sim = new PlayerSim(b.build());
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, 0.5, 0f);

		for (int i = 0; i < 60; i++) {
			sim.tick(p, TestWorlds.run(false));
		}

		assertEquals(TestWorlds.STAND_Y + 0.5, p.y, TIGHT, "should be standing on the slab");
		assertTrue(p.z > 6.0, "should have walked onto the slab, z=" + p.z);
	}

	@Test
	@DisplayName("a connected wall can be stepped onto from a stair in the same block layer")
	void stepOntoWallFromStair() {
		var b = BlockGrid.builder(8, -23, -22, 6, 8, 5);
		var wall = new BlockProps(new Aabb[] {
			new Aabb(.25, 0, .25, .75, 1.5, .75),
			new Aabb(.75, 0, .3125, 1, 1.5, .6875)
		}, .6F, 1, 1, 0, 0, "wall");
		var stair = new BlockProps(new Aabb[] {
			new Aabb(0, 0, 0, 1, .5, 1),
			new Aabb(0, .5, 0, .5, 1, 1)
		}, .6F, 1, 1, 0, 0, "stair");
		b.set(9, -21, -20, "wall", () -> wall);
		b.set(10, -21, -20, "stair", () -> stair);
		var p = PlayerState.at(10.333, -20, -19.5, 90);
		p.onGround = false;
		p.sprinting = true;
		p.prevForwardImpulse = true;
		p.vx = -.3245;
		p.vy = -.0784;
		new PlayerSim(b.build()).tick(p, SimInput.of(true, false, true, -90));
		assertEquals(-19.5, p.y, TIGHT, "wall top extends 0.5 blocks into the step-up search");
		assertTrue(p.x < 10.1 && p.onGround, "should move past the base of the wall: " + p);
	}

	@Test
	@DisplayName("lava is reported as a hazard rather than walked into")
	void lavaIsAHazard() {
		BlockProps lava = new BlockProps(new Aabb[0], 0.6F, 1.0F, 1.0F, 0.0F,
			BlockProps.FLAG_NO_COLLISION | BlockProps.FLAG_LAVA | BlockProps.FLAG_DANGEROUS, "lava");
		BlockGrid.Builder b = BlockGrid.builder(-10, 50, -10, 30, 20, 40);
		for (int x = -10; x < 20; x++) {
			for (int z = -10; z < 30; z++) {
				b.set(x, TestWorlds.FLOOR_Y, z, "stone", () -> BlockProps.STONE);
				if (z >= 5) {
					b.set(x, TestWorlds.FLOOR_Y + 1, z, "lava", () -> lava);
				}
			}
		}
		PlayerSim sim = new PlayerSim(b.build());
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, 0.5, 0f);

		boolean survived = sim.run(p, TestWorlds.run(true), 60);

		assertFalse(survived, "running into lava must fail the rollout");
		assertTrue(p.hazard);
	}

	private static void sim(PlayerSim sim, PlayerState p, SimInput in) {
		sim.tick(p, in);
	}
}
