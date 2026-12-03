package neon.dev.neonpk.client.exec;

import neon.dev.neonpk.core.sim.SimInput;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

/**
 * Feeds the plan to the player in place of the keyboard.
 *
 * <p>Replacing the player's {@code ClientInput} outright, rather than faking key presses, is
 * what makes the run match the simulation: the game reads the keys from here at exactly the
 * point in the tick where it would normally read the keyboard, and the yaw is set in the same
 * breath, so the movement code sees precisely the input the planner simulated.
 */
public final class PlanInput extends ClientInput {

	private final LocalPlayer player;
	private SimInput desired;

	public PlanInput(LocalPlayer player) {
		this.player = player;
	}

	/** The input to apply on the next tick, or null to stand still. */
	public void set(SimInput input) {
		this.desired = input;
	}

	@Override
	public void tick() {
		if (desired == null) {
			keyPresses = Input.EMPTY;
			moveVector = Vec2.ZERO;
			return;
		}

		// The planner decides where to look; a run would desync instantly otherwise.
		player.setYRot(desired.yaw());
		player.setXRot(0.0F);

		keyPresses = new Input(
			desired.forward(),
			desired.backward(),
			desired.left(),
			desired.right(),
			desired.jump(),
			desired.shift(),
			desired.sprint()
		);

		// Mirrors KeyboardInput.tick: raw impulses, normalised.
		moveVector = new Vec2(desired.leftImpulse(), desired.forwardImpulse()).normalized();
	}
}
