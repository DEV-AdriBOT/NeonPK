package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.route.Vec3d;
import neon.dev.neonpk.core.sim.PlayerState;

/**
 * The part of the search the network is allowed to influence.
 *
 * <p>The search itself stays in charge of what is actually possible — it only ever accepts a
 * move the simulator says works — so a badly trained guide makes the search slower, never
 * wrong. That is the whole point of putting the learned part here and nowhere else.
 */
public interface Guide {

	/** Estimated ticks still needed to reach {@code goal}. Lower is explored first. */
	double estimateTicks(PlayerState state, Vec3d goal);

	/**
	 * A nudge to the cost of trying {@code primitive} from {@code state}, in ticks.
	 * Negative means "try this first". Returning 0 leaves the ordering to the heuristic.
	 */
	default double bias(PlayerState state, Vec3d goal, Primitive primitive) {
		return 0.0;
	}

	/** A short human-readable name, shown by {@code %pk status}. */
	default String describe() {
		return getClass().getSimpleName();
	}
}
