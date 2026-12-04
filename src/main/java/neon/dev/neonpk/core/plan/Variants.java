package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.config.Flags;

import java.util.ArrayList;
import java.util.List;

/**
 * The search settings to try when one attempt is not enough.
 *
 * <p>Weighted A* is not complete: a weight that races to the goal finds a four-block jump
 * instantly and gives up on a course that needs a run-up, while a near-admissible weight does
 * the opposite and is far slower. Neither setting is right for every course, so a single
 * attempt with one set of flags fails on courses that are perfectly solvable.
 *
 * <p>That is not a theory. Practice sweeps these variants over minutes and lands jumps that a
 * single default-flag search then reported as unreachable — the same jump, the same world. A
 * run has to sweep the same space or it will keep contradicting what practice just proved.
 *
 * <p>Ordered cheapest-first: the settings that solve the common case come first, so a simple
 * course still resolves in one attempt.
 */
public final class Variants {

	private Variants() {
	}

	/**
	 * Builds the variants to try, in order.
	 *
	 * @param base the user's flags; every variant keeps the ones that express intent
	 *             (damage rules, sprint and sneak permission, tolerance) and only varies how
	 *             the search explores
	 */
	public static List<Flags> of(Flags base) {
		List<Flags> out = new ArrayList<>();

		// The default: fast enough for an ordinary course.
		out.add(base.copy());

		// Greedier: finds long jumps quickly when the straight line works.
		out.add(tune(base, Flags.Objective.SPEED, 2.2));

		// Closer to admissible: needed when the route has to back up for a run-up, which a
		// greedy weight will never consider because it always looks like going backwards.
		out.add(tune(base, base.objective, 1.15));

		// Margin over speed, for landings that are tight rather than far.
		out.add(tune(base, Flags.Objective.SAFE, 1.4));

		return List.copyOf(out);
	}

	private static Flags tune(Flags base, Flags.Objective objective, double weight) {
		Flags flags = base.copy();
		flags.objective = objective;
		flags.searchWeight = weight;
		return flags;
	}
}
