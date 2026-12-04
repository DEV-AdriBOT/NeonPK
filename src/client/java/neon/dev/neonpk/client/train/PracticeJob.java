package neon.dev.neonpk.client.train;

import neon.dev.neonpk.client.Chat;
import neon.dev.neonpk.client.Storage;
import neon.dev.neonpk.client.exec.Executor;
import neon.dev.neonpk.client.freecam.Freecam;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.lib.Geometry;
import neon.dev.neonpk.core.lib.Maneuver;
import neon.dev.neonpk.core.lib.ManeuverLibrary;
import neon.dev.neonpk.core.plan.GeometricGuide;
import neon.dev.neonpk.core.plan.Plan;
import neon.dev.neonpk.core.plan.Planner;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Practises a course with the real player until told to stop.
 *
 * <p>Simulation alone cannot tell you the simulator is right, and that is the only thing worth
 * training for. So this does the one experiment that settles it: search for a plan, reset the
 * player, run the plan on the actual character, and compare. A plan the game reproduces becomes
 * a library entry; a plan it does not is a bug report with a number attached.
 *
 * <p>Two failures are reported differently on purpose, because they are fixed in different
 * places. "Ran out of route" means the catalogue or the search is short of a move. "The game
 * disagreed with the simulation" means the physics or the executor is wrong, and repeating the
 * attempt will not fix it — it only localises it.
 *
 * <p>Only runs in singleplayer with commands enabled, because nowhere else can the player be
 * put back on the start block honestly.
 */
public final class PracticeJob {

	/** Leave the game at least two cores; this machine is an 8-core M1 that is also rendering. */
	private static final int SEARCH_THREADS =
		Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
	/** Bounded so a long practice session cannot grow without limit. */
	private static final int CANDIDATE_QUEUE = 8;
	/** Ticks to let the teleport settle before the attempt starts. */
	private static final int SETTLE_TICKS = 6;
	/** Attempts at one leg before the whole route is tried again. */
	private static final int SEGMENT_ATTEMPTS = 6;

	private enum Stage {
		/** Waiting for a worker to produce a plan. */
		SEARCHING,
		/** Player teleported, waiting for the position to settle. */
		RESETTING,
		/** The real character is running a plan. */
		ATTEMPTING
	}

	/** Why an attempt ended. The wording is the point: each cause has a different fix. */
	private enum Outcome {
		REACHED_GOAL,
		/** Dropped below the course floor. */
		FELL,
		DIED,
		/** The real player left the planned path: physics or execution is wrong. */
		DISAGREED,
		/** The plan ran out without arriving. */
		RAN_SHORT
	}

	private static PracticeJob active;

	private final BlockGrid grid;
	private final PlayerState start;
	private final List<Checkpoint> checkpoints;
	private final Flags baseFlags;
	private final double floorY;
	private final ManeuverLibrary library;

	private final ExecutorService searchPool;
	private final BlockingQueue<Candidate> ready = new ArrayBlockingQueue<>(CANDIDATE_QUEUE);
	private volatile boolean stopping;

	/**
	 * Things the search threads want to say. Chat has to happen on the main thread, and a
	 * silent search is indistinguishable from a hung one — which is exactly how this looked
	 * the first time it was run on a real 28-checkpoint course.
	 */
	private final java.util.concurrent.ConcurrentLinkedQueue<String> messages =
		new java.util.concurrent.ConcurrentLinkedQueue<>();
	/** Ticks between progress lines while nothing else is happening. */
	private static final int HEARTBEAT_TICKS = 100;
	private int sinceHeartbeat;
	private int searchesFailed;

	private Stage stage = Stage.SEARCHING;
	private int settleTicks;
	private Candidate current;
	private Executor executor;

	private int attempts;
	private int successes;
	private String lastFailure = "none yet";
	private int bestTicks = Integer.MAX_VALUE;
	private double bestMargin;
	private double worstDriftSeen;
	private int newManeuvers;

	/** Which leg keeps failing, so practice can drill it before trying the whole route. */
	private int focusLeg = -1;
	private int focusAttempts;

	/** A plan plus the search settings that produced it, so a success can be reproduced. */
	private record Candidate(Plan plan, Flags flags, List<Checkpoint> legs, boolean fullRoute,
	                         PlayerState from) {
	}

