package neon.dev.neonpk.core.train;

import neon.dev.neonpk.core.agent.Mlp;
import neon.dev.neonpk.core.agent.NnGuide;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.plan.GeometricGuide;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * Trains the guide with the cross-entropy method.
 *
 * <p>Why not gradient descent: the thing being optimised is "how well does an A* search go
 * when this network orders it", which is a discrete, noisy, non-differentiable outcome.
 * Sampling a population of weight vectors, keeping the best handful and refitting a
 * Gaussian around them needs no gradients, parallelises perfectly across cores, and cannot
 * diverge. It is slower per sample than backpropagation, but a sample here is a few hundred
 * simulated jumps, not a forward pass.
 *
 * <p>Every generation is also scored against the plain geometric guide on the same courses,
 * so there is always an honest answer to "is the network actually helping yet".
 */
public final class Trainer {

	/**
	 * @param iterations  generations to run
	 * @param population  candidates per generation
	 * @param elites      how many of the best are used to refit
	 * @param courses     courses each candidate is scored on
	 * @param sigma       initial standard deviation of the search distribution
	 * @param threads     parallel evaluations
	 */
	public record Settings(
		int iterations,
		int population,
		int elites,
		int courses,
		double sigma,
		long seed,
		int threads
	) {
		public static Settings defaults() {
			return new Settings(30, 24, 6, 8, 0.25,
				System.nanoTime(), Math.max(1, Runtime.getRuntime().availableProcessors() - 1));
		}

		public Settings withIterations(int iterations) {
			return new Settings(iterations, population, elites, courses, sigma, seed, threads);
		}

		public Settings withPopulation(int population) {
			return new Settings(iterations, population, Math.max(2, population / 4), courses,
				sigma, seed, threads);
		}

		public Settings withCourses(int courses) {
			return new Settings(iterations, population, elites, courses, sigma, seed, threads);
		}
	}

	/** Reported once per generation so the caller can show progress. */
	public record Progress(
		int iteration,
		int iterations,
		double best,
		double mean,
		double baseline,
		long millis
	) {
		/** How much better the best candidate is than the hand-written heuristic. */
		public double improvement() {
			return best - baseline;
		}
	}

	private volatile boolean cancelled;

	public void cancel() {
		cancelled = true;
	}

	public boolean cancelled() {
		return cancelled;
	}

	/**
	 * Runs training and returns the best network found, or the one passed in if training was
	 * cancelled before any generation finished.
	 */
	public Mlp train(Mlp initial, Settings settings, Flags flags, Consumer<Progress> onProgress) {
		return train(initial, settings, flags, onProgress, null);
	}

	/**
	 * Trains on captured user courses when supplied; null selects procedural generation.
	 * Every candidate faces the identical snapshot, never the live Minecraft world.
	 */
	public Mlp train(Mlp initial, Settings settings, Flags flags, Consumer<Progress> onProgress,
	                 List<TrainingCourse> userCourses) {
		if (userCourses != null && userCourses.isEmpty()) {
			throw new IllegalArgumentException("mark a course before training");
		}
		List<TrainingCourse> captured = userCourses == null ? null : List.copyOf(userCourses);
		Random random = new Random(settings.seed());
		int parameterCount = initial.parameterCount();

		double[] mean = new double[parameterCount];
		initial.readParameters(mean);
		double[] sigma = new double[parameterCount];
		Arrays.fill(sigma, settings.sigma());

		Mlp best = initial.copy();
		double bestScore = Double.NEGATIVE_INFINITY;
		int[] layerSizes = initial.layerSizes();

		ExecutorService pool = Executors.newFixedThreadPool(settings.threads());
		try {
			for (int iteration = 1; iteration <= settings.iterations() && !cancelled; iteration++) {
				long startedAt = System.nanoTime();

				// A fresh batch each generation, but the same batch for every candidate in
				// it: otherwise the "best" candidate is just the one that got easy courses.
				long batchSeed = settings.seed() + iteration * 7919L;
				List<TrainingCourse> courses = captured == null
					? CourseGenerator.batch(batchSeed, settings.courses()) : captured;

				List<double[]> candidates = new ArrayList<>(settings.population());
				for (int i = 0; i < settings.population(); i++) {
					double[] candidate = new double[parameterCount];
					if (i == 0) {
						// Re-evaluate the incumbent on this exact batch. Keeping it in the
						// population means training cannot throw away the working guide.
						best.readParameters(candidate);
					} else {
						for (int p = 0; p < parameterCount; p++) {
							candidate[p] = mean[p] + random.nextGaussian() * sigma[p];
						}
					}
					candidates.add(candidate);
				}

				List<Future<Double>> futures = new ArrayList<>(candidates.size());
				for (double[] candidate : candidates) {
					futures.add(pool.submit(() -> {
						Mlp network = new Mlp(layerSizes);
						network.writeParameters(candidate);
						return Rollout.evaluateAll(courses, flags,
							grid -> new NnGuide(network, grid));
					}));
				}

				double[] scores = new double[candidates.size()];
				for (int i = 0; i < futures.size(); i++) {
					try {
						scores[i] = futures.get(i).get();
					} catch (Exception e) {
						// A candidate that blows up simply scores as the worst possible.
						scores[i] = Double.NEGATIVE_INFINITY;
					}
				}

				Integer[] order = new Integer[candidates.size()];
				for (int i = 0; i < order.length; i++) {
					order[i] = i;
				}
				Arrays.sort(order, Comparator.comparingDouble((Integer i) -> -scores[i]));

				int elites = Math.min(settings.elites(), candidates.size());
				double[] newMean = new double[parameterCount];
				for (int e = 0; e < elites; e++) {
					double[] elite = candidates.get(order[e]);
					for (int p = 0; p < parameterCount; p++) {
						newMean[p] += elite[p] / elites;
					}
				}
				double[] newSigma = new double[parameterCount];
				for (int e = 0; e < elites; e++) {
					double[] elite = candidates.get(order[e]);
					for (int p = 0; p < parameterCount; p++) {
						double difference = elite[p] - newMean[p];
						newSigma[p] += difference * difference / elites;
					}
				}
				for (int p = 0; p < parameterCount; p++) {
					// A floor on the spread, or the distribution collapses and training
					// stops exploring after a few lucky generations.
					newSigma[p] = Math.max(Math.sqrt(newSigma[p]), settings.sigma() * 0.05);
				}
				mean = newMean;
				sigma = newSigma;

				double topScore = scores[order[0]];
				double baseline = Rollout.evaluateAll(courses, flags, grid -> new GeometricGuide());

				// Keep the best by how far it beat the geometric guide on its own batch.
				// Comparing raw scores across generations would just pick whichever
				// generation happened to draw the easiest courses.
				double advantage = topScore - baseline;
				if (captured != null || advantage > bestScore) {
					bestScore = advantage;
					best = new Mlp(layerSizes);
					best.writeParameters(candidates.get(order[0]));
				}

				double meanScore = 0.0;
				int counted = 0;
				for (double score : scores) {
					if (score != Double.NEGATIVE_INFINITY) {
						meanScore += score;
						counted++;
					}
				}
				meanScore = counted == 0 ? 0.0 : meanScore / counted;

				if (onProgress != null) {
					onProgress.accept(new Progress(iteration, settings.iterations(),
						topScore, meanScore, baseline,
						(System.nanoTime() - startedAt) / 1_000_000));
				}
			}
		} finally {
			pool.shutdownNow();
		}

		return best;
	}
}
