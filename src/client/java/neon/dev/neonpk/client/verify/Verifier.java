package neon.dev.neonpk.client.verify;

import neon.dev.neonpk.client.Chat;
import neon.dev.neonpk.client.capture.WorldCapture;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import neon.dev.neonpk.core.sim.SimInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks the simulator against the real game by recording the player and replaying them.
 *
 * <p>Every number in {@link PlayerSim} was read off the 26.2 source and pinned by unit
 * tests, but a unit test can only prove the simulator agrees with what I believed the game
 * does. This proves it agrees with the game itself: run around, jump off things, and the
 * drift between the recording and the replay is the simulator's real error. If it is not
 * essentially zero, a plan that works in the search will miss in the world, so this is the
 * measurement that matters.
 */
public final class Verifier {

	/** Drift above this means the simulator and the game genuinely disagree. */
	private static final double SUSPICIOUS_DRIFT = 0.01;

	private record Sample(double x, double y, double z, double vx, double vy, double vz,
	                      boolean onGround, boolean sprinting, boolean crouching, SimInput input) {
	}

	private static boolean recording;
	private static int ticksLeft;
	private static final List<Sample> samples = new ArrayList<>();

	private Verifier() {
	}

	public static boolean isRecording() {
		return recording;
	}

	public static void start(int ticks) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			Chat.error("join a world first");
			return;
		}
		samples.clear();
		ticksLeft = Math.max(20, ticks);
		recording = true;
		Chat.good("recording " + ticksLeft + " ticks (" + ticksLeft / 20 + "s): move and jump around");
	}

	public static void stop() {
		if (!recording) {
			return;
		}
		recording = false;
		report();
	}

	/**
	 * Called at the start of each client tick. At this point the player's position is the
	 * result of the previous tick, and its keys are the ones that produced it, which is
	 * exactly the pairing the replay needs.
	 */
	public static void onClientTick(Minecraft minecraft) {
		if (!recording) {
			return;
		}
		LocalPlayer player = minecraft.player;
		if (player == null) {
			recording = false;
			return;
		}

		var keys = player.input.keyPresses;
		samples.add(new Sample(
			player.getX(), player.getY(), player.getZ(),
			player.getDeltaMovement().x, player.getDeltaMovement().y, player.getDeltaMovement().z,
			player.onGround(), player.isSprinting(), player.isCrouching(),
			new SimInput(keys.forward(), keys.backward(), keys.left(), keys.right(),
				keys.jump(), keys.shift(), keys.sprint(), player.getYRot())
		));

		if (--ticksLeft <= 0) {
			recording = false;
			report();
		}
	}

	private static void report() {
		Minecraft minecraft = Minecraft.getInstance();
		if (samples.size() < 3 || minecraft.level == null) {
			Chat.warn("not enough recorded to compare");
			samples.clear();
			return;
		}

		// A region that covers everywhere the player went, with room for the physics.
		double minX = Double.MAX_VALUE;
		double minY = Double.MAX_VALUE;
		double minZ = Double.MAX_VALUE;
		double maxX = -Double.MAX_VALUE;
		double maxY = -Double.MAX_VALUE;
		double maxZ = -Double.MAX_VALUE;
		for (Sample sample : samples) {
			minX = Math.min(minX, sample.x);
			minY = Math.min(minY, sample.y);
			minZ = Math.min(minZ, sample.z);
			maxX = Math.max(maxX, sample.x);
			maxY = Math.max(maxY, sample.y);
			maxZ = Math.max(maxZ, sample.z);
		}

		int pad = 6;
		int originX = (int) Math.floor(minX) - pad;
		int originY = (int) Math.floor(minY) - pad;
		int originZ = (int) Math.floor(minZ) - pad;
		int sizeX = (int) Math.floor(maxX) - originX + pad + 1;
		int sizeY = (int) Math.floor(maxY) - originY + pad + 1;
		int sizeZ = (int) Math.floor(maxZ) - originZ + pad + 1;

		BlockGrid grid = WorldCapture.capture(minecraft.level, originX, originY, originZ,
			sizeX, sizeY, sizeZ);
		PlayerSim sim = new PlayerSim(grid);

		Sample first = samples.get(0);
		PlayerState state = new PlayerState();
		state.x = first.x;
		state.y = first.y;
		state.z = first.z;
		state.vx = first.vx;
		state.vy = first.vy;
		state.vz = first.vz;
		state.onGround = first.onGround;
		state.sprinting = first.sprinting;
		state.crouching = first.crouching;
		state.yaw = first.input.yaw();

		double worst = 0.0;
		int worstTick = 0;
		double worstVertical = 0.0;
		int divergedAt = -1;

		for (int i = 1; i < samples.size(); i++) {
			Sample sample = samples.get(i);
			sim.tick(state, sample.input);

			double dx = state.x - sample.x;
			double dy = state.y - sample.y;
			double dz = state.z - sample.z;
			double drift = Math.sqrt(dx * dx + dy * dy + dz * dz);
			if (drift > worst) {
				worst = drift;
				worstTick = i;
				worstVertical = Math.abs(dy);
			}
			if (divergedAt < 0 && drift > SUSPICIOUS_DRIFT) {
				divergedAt = i;
			}
		}

		Chat.info(String.format("replayed %d ticks: worst drift %.6f blocks at tick %d (vertical %.6f)",
			samples.size() - 1, worst, worstTick, worstVertical));
		if (worst < SUSPICIOUS_DRIFT) {
			Chat.good("the simulator matches the game");
		} else {
			Chat.warn("they disagree from tick " + divergedAt
				+ "; plans will not be reliable until that is fixed");
			Sample sample = samples.get(worstTick);
			Chat.line(String.format("game: %.4f %.4f %.4f", sample.x, sample.y, sample.z));
			Chat.line(String.format("sim:  replay ended at %.4f %.4f %.4f", state.x, state.y, state.z));
			Chat.line("most likely causes: auto-jump, a status effect, or a server correcting you");
		}

		samples.clear();
	}
}
