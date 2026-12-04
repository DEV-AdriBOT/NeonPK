package neon.dev.neonpk.client.train;

import neon.dev.neonpk.client.Chat;
import neon.dev.neonpk.client.Session;
import neon.dev.neonpk.client.Storage;
import neon.dev.neonpk.core.agent.Mlp;
import neon.dev.neonpk.core.agent.NnGuide;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.train.Trainer;
import neon.dev.neonpk.core.train.TrainingCourse;
import neon.dev.neonpk.core.train.Rollout;
import neon.dev.neonpk.client.capture.WorldCapture;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.PlayerState;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.util.List;
import java.util.ArrayList;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Runs training in the background while the game keeps going.
 *
 * <p>Training only touches {@code core}, which has no Minecraft in it, so it is safe to run
 * off the main thread. Progress lines are queued and drained on the client tick, because
 * chat can only be touched from the main thread.
 */
public final class TrainingJob {

	private static final ConcurrentLinkedQueue<String> messages = new ConcurrentLinkedQueue<>();
	private static volatile Trainer trainer;
	private static volatile Thread thread;
	private static volatile String lastProgress = "";
	private static volatile Mlp result;

	private TrainingJob() {
	}

	public static boolean isRunning() {
		// Remain busy until the main thread has processed the result and saved weights.
		return thread != null;
	}

	public static String describe() {
		return lastProgress.isEmpty() ? "starting" : lastProgress;
	}

	/** Entry from chat: use the same freecam course editor as a normal run. */
	public static void selectCourse(List<String> arguments) {
		if (isRunning()) {
			Chat.warn("training is already running; %pk train stop to cancel");
			return;
		}
		var trainingArgs = new ArrayList<String>();
		var courseFlags = new ArrayList<String>();
		for (int i = 0; i < arguments.size(); i++) {
			String arg = arguments.get(i);
			if (arg.equals("--generated")) {
				trainingArgs.add(arg);
			} else if (arg.equals("--iters") || arg.equals("--pop") || arg.equals("--courses")) {
				if (++i >= arguments.size()) {
					throw new IllegalArgumentException(arg + " needs a value");
				}
				parse(arg, arguments.get(i)); // Reject bad values before opening freecam.
				trainingArgs.add(arg);
				trainingArgs.add(arguments.get(i));
			} else {
				courseFlags.add(arg);
			}
		}
		Flags flags = Session.get().flags().copy();
		var leftovers = flags.parse(courseFlags);
		if (!leftovers.isEmpty()) {
			throw new IllegalArgumentException("unexpected training arguments: " + leftovers);
		}
		if (trainingArgs.contains("--generated")) {
			if (Session.get().phase() != Session.Phase.IDLE) {
				Chat.warn("%pk stop before starting another job");
				return;
			}
			Session.get().flags(flags);
			start(trainingArgs, null);
		} else {
			Session.get().beginTrainingMarking(flags, trainingArgs);
		}
	}

	public static void start(List<String> arguments, PlayerState selectedStart) {
		if (isRunning()) {
			Chat.warn("training is already running; %pk train stop to cancel");
			return;
		}

		Trainer.Settings settings = Trainer.Settings.defaults();
		boolean generated = false;
		for (int i = 0; i < arguments.size(); i++) {
			String argument = arguments.get(i);
			if (argument.equals("--generated")) {
				generated = true;
				continue;
			}
			if (!argument.startsWith("--") || i + 1 >= arguments.size()) {
				throw new IllegalArgumentException("expected --iters n, --pop n, --courses n or --generated");
			}
			String value = arguments.get(++i);
			switch (argument.substring(2)) {
				case "iters" -> settings = settings.withIterations(parse(argument, value));
				case "pop" -> settings = settings.withPopulation(parse(argument, value));
				case "courses" -> settings = settings.withCourses(parse(argument, value));
				default -> throw new IllegalArgumentException("unknown training option " + argument);
			}
		}

		Session session = Session.get();
		List<TrainingCourse> captured = null;
		if (!generated) {
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft.player == null || minecraft.level == null) {
				Chat.error("join your course world first");
				return;
			}
			if (session.phase() != Session.Phase.IDLE || selectedStart == null) {
				Chat.error("select the course with %pk train first");
				return;
			}
			if (session.route().isEmpty()) {
				Chat.error("no course marked; use %pk train");
				return;
			}
			var player = minecraft.player;
			List<Checkpoint> checkpoints = session.route().checkpoints().stream()
				.map(cp -> cp.withTolerance(session.flags().tolerance)).toList();
			// Capture on the client thread; all attempts run against the frozen copy.
			var grid = WorldCapture.around(minecraft.level,
				selectedStart.x, selectedStart.y, selectedStart.z, checkpoints);
			PlayerState start = selectedStart.copy();
			captured = List.of(new TrainingCourse(session.route().name(), grid, start, checkpoints));
			Chat.info("training on YOUR marked course: " + checkpoints.size()
				+ " checkpoints, from the start saved before entering freecam");
		} else {
			Chat.info("training on generated courses (--generated)");
		}
		Mlp starting = session.network();
		if (starting == null) {
			starting = NnGuide.newNetwork(new Random());
			Chat.info("no trained weights yet, starting from a fresh network");
		} else {
			Chat.info("continuing from the saved weights");
		}

