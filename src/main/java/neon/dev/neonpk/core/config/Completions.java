package neon.dev.neonpk.core.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Tab-completion for the {@code %pk} commands.
 *
 * <p>Pure logic on purpose: it lives in {@code core} so it can be tested without starting the
 * game, and it is driven by {@link Flags#SPECS} and {@link #SUBCOMMANDS} rather than a
 * hand-written list, so a new flag appears in the completions without anyone remembering.
 */
public final class Completions {

	public static final String PREFIX = "%";
	public static final String GROUP = PREFIX + "pk";

	/** Every subcommand, in the order the help lists them. */
	public static final List<String> SUBCOMMANDS = List.of(
		"start", "train", "run", "stop", "undo", "clear",
		"save", "load", "routes", "flags", "set", "status", "verify", "help");

	private Completions() {
	}

	/**
	 * Completions for the word the caret is in.
	 *
	 * @param text       the whole chat line
	 * @param cursor     where the caret is; only text before it counts
	 * @param routeNames saved route names, passed in so this stays free of Minecraft
	 */
	public static List<String> forInput(String text, int cursor, List<String> routeNames) {
		String typed = text.substring(0, Math.max(0, Math.min(cursor, text.length())));
		if (!typed.startsWith(PREFIX)) {
			return List.of();
		}

		// A caret sitting just after a space is starting a new word, not editing the last one.
		boolean atNewWord = typed.endsWith(" ");
		List<String> words = new ArrayList<>(Arrays.asList(typed.trim().split("\\s+")));
		words.removeIf(String::isEmpty);

		int index = atNewWord ? words.size() : Math.max(0, words.size() - 1);

		if (index == 0) {
			return List.of(GROUP);
		}
		if (!words.get(0).equalsIgnoreCase(GROUP)) {
			return List.of();
		}
		if (index == 1) {
			return SUBCOMMANDS;
		}

		String subcommand = words.get(1).toLowerCase();

		if (index == 2) {
			switch (subcommand) {
				case "set" -> {
					return new ArrayList<>(Flags.SPECS.keySet());
				}
				case "load" -> {
					return routeNames;
				}
				case "run" -> {
					List<String> out = new ArrayList<>(routeNames);
					out.addAll(flagWords());
					return out;
				}
				case "train" -> {
					List<String> out = new ArrayList<>(List.of("stop", "report"));
					out.addAll(flagWords());
					return out;
				}
				case "verify" -> {
					return List.of("stop", "100", "200", "300");
				}
				case "save" -> {
					// A name the player is inventing; nothing useful to offer.
					return List.of();
				}
				default -> {
				}
			}
		}

		// %pk set <flag> <value>: offer the values that actually parse.
		if (index == 3 && subcommand.equals("set")) {
			Flags.Spec spec = Flags.SPECS.get(words.get(2).toLowerCase());
			if (spec != null && spec.isBoolean()) {
				return List.of("true", "false");
			}
			return List.of();
		}

		return flagWords();
	}

	/** Flag names as they are typed, including the negated form where it means something. */
	public static List<String> flagWords() {
		List<String> out = new ArrayList<>();
		for (Flags.Spec spec : Flags.SPECS.values()) {
			out.add("--" + spec.name());
			// "--no-fall" is its own flag, so negating it would be nonsense.
			if (spec.isBoolean() && !spec.name().startsWith("no-")) {
				out.add("--no-" + spec.name());
			}
		}
		return out;
	}
}
