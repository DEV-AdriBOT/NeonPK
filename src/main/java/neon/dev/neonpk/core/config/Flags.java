package neon.dev.neonpk.core.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ObjDoubleConsumer;
import java.util.function.ObjIntConsumer;

/**
 * The knobs that change how a run is planned and executed.
 *
 * <p>Every flag is declared once in {@link #SPECS}, which drives parsing, {@code %pk set},
 * {@code %pk flags} and the help text — so adding a flag is one line and it shows up
 * everywhere.
 */
public final class Flags {

	/** What the planner is trying to minimise. */
	public enum Objective {
		/** Shortest time, accepting tight landings. */
		SPEED,
		/** Prefers centred landings and margin, at the cost of extra ticks. */
		SAFE,
		/** The default: fast, but breaks ties in favour of safety. */
		BALANCED
	}

	/** Ignore fall damage entirely, allowing arbitrarily long drops. */
	public boolean noFallDamage = false;
	public Objective objective = Objective.BALANCED;
	/** Longest drop the planner will accept, in blocks. Ignored when {@link #noFallDamage}. */
	public double maxFall = 3.0;
	public boolean allowSprint = true;
	/** Allow sneaking, which is what makes standing on ledges safe. */
	public boolean allowSneak = true;
	/** How close to a checkpoint's centre counts as reaching it. */
	public double tolerance = 0.6;
	/** Search nodes per leg before giving up. */
	public int nodeBudget = 150_000;
	/** Wall-clock cap per leg, so a hopeless checkpoint fails fast instead of hanging. */
	public int timeBudgetMs = 4000;
	/** Reuse verified manoeuvres from the library instead of searching from scratch. */
	public boolean useLibrary = true;
	/** Plan and draw the route, but do not move the player. */
	public boolean dryRun = false;
	public boolean debug = false;
	/** Give up on a single leg after this many simulated ticks. */
	public int legTimeout = 300;
	/** Re-plan and retry this many times if the player desyncs from the plan. */
	public int retries = 2;
	/**
	 * A* weight on the heuristic. 1.0 is optimal but slow; above that trades a few ticks
	 * of route quality for a large speedup.
	 */
	public double searchWeight = 1.6;
	/**
	 * The y below which a practice attempt counts as failed. NaN derives it from the course,
	 * which is right for the usual case of a course built over the void.
	 */
	public double practiceFloor = Double.NaN;

	public Flags copy() {
		Flags copy = new Flags();
		copy.noFallDamage = noFallDamage;
		copy.objective = objective;
		copy.maxFall = maxFall;
		copy.allowSprint = allowSprint;
		copy.allowSneak = allowSneak;
		copy.tolerance = tolerance;
		copy.nodeBudget = nodeBudget;
		copy.timeBudgetMs = timeBudgetMs;
		copy.useLibrary = useLibrary;
		copy.dryRun = dryRun;
		copy.debug = debug;
		copy.legTimeout = legTimeout;
		copy.retries = retries;
		copy.searchWeight = searchWeight;
		copy.practiceFloor = practiceFloor;
		return copy;
	}

	/** The effective drop limit, as the planner sees it. */
	public double effectiveMaxFall() {
		return noFallDamage ? Double.MAX_VALUE : maxFall;
	}

	// ------------------------------------------------------------------ specs

	/** One declared flag: how to name it, describe it, parse it and print it. */
	public record Spec(
		String name,
		String argument,
		String description,
		java.util.function.BiConsumer<Flags, String> apply,
		Function<Flags, String> show
	) {
		public boolean isBoolean() {
			return argument == null;
		}
	}

	public static final Map<String, Spec> SPECS = new LinkedHashMap<>();

	private static void bool(String name, String description,
	                         java.util.function.BiConsumer<Flags, Boolean> setter,
	                         Function<Flags, Boolean> getter) {
		SPECS.put(name, new Spec(name, null, description,
			(flags, value) -> setter.accept(flags, parseBoolean(value)),
			flags -> String.valueOf(getter.apply(flags))));
	}

	private static void number(String name, String argument, String description,
	                           ObjDoubleConsumer<Flags> setter, Function<Flags, Double> getter) {
		SPECS.put(name, new Spec(name, argument, description,
			(flags, value) -> setter.accept(flags, parseDouble(name, value)),
			flags -> trim(getter.apply(flags))));
	}

	private static void integer(String name, String argument, String description,
	                            ObjIntConsumer<Flags> setter, Function<Flags, Integer> getter) {
		SPECS.put(name, new Spec(name, argument, description,
			(flags, value) -> setter.accept(flags, parseInt(name, value)),
			flags -> String.valueOf(getter.apply(flags))));
	}

