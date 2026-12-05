package neon.dev.neonpk.core.sim;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the three pieces of 26.2 movement that this simulator originally got wrong. Each was
 * found by reading the decompiled source rather than by a failing test, so each gets a test
 * that would fail again if the constant or the ordering were reverted.
 */
class AirControlTest {

	@Test
	@DisplayName("sprinting accelerates harder in mid-air than walking, per Player.getFlyingSpeed")
	void sprintingHasStrongerAirControl() {
		// Player.getFlyingSpeed(): isSprinting() ? 0.025999999F : 0.02F. Using the walking
		// value for both made every sprint jump land 0.292 blocks short of where the game
		// actually puts the player.
		assertEquals(0.025999999F, PlayerSim.FLYING_SPEED_SPRINTING,
			"sprinting air acceleration");
		assertEquals(0.02F, PlayerSim.FLYING_SPEED, "walking air acceleration");

		double sprintReach = airborneReach(true);
		double walkReach = airborneReach(false);
		assertTrue(sprintReach > walkReach,
			"a sprint jump must out-reach a walk jump, got " + sprintReach + " vs " + walkReach);

		// The measured figure, so a change in the physics shows up here as a number.
		assertEquals(3.629, sprintReach, 0.001, "sprint jump horizontal reach");
	}

	@Test
	@DisplayName("crouching follows the sneak key one tick late, as LocalPlayer.aiStep reads it")
	void crouchingLagsOneTick() {
		// LocalPlayer.aiStep reads isShiftKeyDown() before input.tick() installs this
		// tick's keys, so the first tick of sneak is still a standing tick.
		PlayerSim sim = new PlayerSim(TestWorlds.flat());
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, 0.5, 0f);

		sim.tick(p, TestWorlds.sneakForward());
		assertFalse(p.crouching, "the tick the sneak key goes down is still standing");

		sim.tick(p, TestWorlds.sneakForward());
		assertTrue(p.crouching, "the tick after, the player is crouching");

		// And it lets go one tick late too.
		sim.tick(p, TestWorlds.run(false));
		assertTrue(p.crouching, "the tick the key is released is still crouching");
		sim.tick(p, TestWorlds.run(false));
		assertFalse(p.crouching, "the tick after, the player is standing again");
	}

	@Test
	@DisplayName("a 1.5-block ceiling forces a crouch with no sneak key held")
	void lowCeilingForcesCrouch() {
		// crouching = canFit(CROUCHING) && (shift || !canFit(STANDING)). Without the
		// second half the simulator walks a 1.8-high player through a 1.5-high tunnel.
		BlockGrid grid = TestWorlds.withSlabCeiling();
		PlayerSim sim = new PlayerSim(grid);
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, 0.5, 0f);

		sim.tick(p, TestWorlds.run(false));
		assertTrue(p.crouching,
			"a player who cannot stand up must be crouching even with shift up");
	}

	@Test
	@DisplayName("sneaking on a ladder stops the slide, as handleOnClimbable special-cases it")
	void sneakHoldsOnALadder() {
		// LivingEntity.handleOnClimbable zeroes a downward velocity when
		// isSuppressingSlidingDownLadder() (that is, shift) and the block is not
		// scaffolding. The user's courses have 21 ladders in them, so this is not academic.
		PlayerSim sim = new PlayerSim(TestWorlds.ladderColumn(8));
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y + 4, 0.5, 0f);
		p.onGround = false;

		// Sliding first: without sneak the player descends at the clamped ladder speed.
		double before = p.y;
		for (int i = 0; i < 5; i++) {
			sim.tick(p, SimInput.idle(0f));
		}
		assertTrue(p.y < before, "a player on a ladder with no keys slides down");

		// Now hold sneak: the descent stops dead.
		double held = p.y;
		for (int i = 0; i < 10; i++) {
			sim.tick(p, TestWorlds.shiftOnly());
		}
		assertEquals(held, p.y, 1.0E-9,
			"holding sneak on a ladder must hold the player in place");
	}

	@Test
	void ladderBoostUsesPositionAfterMovement() {
		PlayerSim sim = new PlayerSim(TestWorlds.ladderColumn(8));
		PlayerState entering = PlayerState.at(-0.02, TestWorlds.STAND_Y + 2, 0.5, 0F);
		entering.onGround = false;
		entering.vx = 0.08;
		sim.tick(entering, TestWorlds.jumpOnly());
		assertTrue(entering.x >= 0);
		assertTrue(entering.vy > 0, "holding jump boosts on the tick the player enters the ladder");

		PlayerState leaving = PlayerState.at(0.02, TestWorlds.STAND_Y + 2, 0.5, 0F);
		leaving.onGround = false;
		leaving.vx = -0.08;
		sim.tick(leaving, TestWorlds.jumpOnly());
		assertTrue(leaving.x < 0);
		assertTrue(leaving.vy < 0, "holding jump does not boost after leaving the ladder");
	}

	/** Horizontal distance covered from the launch tick until landing, at a steady run-up. */
	private static double airborneReach(boolean sprint) {
		PlayerSim sim = new PlayerSim(TestWorlds.gapOf(0));
		PlayerState p = PlayerState.at(0.5, TestWorlds.STAND_Y, 0.5, 0f);

		for (int i = 0; i < 40; i++) {
			sim.tick(p, TestWorlds.run(sprint));
		}

		double launchZ = p.z;
		sim.tick(p, TestWorlds.runJump(sprint));
		while (!p.onGround && p.tick < 200) {
			sim.tick(p, TestWorlds.run(sprint));
		}
		return p.z - launchZ;
	}
}