	private PracticeJob(BlockGrid grid, PlayerState start, List<Checkpoint> checkpoints,
	                    Flags flags, double floorY, ManeuverLibrary library) {
		this.grid = grid;
		this.start = start;
		this.checkpoints = checkpoints;
		this.baseFlags = flags;
		this.floorY = floorY;
		this.library = library;

		ThreadFactory factory = runnable -> {
			Thread thread = new Thread(runnable, "NeonPK-practice-search");
			thread.setDaemon(true);
			// Below normal: the game's own threads must win on a machine this size.
			thread.setPriority(Thread.NORM_PRIORITY - 2);
			return thread;
		};
		this.searchPool = Executors.newFixedThreadPool(SEARCH_THREADS, factory);
	}

	// ---------------------------------------------------------------- lifecycle

	public static boolean isRunning() {
		return active != null;
	}

	/**
	 * Starts practising. Refuses rather than pretending in any situation where the player
	 * cannot be reset honestly.
	 *
	 * @throws IllegalStateException with a message meant for the player
	 */
	public static void start(BlockGrid grid, PlayerState start, List<Checkpoint> checkpoints,
	                         Flags flags) {
		Minecraft minecraft = Minecraft.getInstance();
		if (active != null) {
			throw new IllegalStateException("already practising; %pk train stop first");
		}
		if (!minecraft.hasSingleplayerServer()) {
			throw new IllegalStateException(
				"practice only works in singleplayer: on a server the player cannot be put "
					+ "back on the start block, so a failed attempt could not be retried");
		}
		var server = minecraft.getSingleplayerServer();
		if (server == null || !server.getWorldData().isAllowCommands()) {
			throw new IllegalStateException(
				"this world does not allow commands, so practice cannot reset the player; "
					+ "open it to LAN with cheats on, or use a world created with cheats");
		}

		double floorY = flags.practiceFloor;
		if (Double.isNaN(floorY)) {
			// The maps are built over the void on purpose, so "below everything" is a
			// reliable and cheap failure test. Derive it rather than ask.
			double lowest = start.y;
			for (Checkpoint checkpoint : checkpoints) {
				lowest = Math.min(lowest, checkpoint.surfaceY());
			}
			floorY = lowest - 8.0;
		}

		ManeuverLibrary library;
		try {
			library = Storage.loadLibrary().library();
		} catch (IOException | UnsupportedOperationException e) {
			Chat.warn("starting practice with an empty library: " + e.getMessage());
			library = new ManeuverLibrary();
		}

		active = new PracticeJob(grid, start, List.copyOf(checkpoints), flags.copy(), floorY,
			library);
		active.begin();
	}

	private void begin() {
		Minecraft minecraft = Minecraft.getInstance();
		// Third person following the bot, so the player can see what it is doing without
		// taking the camera off it.
		minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);

		Chat.good(String.format("practice started: %d checkpoints, floor at y=%.1f",
			checkpoints.size(), floorY));
		Chat.line("it uses YOUR character - no bots are spawned - teleporting you back to the");
		Chat.line("start after each failed attempt, in survival so the physics is real");
		Chat.line("it never stops on its own: end it with %pk train stop, %pk stop or F10");
		Chat.line("every landed route is saved as it happens, so stopping loses nothing");

