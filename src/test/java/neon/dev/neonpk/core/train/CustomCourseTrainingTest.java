package neon.dev.neonpk.core.train;

import neon.dev.neonpk.core.agent.NnGuide;
import neon.dev.neonpk.core.agent.Mlp;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.plan.GeometricGuide;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import neon.dev.neonpk.core.sim.PlayerState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CustomCourseTrainingTest {
	@Test
	void trainsOnTheSuppliedWorldAndKeepsTheIncumbent() {
		var builder = BlockGrid.builder(-4, 60, -4, 12, 12, 16);
		builder.set(0, 63, 0, "stone", () -> BlockProps.STONE);
		builder.set(0, 63, 3, "stone", () -> BlockProps.STONE);
		var course = new TrainingCourse("my-jump", builder.build(),
			PlayerState.at(0.5, 64, 0.5, 0), List.of(Checkpoint.of(0, 63, 3)));
		var flags = new Flags();
		flags.nodeBudget = 500;
		flags.timeBudgetMs = 10000;
		var settings = new Trainer.Settings(2, 3, 1, 999, 0.1, 42, 1);
		Mlp initial = NnGuide.newNetwork(new Random(5));
		double before = Rollout.evaluateAll(List.of(course), flags, g -> new NnGuide(initial, g));
		double geometric = Rollout.evaluateAll(List.of(course), flags, g -> new GeometricGuide());
		var progress = new ArrayList<Trainer.Progress>();
		Mlp trained = new Trainer().train(initial, settings, flags, progress::add, List.of(course));
		double after = Rollout.evaluateAll(List.of(course), flags, g -> new NnGuide(trained, g));
		assertEquals(2, progress.size());
		// If generated courses were used, --courses=999 would produce a different baseline.
		for (var p : progress) {
			assertEquals(geometric, p.baseline(), 1e-9);
		}
		assertTrue(after >= before, before + " -> " + after);
		assertEquals(0, course.start().tick, "training must not modify the captured start");
	}

	@Test
	void rejectsAnEmptyCustomDataset() {
		assertThrows(IllegalArgumentException.class, () -> new Trainer().train(
			NnGuide.newNetwork(new Random(1)), Trainer.Settings.defaults(), new Flags(),
			null, List.of()));
	}
}
