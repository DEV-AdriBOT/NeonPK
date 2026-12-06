package neon.dev.neonpk.client.command;

import neon.dev.neonpk.client.Chat;
import neon.dev.neonpk.client.Session;
import neon.dev.neonpk.client.Storage;
import neon.dev.neonpk.client.train.PracticeJob;
import neon.dev.neonpk.core.config.Completions;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.plan.Plan;
import neon.dev.neonpk.core.route.Route;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The {@code %} chat commands.
 *
 * <p>Typed in the chat box and intercepted before anything is sent, so nothing leaks to the
 * server. {@code %pk} is the only prefix, and the flag parsing is shared with
 * {@link Flags} so {@code %pk start --speed --no-fall} and {@code %pk set speed true} agree
 * about what every flag means.
 */
public final class Commands {

	/** The chat prefix that marks a line as ours. */
	public static final String PREFIX = "%";

	private Commands() {
	}

	/** Whether this chat line is a command for us. */
	public static boolean handles(String message) {
		return message.startsWith(PREFIX);
	}

	/** Tab-completions for the word the caret is in; the logic itself lives in core. */
	public static List<String> completionsFor(String text, int cursor) {
		return Completions.forInput(text, cursor, Storage.listRoutes());
	}

	/**
	 * Runs a chat line that starts with {@code %}.
	 *
	 * @return true if the line was consumed and must not be sent to the server
	 */
	public static boolean dispatch(String message) {
		if (!handles(message)) {
			return false;
		}

		List<String> tokens = new ArrayList<>(
			Arrays.asList(message.substring(PREFIX.length()).trim().split("\\s+")));
		tokens.removeIf(String::isEmpty);

		if (tokens.isEmpty()) {
			help();
			return true;
		}

		String group = tokens.remove(0).toLowerCase();
		if (!group.equals("pk")) {
			Chat.error("unknown command %" + group + " (try %pk help)");
			return true;
		}

		String subcommand = tokens.isEmpty() ? "help" : tokens.remove(0).toLowerCase();
		try {
			run(subcommand, tokens);
		} catch (Flags.FlagException e) {
			Chat.error(e.getMessage());
		} catch (IllegalArgumentException e) {
			Chat.error(e.getMessage());
		} catch (Exception e) {
			Chat.error(e.getClass().getSimpleName() + ": " + e.getMessage());
		}
		return true;
	}

