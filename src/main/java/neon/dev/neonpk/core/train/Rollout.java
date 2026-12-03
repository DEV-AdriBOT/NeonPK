package neon.dev.neonpk.core.train;

import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.plan.Guide;
import neon.dev.neonpk.core.plan.Plan;
import neon.dev.neonpk.core.plan.Planner;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerSim;

import java.util.List;
import java.util.function.Function;

/** Scores a guide by actually planning courses with it. */
public final class Rollout {

	/**
	 * How a guide did on one course.
	 *
	 * @param solved     whether every checkpoint was reached
	 * @param reached    how many checkpoints were reached
	 * @param total      how many there were
	 * @param ticks      length of the resulting route
	 * @param nodes      search nodes expanded, which is what the guide is really judged on
	 */
	public record Score(boolean solved, int reached, int total, int ticks, long nodes) {

		/**
		 * A single number to maximise.
		 *
		 * <p>Solving the course dominates everything — a guide that is fast but cannot
		 * finish is worthless. After that, a shorter route is worth more than a cheaper
		 * search, but search cost still counts, because a guide that needs a hundred
		 * thousand nodes makes the mod unusable in practice.
		 */
		public double value() {
			double score = reached * 200.0;
			if (solved) {
				score += 1000.0 - ticks * 0.5;
			}
			return score - nodes * 0.02;
		}
	}

	private Rollout() {
	}

	public static Score evaluate(TrainingCourse course, Flags flags,
	                             Function<BlockGrid, Guide> guideFactory) {
		PlayerSim sim = new PlayerSim(course.grid());
		Guide guide = guideFactory.apply(course.grid());
		Planner planner = new Planner(sim, flags, guide);
		Plan plan = planner.plan(course.freshStart(), course.checkpoints());

		int total = course.checkpoints().size();
		if (plan.ok()) {
			return new Score(true, total, total, plan.ticks(), plan.stats().nodesExpanded());
		}
		// failedLeg is the index of the checkpoint it could not reach, so that many worked.
		int reached = Math.max(0, plan.stats().failedLeg());
		return new Score(false, reached, total, 0, plan.stats().nodesExpanded());
	}

	/** Mean score across a batch, which is what the trainer compares candidates on. */
	public static double evaluateAll(List<TrainingCourse> courses, Flags flags,
	                                 Function<BlockGrid, Guide> guideFactory) {
		double total = 0.0;
		for (TrainingCourse course : courses) {
			total += evaluate(course, flags, guideFactory).value();
		}
		return courses.isEmpty() ? 0.0 : total / courses.size();
	}
}
