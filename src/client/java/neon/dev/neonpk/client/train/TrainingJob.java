package neon.dev.neonpk.client.train;

import neon.dev.neonpk.client.Chat;
import neon.dev.neonpk.client.Session;
import neon.dev.neonpk.client.Storage;
import neon.dev.neonpk.core.agent.Mlp;
import neon.dev.neonpk.core.agent.NnGuide;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.train.Trainer;

import java.io.IOException;
import java.util.List;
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
		Thread current = thread;
		return current != null && current.isAlive();
	}

	public static String describe() {
		return lastProgress.isEmpty() ? "starting" : lastProgress;
	}

	public static void start(List<String> arguments) {
		if (isRunning()) {
			Chat.warn("training is already running; %pk train stop to cancel");
			return;
		}

		Trainer.Settings settings = Trainer.Settings.defaults();
		for (int i = 0; i < arguments.size(); i++) {
			String argument = arguments.get(i);
			if (!argument.startsWith("--") || i + 1 >= arguments.size()) {
				continue;
			}
			String value = arguments.get(++i);
			switch (argument.substring(2)) {
				case "iters" -> settings = settings.withIterations(parse(argument, value));
				case "pop" -> settings = settings.withPopulation(parse(argument, value));
				case "courses" -> settings = settings.withCourses(parse(argument, value));
				default -> Chat.warn("ignoring " + argument);
			}
		}

		Session session = Session.get();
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

		Chat.good(String.format("training: %d generations, %d candidates, %d courses, %d threads",
			settings.iterations(), settings.population(), settings.courses(), settings.threads()));
		Chat.line("the game keeps running; %pk train stop cancels, %pk status shows progress");

		Thread worker = new Thread(() -> {
			try {
				Mlp trained = job.train(initial, finalSettings, flags, progress -> {
					String line = String.format(
						"gen %d/%d  best %.0f  mean %.0f  geometric %.0f  (%+.0f)  %dms",
						progress.iteration(), progress.iterations(), progress.best(),
						progress.mean(), progress.baseline(), progress.improvement(),
						progress.millis());
					lastProgress = line;
					messages.add(line);
				});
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