	private static void run(String subcommand, List<String> arguments) throws IOException {
		Session session = Session.get();

		switch (subcommand) {
			case "start", "mark" -> {
				Flags flags = session.flags().copy();
				List<String> rest = flags.parse(arguments);
				if (!rest.isEmpty()) {
					Chat.warn("ignoring " + String.join(" ", rest));
				}
				session.beginMarking(flags);
			}

			case "run" -> {
				Flags flags = session.flags().copy();
				List<String> rest = flags.parse(arguments);
				session.flags(flags);
				if (!rest.isEmpty()) {
					session.route().clear();
					Route loaded = Storage.loadRoute(rest.get(0));
					for (var checkpoint : loaded.checkpoints()) {
						session.route().add(checkpoint);
					}
					Chat.info("loaded route " + rest.get(0) + " with " + loaded.size() + " checkpoints");
				}
				if (session.route().isEmpty()) {
					Chat.error("no route to run; mark one with %pk start or load one with %pk run <name>");
					return;
				}
				session.startPlanning();
			}

			case "stop" -> session.stop("asked to stop");

			case "undo" -> session.undo();

			case "clear" -> {
				session.route().clear();
				Chat.info("checkpoints cleared");
			}

			case "flags" -> {
				Chat.info("flags:");
				for (String line : session.flags().describe()) {
					Chat.line(line);
				}
			}

			case "set" -> {
				if (arguments.size() < 2) {
					Chat.error("usage: %pk set <flag> <value>");
					return;
				}
				Flags flags = session.flags().copy();
				flags.set(arguments.get(0), arguments.get(1));
				session.flags(flags);
				Chat.good(arguments.get(0) + " = " + arguments.get(1));
			}

			case "save" -> {
				if (arguments.isEmpty()) {
					Chat.error("usage: %pk save <name>");
					return;
				}
				if (session.route().isEmpty()) {
					Chat.error("nothing to save");
					return;
				}
				Storage.saveRoute(arguments.get(0), session.route());
				Chat.good("saved " + session.route().size() + " checkpoints as " + arguments.get(0));
			}

			case "load" -> {
				if (arguments.isEmpty()) {
					Chat.error("usage: %pk load <name>");
					return;
				}
				Route loaded = Storage.loadRoute(arguments.get(0));
				session.route().clear();
				for (var checkpoint : loaded.checkpoints()) {
					session.route().add(checkpoint);
				}
				Chat.good("loaded " + loaded.size() + " checkpoints from " + arguments.get(0));
			}

			case "routes" -> {
				List<String> routes = Storage.listRoutes();
				if (routes.isEmpty()) {
					Chat.info("no saved routes");
				} else {
					Chat.info("saved routes:");
					routes.forEach(Chat::line);
				}
			}

			case "train" -> {
				if (!arguments.isEmpty() && arguments.get(0).equalsIgnoreCase("stop")) {
					if (PracticeJob.isRunning()) {
						PracticeJob.stop();
						// Practice has just written new manoeuvres; a later run must see them.
						session.forgetLibrary();
					} else {
						session.stop("practice selection cancelled");
					}
					return;
				}
				if (!arguments.isEmpty() && arguments.get(0).equalsIgnoreCase("report")) {
					List<String> lines = PracticeJob.report();
					if (lines.isEmpty()) {
						Chat.info("nothing practised in this session yet");
					} else {
						Chat.info("tightest manoeuvres so far:");
						lines.forEach(Chat::line);
					}
					return;
				}
				Flags flags = session.flags().copy();
				List<String> trainFlags = new ArrayList<>(arguments);
				boolean endpoints = trainFlags.removeIf("--endpoints"::equalsIgnoreCase);
				List<String> rest = flags.parse(trainFlags);
				if (!rest.isEmpty()) {
					Chat.warn("ignoring " + String.join(" ", rest));
				}
				session.beginTrainingMarking(flags,
					endpoints ? List.of("@endpoints") : List.of());
			}

			case "verify" -> {
				if (!arguments.isEmpty() && arguments.get(0).equalsIgnoreCase("stop")) {
					neon.dev.neonpk.client.verify.Verifier.stop();
					return;
				}
				int ticks = arguments.isEmpty() ? 200 : parseTicks(arguments.get(0));
				neon.dev.neonpk.client.verify.Verifier.start(ticks);
			}

			case "status" -> status(session);

			case "help" -> help();

			default -> Chat.error("unknown subcommand " + subcommand + " (try %pk help)");
		}
	}

	private static int parseTicks(String value) {
		try {
			return Integer.parseInt(value);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("expected a number of ticks, got " + value);
		}
	}

	private static void status(Session session) {
		Chat.info("phase: " + session.phase().name().toLowerCase());
		Chat.line("checkpoints: " + session.route().size());

		var library = session.library();
		Chat.line(String.format("library: %d manoeuvres (%d verified in game), from %s%s",
			library.size(), library.verifiedCount(), session.librarySource(),
			session.flags().useLibrary ? "" : " - disabled by --no-library"));

		Plan plan = session.plan();
		if (plan != null) {
			Chat.line("last plan: " + plan.summary());
		}
		if (PracticeJob.isRunning()) {
			Chat.line("practice: " + PracticeJob.describeActive());
		}
	}

	private static void help() {
		Chat.info("commands:");
		Chat.line("%pk start [flags]   enter freecam and mark a route");
		Chat.line("                    left click = checkpoint, right click = finish and run");
		Chat.line("%pk run [name]      plan and run the marked or saved route");
		Chat.line("%pk stop            cancel whatever is happening");
		Chat.line("%pk undo / clear    drop the last checkpoint / all of them");
		Chat.line("%pk save <name> / load <name> / routes");
		Chat.line("%pk flags           show the current flags");
		Chat.line("%pk set <flag> <v>  change one flag");
		Chat.line("%pk train [flags]   freecam: mark checkpoints, right click practises the route");
		Chat.line("%pk train --endpoints [flags]   left click start block, right click finish block");
		Chat.line("                    singleplayer with cheats only; runs until you stop it");
		Chat.line("%pk train stop      stop practising and save what was verified");
		Chat.line("%pk train report    the tightest manoeuvres found so far");
		Chat.line("%pk verify [ticks]   record yourself and check the simulator against the game");
		Chat.line("%pk status");
		Chat.info("keys:");
		Chat.line("Z   undo the last checkpoint while marking");
		Chat.line("C   cancel the selection or the current run");
		Chat.line("F10 stop the bot immediately, in any mode");
		Chat.info("flags:");
		for (String line : Flags.help()) {
			Chat.line(line);
		}
	}
}