	static {
		bool("no-fall", "ignore fall damage, allowing drops of any height",
			(f, v) -> f.noFallDamage = v, f -> f.noFallDamage);
		bool("speed", "optimise purely for time",
			(f, v) -> f.objective = v ? Objective.SPEED : Objective.BALANCED,
			f -> f.objective == Objective.SPEED);
		bool("safe", "optimise for reliability: centred landings and margin",
			(f, v) -> f.objective = v ? Objective.SAFE : Objective.BALANCED,
			f -> f.objective == Objective.SAFE);
		bool("sprint", "allow sprinting", (f, v) -> f.allowSprint = v, f -> f.allowSprint);
		bool("sneak", "allow sneaking at ledges", (f, v) -> f.allowSneak = v, f -> f.allowSneak);
		bool("library", "reuse verified manoeuvres whose entry conditions match",
			(f, v) -> f.useLibrary = v, f -> f.useLibrary);
		bool("dry", "plan and draw the route without moving",
			(f, v) -> f.dryRun = v, f -> f.dryRun);
		bool("debug", "show search statistics and draw the planned path",
			(f, v) -> f.debug = v, f -> f.debug);

		number("max-fall", "<blocks>", "longest drop the planner will accept",
			(f, v) -> f.maxFall = v, f -> f.maxFall);
		number("tol", "<blocks>", "how close to a checkpoint's centre counts as reaching it",
			(f, v) -> f.tolerance = v, f -> f.tolerance);
		number("weight", "<factor>", "A* heuristic weight; 1.0 is optimal but slow",
			(f, v) -> f.searchWeight = v, f -> f.searchWeight);
		number("floor", "<y>", "practice counts an attempt failed below this y (auto by default)",
			(f, v) -> f.practiceFloor = v, f -> f.practiceFloor);

		integer("budget", "<nodes>", "search nodes per leg before giving up",
			(f, v) -> f.nodeBudget = v, f -> f.nodeBudget);
		integer("time", "<ms>", "wall-clock cap per leg",
			(f, v) -> f.timeBudgetMs = v, f -> f.timeBudgetMs);
		integer("timeout", "<ticks>", "give up on a leg after this many simulated ticks",
			(f, v) -> f.legTimeout = v, f -> f.legTimeout);
		integer("retries", "<n>", "re-plan this many times if the run desyncs",
			(f, v) -> f.retries = v, f -> f.retries);
	}

	// ----------------------------------------------------------------- parsing

	/** Thrown with a message meant to be shown straight to the player. */
	public static final class FlagException extends RuntimeException {
		public FlagException(String message) {
			super(message);
		}
	}

	/**
	 * Applies command-line style tokens: {@code --speed}, {@code --no-sprint},
	 * {@code --tol 0.4}, {@code --tol=0.4}. Returns the tokens that were not flags.
	 */
	public List<String> parse(List<String> tokens) {
		List<String> leftovers = new ArrayList<>();

		for (int i = 0; i < tokens.size(); i++) {
			String token = tokens.get(i);
			if (!token.startsWith("--")) {
				leftovers.add(token);
				continue;
			}

			String body = token.substring(2);
			String inlineValue = null;
			int equals = body.indexOf('=');
			if (equals >= 0) {
				inlineValue = body.substring(equals + 1);
				body = body.substring(0, equals);
			}

			boolean negated = false;
			String name = body;
			if (!SPECS.containsKey(name) && name.startsWith("no-") && SPECS.containsKey(name.substring(3))) {
				// "--no-sprint" turns off "sprint"; "--no-fall" is its own flag, so the
				// direct lookup above wins.
				negated = true;
				name = name.substring(3);
			}

			Spec spec = SPECS.get(name);
			if (spec == null) {
				throw new FlagException("unknown flag --" + body + " (try %pk help)");
			}

			if (spec.isBoolean()) {
				String value = inlineValue != null ? inlineValue : String.valueOf(!negated);
				spec.apply().accept(this, value);
			} else {
				if (negated) {
					throw new FlagException("--" + name + " takes a value, it cannot be negated");
				}
				String value = inlineValue;
				if (value == null) {
					if (i + 1 >= tokens.size()) {
						throw new FlagException("--" + name + " needs a value " + spec.argument());
					}
					value = tokens.get(++i);
				}
				spec.apply().accept(this, value);
			}
		}

		return leftovers;
	}

	/** Sets a single flag by name, for {@code %pk set <flag> <value>}. */
	public void set(String name, String value) {
		Spec spec = SPECS.get(name);
		if (spec == null) {
			throw new FlagException("unknown flag " + name + " (try %pk help)");
		}
		spec.apply().accept(this, value);
	}

	/** One line per flag with its current value, for {@code %pk flags}. */
	public List<String> describe() {
		List<String> lines = new ArrayList<>();
		for (Spec spec : SPECS.values()) {
			lines.add(spec.name() + " = " + spec.show().apply(this));
		}
		return lines;
	}

	public static List<String> help() {
		List<String> lines = new ArrayList<>();
		for (Spec spec : SPECS.values()) {
			String name = spec.isBoolean() ? "--" + spec.name() : "--" + spec.name() + " " + spec.argument();
			lines.add(name + "  -  " + spec.description());
		}
		return lines;
	}

	private static boolean parseBoolean(String value) {
		return switch (value.toLowerCase()) {
			case "true", "yes", "on", "1" -> true;
			case "false", "no", "off", "0" -> false;
			default -> throw new FlagException("expected true or false, got " + value);
		};
	}

	private static double parseDouble(String name, String value) {
		try {
			return Double.parseDouble(value);
		} catch (NumberFormatException e) {
			throw new FlagException("--" + name + " expected a number, got " + value);
		}
	}

	private static int parseInt(String name, String value) {
		try {
			return Integer.parseInt(value);
		} catch (NumberFormatException e) {
			throw new FlagException("--" + name + " expected a whole number, got " + value);
		}
	}

	private static String trim(double value) {
		if (Double.isNaN(value)) {
			// NaN is how "work it out from the course" is spelled internally; do not show it.
			return "auto";
		}
		return value == Math.floor(value) && !Double.isInfinite(value)
			? String.valueOf((long) value)
			: String.valueOf(value);
	}

	@Override
	public String toString() {
		return String.join(", ", describe());
	}
}