		Flags flags = session.flags().copy();
		// Training must never be allowed to hang on one awkward course.
		flags.timeBudgetMs = Math.min(flags.timeBudgetMs, 1500);
		flags.useNn = true;

		Trainer job = new Trainer();
		trainer = job;
		result = null;
		lastProgress = "";
		Mlp initial = starting;
		Trainer.Settings finalSettings = settings;
		List<TrainingCourse> trainingCourses = captured;

		Chat.good(String.format("training: %d generations, %d candidates, %d courses, %d threads",
			settings.iterations(), settings.population(),
			captured == null ? settings.courses() : captured.size(), settings.threads()));
		Chat.line("the game keeps running; %pk train stop cancels, %pk status shows progress");

		Thread worker = new Thread(() -> {
			try {
				Rollout.Score before = trainingCourses == null ? null
					: Rollout.evaluate(trainingCourses.getFirst(), flags,
						grid -> new NnGuide(initial, grid));
				Mlp trained = job.train(initial, finalSettings, flags, progress -> {
					String line = String.format(
						"gen %d/%d  best %.0f  mean %.0f  geometric %.0f  (%+.0f)  %dms",
						progress.iteration(), progress.iterations(), progress.best(),
						progress.mean(), progress.baseline(), progress.improvement(),
						progress.millis());
					lastProgress = line;
					messages.add(line);
				}, trainingCourses);
				if (before != null) {
					var after = Rollout.evaluate(trainingCourses.getFirst(), flags,
						grid -> new NnGuide(trained, grid));
					messages.add("simulated validation: checkpoints " + before.reached() + "/"
						+ before.total() + " -> " + after.reached() + "/" + after.total()
						+ ", ticks " + before.ticks() + " -> " + after.ticks()
						+ ", search nodes " + before.nodes() + " -> " + after.nodes());
					if (!after.solved()) {
						messages.add("the course is still unsolved in simulation; more training is not a guaranteed fix");
					}
				}
				result = trained;
				messages.add(job.cancelled() ? "@cancelled" : "@done");
			} catch (Throwable t) {
				messages.add("@error " + t.getClass().getSimpleName() + ": " + t.getMessage());
			}
		}, "NeonPK-trainer");
		worker.setDaemon(true);
		thread = worker;
		worker.start();
	}

	public static void stop() {
		Trainer job = trainer;
		if (job != null) {
			job.cancel();
			Chat.info("training will stop after this generation");
		}
	}

	private static int parse(String name, String value) {
		try {
			return Math.max(1, Integer.parseInt(value));
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException(name + " expected a number, got " + value);
		}
	}

	/** Drains queued progress onto the chat; called on the client tick. */
	public static void onClientTick() {
		String message;
		while ((message = messages.poll()) != null) {
			if (message.startsWith("@")) {
				finish(message);
			} else {
				Chat.info(message);
			}
		}
	}

	private static void finish(String marker) {
		Mlp trained = result;
		thread = null;
		trainer = null;

		if (marker.startsWith("@error")) {
			Chat.error("training failed: " + marker.substring(7));
			return;
		}
		if (trained == null) {
			Chat.warn("training produced nothing");
			return;
		}

		Session.get().network(trained);
		try {
			Storage.saveWeights(trained);
			Chat.good((marker.equals("@cancelled") ? "training cancelled; " : "training done; ")
				+ "weights saved to " + Storage.weightsFile());
		} catch (IOException e) {
			Chat.error("could not save the weights: " + e.getMessage());
		}
	}
}
