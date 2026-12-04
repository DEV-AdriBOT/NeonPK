package neon.dev.neonpk.client;

import neon.dev.neonpk.core.config.Flags;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks, before anything moves, that the player is in a state the simulator actually models.
 *
 * <p>{@code PlayerSim} covers walking, running, jumping, climbing, ice, slabs and slime. It
 * does not model swimming, lava, elytra flight, riding, or the effects that change movement
 * constants. Planning anyway would produce a route that is wrong in a way nothing downstream
 * could detect — the search would be confident and the player would walk off a ledge.
 *
 * <p>So anything unmodelled is a refusal, not a warning. The one genuinely variable condition,
 * whether the player can sprint, is handled instead by planning without sprint and saying so,
 * because that is a real route rather than an invalid one.
 */
public final class Preflight {

	/** Effects that change the movement numbers the simulator hardcodes. */
	private static final List<ResolvedEffect> UNMODELLED_EFFECTS = List.of(
		new ResolvedEffect(MobEffects.LEVITATION, "levitation"),
		new ResolvedEffect(MobEffects.JUMP_BOOST, "jump boost"),
		new ResolvedEffect(MobEffects.SPEED, "speed"),
		new ResolvedEffect(MobEffects.SLOWNESS, "slowness"),
		new ResolvedEffect(MobEffects.SLOW_FALLING, "slow falling"),
		new ResolvedEffect(MobEffects.DOLPHINS_GRACE, "dolphin's grace")
	);

	private record ResolvedEffect(net.minecraft.core.Holder<MobEffect> effect, String name) {
	}

	/**
	 * The outcome of a check.
	 *
	 * @param blockers reasons not to plan at all
	 * @param notes    things that change the plan but do not invalidate it
	 */
	public record Result(List<String> blockers, List<String> notes) {

		public boolean ok() {
			return blockers.isEmpty();
		}
	}

	private Preflight() {
	}

	/**
	 * Inspects the player and the options.
	 *
	 * @param flags mutated in place when a condition changes what can be planned, so the
	 *              caller plans for the player it actually has
	 */
	public static Result check(Minecraft minecraft, Flags flags) {
		List<String> blockers = new ArrayList<>();
		List<String> notes = new ArrayList<>();

		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null) {
			blockers.add("not in a world");
			return new Result(blockers, notes);
		}

		// Auto-jump injects a jump the plan did not ask for, which desyncs on the first ledge.
		if (minecraft.options.autoJump().get()) {
			blockers.add("auto-jump is on and is not simulated; turn it off in Controls");
		}

		if (player.isPassenger()) {
			blockers.add("riding something; movement while mounted is not simulated");
		}
		if (player.isFallFlying()) {
			blockers.add("gliding on an elytra, which is not simulated");
		}
		if (player.getAbilities().flying) {
			blockers.add("creative flight is on; the plan assumes normal physics");
		}
		if (player.isInWater() || player.isUnderWater()) {
			blockers.add("in water; swimming is not simulated");
		}
		if (player.isInLava()) {
			blockers.add("in lava; lava movement is not simulated");
		}
		if (player.isSpectator()) {
			blockers.add("in spectator mode, so nothing would actually move");
		}

		for (ResolvedEffect candidate : UNMODELLED_EFFECTS) {
			if (player.hasEffect(candidate.effect())) {
				blockers.add("you have " + candidate.name()
					+ ", which changes the movement the simulator assumes");
			}
		}

		// Not a blocker: a real condition the solver is expected to handle. Food at 6 or
		// below means LocalPlayer.isSprintingPossible is false, so a plan that sprints
		// would never be reproduced.
		if (flags.allowSprint && !canSprint(player)) {
			flags.allowSprint = false;
			notes.add("food is " + player.getFoodData().getFoodLevel()
				+ ", so sprinting is impossible; planning without it");
		}

		if (!flags.noFallDamage) {
			notes.add(String.format("health is %.0f, so routes that would kill you are rejected "
				+ "(use --no-fall if this map has fall damage off)", player.getHealth()));
		}

		return new Result(blockers, notes);
	}

	/** Mirrors {@code LocalPlayer.hasEnoughFoodToDoExhaustiveManoeuvres}. */
	private static boolean canSprint(Player player) {
		return player.getAbilities().mayfly || player.getFoodData().getFoodLevel() > 6;
	}

	/** Prints the result and says whether to carry on. */
	public static boolean report(Result result, String action) {
		for (String note : result.notes()) {
			Chat.warn(note);
		}
		if (result.ok()) {
			return true;
		}
		Chat.error("cannot " + action + ":");
		for (String blocker : result.blockers()) {
			Chat.line(blocker);
		}
		return false;
	}
}