		for (int i = 0; i < SEARCH_THREADS; i++) {
			searchPool.submit(this::searchLoop);
		}
	}

	public static void stop() {
		if (active == null) {
			return;
		}
		active.shutdown();
		active = null;
	}

	private void shutdown() {
		stopping = true;
		searchPool.shutdownNow();
		if (executor != null) {
			executor.release();
			executor = null;
		}
		restorePlayer();
		save();
		Chat.good(describe());
	}

	/** Writes whatever was verified. Practice never ends on its own, so this is the only save. */
	private void save() {
		if (newManeuvers == 0) {
			Chat.info("nothing new was verified, so the library is unchanged");
			return;
		}
		try {
			Storage.saveLibrary(library);
			Chat.good("saved " + newManeuvers + " verified manoeuvres to " + Storage.libraryFile());
		} catch (IOException e) {
			Chat.error("could not save the manoeuvre library: " + e.getMessage());
		}
	}

	public static String describeActive() {
		return active == null ? "not practising" : active.describe();
	}

	public String describe() {
		return String.format("attempt %d, %d landed, %d new manoeuvres, best %s, drift %.4f | %s",
			attempts, successes, newManeuvers,
			bestTicks == Integer.MAX_VALUE ? "-" : String.format("%.1fs", bestTicks / 20.0),
			worstDriftSeen, lastFailure);
	}

	// ------------------------------------------------------------- the search

	/**
	 * Produces plans on a worker thread, varying the search settings so the queue holds
	 * genuinely different attempts rather than the same one repeatedly.
	 */
	private void searchLoop() {
		int variant = 0;
		while (!stopping && !Thread.currentThread().isInterrupted()) {
			try {
				Candidate candidate = searchOne(variant++);
				if (candidate != null) {
					ready.put(candidate);
				} else {
					// Nothing found with these settings; do not spin.
					Thread.sleep(50);
				}
			} catch (InterruptedException e) {
				return;
			} catch (RuntimeException e) {
				lastFailure = "search crashed: " + e;
				return;
			}
		}
	}

	private Candidate searchOne(int variant) {
		Flags flags = baseFlags.copy();

		// Spread the variants over objective and aggressiveness. Reliability first, per the
		// balanced default, but a fast plan is worth trying once a safe one has landed.
		switch (variant % 4) {
			case 0 -> flags.objective = Flags.Objective.BALANCED;
			case 1 -> flags.objective = Flags.Objective.SAFE;
			case 2 -> flags.objective = Flags.Objective.SPEED;
			default -> {
				flags.objective = Flags.Objective.BALANCED;
				flags.allowSneak = !flags.allowSneak;
			}
		}
		flags.searchWeight = 1.2 + 0.2 * (variant % 5);

		// A leg that keeps failing gets drilled on its own, but a segment that works from a
		// standstill proves nothing, so this never counts as verification.
		boolean fullRoute = focusLeg < 0 || focusAttempts >= SEGMENT_ATTEMPTS;
		List<Checkpoint> legs;
		PlayerState from;
		if (fullRoute) {
			legs = checkpoints;
			from = start.copy();
		} else {
			legs = checkpoints.subList(focusLeg, checkpoints.size());
			from = atCheckpoint(checkpoints.get(Math.max(0, focusLeg - 1)));
		}

		Planner planner = new Planner(new PlayerSim(grid), flags, new GeometricGuide(), library);
		Plan plan = planner.plan(from, legs);
		if (!plan.ok()) {
			lastFailure = plan.stats().message();
			// Only the first few, then the heartbeat carries the news: four threads failing
			// in a loop would otherwise bury the chat.
			if (searchesFailed++ < 3) {
				messages.add("no route yet - " + lastFailure);
			}
			return null;
		}
		messages.add(String.format("found a candidate: %d ticks (%.1fs) over %d checkpoints, %s",
			plan.ticks(), plan.seconds(), legs.size(),
			flags.objective.name().toLowerCase()));
		return new Candidate(plan, flags, List.copyOf(legs), fullRoute, from);
	}

	/** A standing state on a checkpoint, for drilling a later leg. */
	private PlayerState atCheckpoint(Checkpoint checkpoint) {
		return PlayerState.at(checkpoint.blockX() + 0.5, checkpoint.surfaceY(),
			checkpoint.blockZ() + 0.5, start.yaw);
	}

	// ---------------------------------------------------------------- the tick

	public static void onClientTick() {
		if (active != null) {
			active.tick();
		}
	}

	private void tick() {
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (player == null) {
			stop();
			return;
		}

		// Anything the search threads wanted to say, said on the main thread.
		for (String message = messages.poll(); message != null; message = messages.poll()) {
			Chat.info("practice: " + message);
		}
		if (++sinceHeartbeat >= HEARTBEAT_TICKS) {
			sinceHeartbeat = 0;
			heartbeat();
		}

		switch (stage) {
			case SEARCHING -> {
				Candidate candidate = ready.poll();
				if (candidate != null) {
					current = candidate;
					resetPlayer(candidate.from());
					stage = Stage.RESETTING;
					settleTicks = SETTLE_TICKS;
				}
			}
			case RESETTING -> {
				if (--settleTicks <= 0) {
					attempts++;
					Chat.info(String.format("attempt %d: running %.1fs over %d checkpoints%s",
						attempts, current.plan().seconds(), current.legs().size(),
						current.fullRoute() ? "" : " (drilling leg " + (focusLeg + 1) + ")"));
					executor = new Executor(current.plan(), player);
					stage = Stage.ATTEMPTING;
				}
			}
			case ATTEMPTING -> tickAttempt(player);
		}
	}

	/**
	 * A line every five seconds saying what is going on.
	 *
	 * <p>Without it a search that cannot solve the course looks exactly like a crash: the
	 * first real run of this printed "practice started" and then nothing at all for minutes,
	 * which is why it was reported as not working.
	 */
	private void heartbeat() {
		switch (stage) {
			case SEARCHING -> {
				if (attempts == 0 && successes == 0) {
					Chat.overlay(String.format("NeonPK TRAIN: still searching %d checkpoints (%d failed searches)",
						checkpoints.size(), searchesFailed));
					if (searchesFailed > 0 && searchesFailed % 8 == 0) {
						Chat.warn("practice is not finding a route for the whole course. "
							+ "Last reason: " + lastFailure);
						Chat.line("a long course often needs more budget: "
							+ "%pk train stop, then %pk set time 15000 and try fewer checkpoints");
					}
				}
			}
			case ATTEMPTING -> Chat.overlay(overlay());
			case RESETTING -> {
			}
		}
	}

	private void tickAttempt(LocalPlayer player) {
		// Cheap, reliable failure tests first: these maps are built over the void.
		if (player.getY() < floorY) {
			finishAttempt(Outcome.FELL);
			return;
		}
		if (player.isDeadOrDying()) {
			finishAttempt(Outcome.DIED);
			return;
		}

		executor.onClientTick();
		worstDriftSeen = Math.max(worstDriftSeen, executor.worstDrift());

		switch (executor.status()) {
			case RUNNING -> {
			}
			case DESYNCED -> finishAttempt(Outcome.DISAGREED);
			case FINISHED -> finishAttempt(reachedGoal(player) ? Outcome.REACHED_GOAL
				: Outcome.RAN_SHORT);
		}
	}

	private boolean reachedGoal(LocalPlayer player) {
		Checkpoint goal = current.legs().get(current.legs().size() - 1);
		return goal.isReachedBy(player.getX(), player.getY(), player.getZ(), player.onGround());
	}

	private void finishAttempt(Outcome outcome) {
		Plan plan = current.plan();
		if (executor != null) {
			executor.release();
		}
		double drift = executor == null ? 0.0 : executor.worstDrift();
		int reached = executor == null ? 0 : executor.checkpointsReached();
		executor = null;

		switch (outcome) {
			case REACHED_GOAL -> onSuccess(plan, drift);
			case DISAGREED -> {
				// The important one. Repeating this will not fix it.
				lastFailure = String.format(
					"the game disagreed with the simulation by %.3f blocks at checkpoint %d "
						+ "- that is a physics or executor bug, not a search problem", drift, reached + 1);
				Chat.error("NeonPK: " + lastFailure);
				noteLegFailure(reached);
			}
			case FELL -> {
				lastFailure = "fell past the course floor after checkpoint " + reached;
				Chat.warn("attempt " + attempts + ": " + lastFailure);
				noteLegFailure(reached);
			}
			case DIED -> {
				lastFailure = "died after checkpoint " + reached;
				Chat.warn("attempt " + attempts + ": " + lastFailure);
				noteLegFailure(reached);
			}
			case RAN_SHORT -> {
				lastFailure = "the plan ran out " + describeShortfall(reached)
					+ " - the move catalogue or the search is short of something";
				Chat.warn("attempt " + attempts + ": " + lastFailure);
				noteLegFailure(reached);
			}
		}

		current = null;
		stage = Stage.SEARCHING;
	}

	private String describeShortfall(int reached) {
		return reached >= current.legs().size()
			? "on the goal block without standing on it"
			: "at checkpoint " + (reached + 1) + " of " + current.legs().size();
	}

	/** Drills the leg that failed, unless it has already had its turn. */
	private void noteLegFailure(int reachedInCandidate) {
		int absolute = current.fullRoute()
			? reachedInCandidate
			: focusLeg + reachedInCandidate;
		if (focusLeg == absolute) {
			focusAttempts++;
			if (focusAttempts >= SEGMENT_ATTEMPTS) {
				// Back to the whole route: a leg that works from a standstill has not been
				// shown to work with the momentum the run actually arrives with.
				focusLeg = -1;
				focusAttempts = 0;
			}
		} else {
			focusLeg = absolute;
			focusAttempts = 1;
		}
	}

	private void onSuccess(Plan plan, double drift) {
		if (!current.fullRoute()) {
			// A segment landed. That is progress but not proof, so go back to the full route
			// and only record manoeuvres once the real arrival momentum is in play.
			Chat.info(String.format("leg %d landed on its own (drift %.4f); "
				+ "now re-running the whole route to confirm it with real momentum", focusLeg + 1, drift));
			focusLeg = -1;
			focusAttempts = 0;
			return;
		}

		successes++;
		focusLeg = -1;
		focusAttempts = 0;

		boolean improved = plan.ticks() < bestTicks;
		if (improved) {
			bestTicks = plan.ticks();
		}

		int before = library.size();
		double margin = recordManeuvers(plan, drift);
		int added = library.size() - before;
		newManeuvers += added;
		bestMargin = Math.max(bestMargin, margin);

		Chat.good(String.format(
			"landed the whole route in %.1fs, drift %.4f blocks, %d manoeuvres recorded%s",
			plan.seconds(), drift, added, improved ? " (new best time)" : ""));
		lastFailure = "none since the last success";

		// Keep going: the objective is balanced, so once it is reliable, try to shave time.
		if (!stopping) {
			save();
		}
	}

	/**
	 * Splits a landed plan into one manoeuvre per jump and offers each to the library.
	 *
	 * @return the smallest landing margin in the run, which is how reliable it was
	 */
	private double recordManeuvers(Plan plan, double drift) {
		List<PlayerState> states = plan.states();
		double worstMargin = Double.MAX_VALUE;
		int launch = -1;

		for (int i = 0; i < states.size(); i++) {
			PlayerState state = states.get(i);
			boolean airborne = !state.onGround;

			if (airborne && launch < 0) {
				launch = Math.max(0, i - 1);
			} else if (!airborne && launch >= 0) {
				// Landed: everything from the launch tick to here is one manoeuvre.
				double margin = landingMargin(state);
				worstMargin = Math.min(worstMargin, margin);
				offer(plan, states, launch, i, margin, drift);
				launch = -1;
			}
		}

		return worstMargin == Double.MAX_VALUE ? 0.0 : worstMargin;
	}

	private void offer(Plan plan, List<PlayerState> states, int launchTick, int landTick,
	                   double margin, double drift) {
		PlayerState launch = states.get(launchTick);
		PlayerState land = states.get(landTick);

		Maneuver.Entry entry = Maneuver.Entry.of(launch, land.x, land.y, land.z);
		double bearing = entry.bearing();
		Geometry geometry = Geometry.sample(grid, launch.x, launch.y, launch.z, bearing,
			Geometry.DEFAULT_RADIUS, Geometry.DEFAULT_FORWARD);

		int count = landTick - launchTick + 1;
		byte[] keys = new byte[count];
		float[] yawOffsets = new float[count];
		for (int i = 0; i < count; i++) {
			var input = plan.inputs().get(launchTick + i);
			keys[i] = input.keyBits();
			yawOffsets[i] = (float) wrap(input.yaw() - bearing);
		}

		String name = String.format("jump%+.0f/%+.0f/%+.0f%s",
			entry.dx(), entry.dy(), entry.dz(), entry.sprinting() ? "-sprint" : "");
		library.offer(new Maneuver(name, entry, geometry, keys, yawOffsets, margin, drift, 1));
	}

	/** How far the landing was from the edge of whatever it landed on. */
	private double landingMargin(PlayerState land) {
		double offsetX = Math.abs(land.x - (Math.floor(land.x) + 0.5));
		double offsetZ = Math.abs(land.z - (Math.floor(land.z) + 0.5));
		// 0.5 is dead centre of the block; the player is 0.3 wide either side.
		return Math.max(0.0, 0.5 - Math.max(offsetX, offsetZ));
	}

	private static double wrap(double degrees) {
		double d = (degrees + 180.0) % 360.0;
		return (d < 0 ? d + 360.0 : d) - 180.0;
	}

	// ------------------------------------------------------------ player reset

	/** Remembered so practice does not leave the world in creative-flight limbo. */
	private GameType originalGameMode;
	private CameraType originalCamera;

	/**
	 * Puts the real player back on the start block with normal physics.
	 *
	 * <p>Done through the integrated server rather than by sending {@code /tp}: the server
	 * copy is authoritative, so setting velocity, health and food there actually sticks,
	 * whereas a client-side nudge would be corrected away on the next tick.
	 *
	 * <p>Survival mode is forced because an attempt flown in creative proves nothing — the
	 * whole point is that the physics is the physics the player will have on a server.
	 */
	private void resetPlayer(PlayerState to) {
		Minecraft minecraft = Minecraft.getInstance();
		var server = minecraft.getSingleplayerServer();
		if (server == null || minecraft.player == null) {
			stop();
			return;
		}
		if (originalCamera == null) {
			originalCamera = minecraft.options.getCameraType();
		}

		java.util.UUID uuid = minecraft.player.getUUID();
		server.execute(() -> {
			ServerPlayer target = server.getPlayerList().getPlayer(uuid);
			if (target == null) {
				return;
			}
			if (originalGameMode == null) {
				originalGameMode = target.gameMode.getGameModeForPlayer();
			}
			if (target.gameMode.getGameModeForPlayer() != GameType.SURVIVAL) {
				// Also clears flying, which would otherwise make the attempt meaningless.
				target.setGameMode(GameType.SURVIVAL);
			}
			target.getAbilities().flying = false;
			target.onUpdateAbilities();

			target.teleportTo(to.x, to.y, to.z);
			target.setYRot(to.yaw);
			target.setXRot(0.0F);
			target.setDeltaMovement(to.vx, to.vy, to.vz);
			target.resetFallDistance();
			target.setHealth(target.getMaxHealth());
			target.getFoodData().setFoodLevel(20);
			target.getFoodData().setSaturation(5.0F);
			target.setSprinting(false);
		});
	}

	/** Hands the world back the way it was found. */
	private void restorePlayer() {
		Minecraft minecraft = Minecraft.getInstance();
		if (originalCamera != null) {
			minecraft.options.setCameraType(originalCamera);
			originalCamera = null;
		}
		var server = minecraft.getSingleplayerServer();
		if (server == null || minecraft.player == null || originalGameMode == null) {
			return;
		}
		java.util.UUID uuid = minecraft.player.getUUID();
		GameType restore = originalGameMode;
		originalGameMode = null;
		server.execute(() -> {
			ServerPlayer target = server.getPlayerList().getPlayer(uuid);
			if (target != null && target.gameMode.getGameModeForPlayer() != restore) {
				target.setGameMode(restore);
			}
		});
	}

	/** The overlay line while practising. */
	public static String overlay() {
		if (active == null) {
			return "";
		}
		String stage = switch (active.stage) {
			case SEARCHING -> "searching";
			case RESETTING -> "resetting";
			case ATTEMPTING -> "attempt " + active.attempts;
		};
		return String.format("NeonPK TRAIN %s | %d landed / %d | new %d | %s%s",
			stage, active.successes, active.attempts, active.newManeuvers,
			active.bestTicks == Integer.MAX_VALUE ? "no time yet"
				: String.format("best %.1fs", active.bestTicks / 20.0),
			Freecam.isEnabled() ? " | freecam" : "");
	}

	/** The candidate plan currently being attempted, for the route overlay. */
	public static Plan activePlan() {
		return active == null || active.current == null ? null : active.current.plan();
	}

	/** Sorted worst-first, for a report on what still needs work. */
	public static List<String> report() {
		if (active == null) {
			return List.of();
		}
		List<Maneuver> all = new ArrayList<>(active.library.all());
		all.sort(Comparator.comparingDouble(Maneuver::margin));
		List<String> lines = new ArrayList<>();
		for (int i = 0; i < Math.min(8, all.size()); i++) {
			lines.add(all.get(i).toString());
		}
		return lines;
	}
}
