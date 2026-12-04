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

		/** Copies the recorded state into a simulator state, for the single-step check. */
		PlayerState toState() {
			PlayerState state = new PlayerState();
			applyTo(state);
			return state;
		}

		/**
		 * Overwrites only what the game actually reports, leaving the simulator's own
		 * bookkeeping alone.
		 *
		 * <p>{@code noJumpDelay}, {@code sprintTriggerTime} and the previous tick's keys are
		 * not readable from {@link net.minecraft.client.player.LocalPlayer}, so resetting
		 * them every step would be inventing state. In particular a fresh
		 * {@code noJumpDelay} of 0 lets the simulator jump again during the game's ten-tick
		 * cooldown, which then applies ground acceleration where the game applies the much
		 * smaller air acceleration — and that is a measurement artefact, not a physics bug.
		 */
		void applyTo(PlayerState state) {
			state.x = x;
			state.y = y;
			state.z = z;
			state.vx = vx;
			state.vy = vy;
			state.vz = vz;
			state.onGround = onGround;
			state.sprinting = sprinting;
			state.crouching = crouching;
			state.yaw = input.yaw();
		}

		double horizontalSpeed() {
			return Math.sqrt(vx * vx + vz * vz);
		}

		String keys() {
			StringBuilder out = new StringBuilder();
			if (input.forward()) out.append('W');
			if (input.backward()) out.append('S');
			if (input.left()) out.append('A');
			if (input.right()) out.append('D');
			if (input.jump()) out.append("+jump");
			if (input.shift()) out.append("+sneak");
			if (input.sprint()) out.append("+sprintkey");
			return out.isEmpty() ? "none" : out.toString();
		}
	}

	/** One tick where the simulator and the game disagreed, with enough context to fix it. */
	/**
	 * One tick where the simulator and the game disagreed.
	 *
	 * @param before the state the tick started from
	 * @param applied the input that drove the tick. This is the <i>next</i> sample's input,
	 *                not {@code before}'s: a sample records the keys that produced the
	 *                position it was taken at, so the keys driving the step from
	 *                {@code before} to the next position are the next sample's. Printing
	 *                {@code before}'s keys here showed every jump one tick too early.
	 */
	private record Divergence(int tick, double error, double velocityError, String blockBelow,
	                          Sample before, Sample applied, double dx, double dy, double dz,
	                          boolean horizontalCollision, boolean verticalCollision,
	                          boolean steppedUp, boolean simSprinting, boolean gameSprinting)
		implements Comparable<Divergence> {

		/** The one piece of state that silently changes a jump's reach by 0.2 blocks. */
		boolean sprintDisagrees() {
			return simSprinting != gameSprinting;
		}

		@Override
		public int compareTo(Divergence other) {
			return Double.compare(other.error, error);
		}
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
			// Same split pairing as the single-step check: this tick's keys, last tick's yaw.
			sim.tick(state, inputForStep(samples.get(i - 1), sample));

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

		singleStepReport(sim, grid);

		if (worst < SUSPICIOUS_DRIFT) {
			Chat.good("the simulator matches the game");
		} else {
			Chat.warn("free-running replay diverges from tick " + divergedAt);
		}

		samples.clear();
	}

	/**
	 * Re-runs every tick from the <i>recorded</i> state instead of the simulated one.
	 *
	 * <p>The free-running replay above answers "does a long plan hold together", which is the
	 * number that matters, but it is useless for finding a bug: one bad tick poisons every
	 * tick after it, so the worst drift is always at the end and always points at the wrong
	 * place. Feeding the real state back in each tick isolates the error to the tick that
	 * actually caused it, and reports what the player was doing at the time — which block was
	 * underfoot, whether they were sprinting, which keys were down. That is usually enough to
	 * name the missing piece of physics outright.
	 */
	private static void singleStepReport(PlayerSim sim, BlockGrid grid) {
		List<Divergence> worst = new ArrayList<>();
		double total = 0.0;
		int counted = 0;

		// One state carried across the whole recording: the observable fields are snapped
		// back to the game every tick, the hidden bookkeeping is allowed to evolve.
		PlayerState state = samples.get(0).toState();

		for (int i = 0; i + 1 < samples.size(); i++) {
			Sample before = samples.get(i);
			Sample after = samples.get(i + 1);

			before.applyTo(state);
			sim.tick(state, inputForStep(before, after));

			double dx = state.x - after.x();
			double dy = state.y - after.y();
			double dz = state.z - after.z();
			double error = Math.sqrt(dx * dx + dy * dy + dz * dz);

			double dvx = state.vx - after.vx();
			double dvy = state.vy - after.vy();
			double dvz = state.vz - after.vz();
			double velocityError = Math.sqrt(dvx * dvx + dvy * dvy + dvz * dvz);

			total += error;
			counted++;
			// A step-up is the one move that raises the player without a jump, so flagging it
			// separates "the collision resolution is wrong" from "the free movement is wrong".
			boolean steppedUp = state.y > before.y() + 1.0E-9 && before.onGround();
			worst.add(new Divergence(i + 1, error, velocityError, blockBelow(grid, before), before,
				after, dx, dy, dz, state.horizontalCollision, state.verticalCollision, steppedUp,
				state.sprinting, after.sprinting()));
		}

		if (counted == 0) {
			return;
		}

		java.util.Collections.sort(worst);
		double mean = total / counted;
		Chat.info(String.format("single-tick error: mean %.6f, worst %.6f blocks",
			mean, worst.get(0).error()));

		if (worst.get(0).error() < 1.0E-4) {
			Chat.good("every individual tick matches; the drift above is just accumulation");
			return;
		}

		Chat.warn("the ticks that actually disagree:");
		int shown = 0;
		for (Divergence d : worst) {
			if (d.error() < 1.0E-4 || shown >= 6) {
				break;
			}
			shown++;
			Sample s = d.before();
			Chat.line(String.format("tick %d: off %.5f = x%+.5f y%+.5f z%+.5f  (v %.5f)",
				d.tick(), d.error(), d.dx(), d.dy(), d.dz(), d.velocityError()));
			Chat.line(String.format("    on %s, %s%s, speed %.4f, keys %s%s%s%s",
				d.blockBelow(),
				s.onGround() ? "ground" : "air",
				s.sprinting() ? " sprinting" : "",
				s.horizontalSpeed(), d.applied().keys(),
				d.horizontalCollision() ? ", hit a wall" : "",
				d.steppedUp() ? ", stepped up" : "",
				d.sprintDisagrees()
					? String.format(", SPRINT DISAGREES sim=%s game=%s",
						d.simSprinting(), d.gameSprinting())
					: ""));
		}

		// Name the pattern rather than leaving six numbers on screen.
		int vertical = 0;
		int stepped = 0;
		int collided = 0;
		int sprintMismatch = 0;
		int bad = 0;
		for (Divergence d : worst) {
			if (d.error() < 1.0E-4) {
				continue;
			}
			bad++;
			if (Math.abs(d.dy()) > Math.hypot(d.dx(), d.dz())) {
				vertical++;
			}
			if (d.steppedUp()) {
				stepped++;
			}
			if (d.horizontalCollision()) {
				collided++;
			}
			if (d.sprintDisagrees()) {
				sprintMismatch++;
			}
		}
		Chat.info(String.format("%d ticks disagree: %d vertical, %d stepped up, %d hit a wall, %d sprint mismatch",
			bad, vertical, stepped, collided, sprintMismatch));
		if (sprintMismatch > 0) {
			Chat.line("sprint state is what decides the 0.2 jump boost, so that is the bug");
		} else if (bad > 0 && collided == bad) {
			Chat.line("every one involves hitting a wall, so the bug is in collision resolution");
		}
	}

	/**
	 * The input that actually drove the step from {@code before} to {@code after}.
	 *
	 * <p>Keys and yaw are sampled at different points in the frame, so they pair differently
	 * and bundling them from one sample is necessarily wrong for one of them:
	 *
	 * <ul>
	 *   <li>{@code ClientInput.tick()} runs <i>inside</i> the player tick, so the keys a tick
	 *       used are only visible at the start of the <i>next</i> tick — they come from
	 *       {@code after}.</li>
	 *   <li>{@code MouseHandler.handleAccumulatedMovement()} is called from
	 *       {@code Minecraft.runTick}, in the render section <i>after</i> the tick loop, so
	 *       the yaw a tick used is still in place at the start of that same tick — it comes
	 *       from {@code before}.</li>
	 * </ul>
	 *
	 * <p>Taking the yaw from {@code after} shows up only while the mouse is moving, only in
	 * the horizontal error, and never in the vertical one — which is exactly the signature
	 * the recordings showed, and why a bot-driven run, where the yaw is set outright and no
	 * mouse is involved, reported zero drift.
	 */
	private static SimInput inputForStep(Sample before, Sample after) {
		return after.input().withYaw(before.input().yaw());
	}

	/** The block the movement code reads friction from: {@code getOnPos(0.500001f)}. */
	private static String blockBelow(BlockGrid grid, Sample sample) {
		int x = (int) Math.floor(sample.x());
		int y = (int) Math.floor(sample.y() - 0.500001);
		int z = (int) Math.floor(sample.z());
		String name = grid.at(x, y, z).name();
		// BlockProps carries Block.toString(), which is "Block{minecraft:packed_ice}".
		int open = name.indexOf('{');
		int close = name.lastIndexOf('}');
		if (open >= 0 && close > open) {
			name = name.substring(open + 1, close);
		}
		return name.replace("minecraft:", "");
	}
}
