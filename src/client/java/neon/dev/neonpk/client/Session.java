package neon.dev.neonpk.client;

import neon.dev.neonpk.client.capture.WorldCapture;
import neon.dev.neonpk.client.exec.Executor;
import neon.dev.neonpk.client.freecam.Freecam;
import neon.dev.neonpk.client.render.RouteRenderer;
import neon.dev.neonpk.client.train.PracticeJob;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.lib.ManeuverLibrary;
import neon.dev.neonpk.core.plan.GeometricGuide;
import neon.dev.neonpk.core.plan.Plan;
import neon.dev.neonpk.core.plan.Planner;
import neon.dev.neonpk.core.plan.Variants;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.route.Route;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Ties everything together: marking a route in freecam, planning it, and running it.
 *
 * <p>Planning happens on a worker thread. The world is captured into an immutable
 * {@link BlockGrid} on the main thread first, and the planner touches nothing else from
 * Minecraft, so the game keeps rendering while a long search runs instead of freezing.
 */
public final class Session {

	/** How far from the camera a checkpoint can be marked. */
	private static final double MARK_RANGE = 192.0;

	public enum Phase {
		IDLE,
		/** In freecam, clicking out a route. */
		MARKING,
		/** The search is running on a worker thread. */
		PLANNING,
		/** The bot is running the plan. */
		RUNNING
	}

	private static final Session INSTANCE = new Session();

	private final Route route = new Route();
	private Flags flags = new Flags();
	private Phase phase = Phase.IDLE;
	private List<String> trainingArguments;
	private PlayerState trainingStart;

	private ManeuverLibrary library;
	private String librarySource = "not loaded yet";
	private boolean libraryLoadAttempted;

	private Plan plan;
	private Executor executor;
	private Planner activePlanner;
	private Thread planThread;
	private volatile Plan pendingPlan;
	private volatile String planError;
	private int retriesLeft;
	/** The exact state every current plan was computed from. */
	private PlayerState planStart;
	/** Checkpoints the current plan is for, so a stale plan can be recomputed. */
	private List<Checkpoint> planCheckpoints = List.of();
	private BlockGrid planGrid;
	/** One automatic re-capture if the world moved under the search. */
	private int planRestartsLeft;

	private Session() {
	}

	public static Session get() {
		return INSTANCE;
	}

	public Phase phase() {
		return phase;
	}

	/**
	 * Whether the mod is doing something that the world must not change under.
	 *
	 * <p>Used to keep clicks from reaching the world: the right click that confirms the
	 * finish is usually still held when freecam turns off, and that places a block exactly
	 * where the bot is about to jump. The plan was computed against the world as captured, so
	 * a single block appearing is enough to desync the run — which is precisely what happened
	 * the first time this was tried.
	 */
	public boolean isBusy() {
		return phase != Phase.IDLE || PracticeJob.isRunning();
	}

	public Route route() {
		return route;
	}

	public Flags flags() {
		return flags;
	}

	public void flags(Flags flags) {
		this.flags = flags;
	}

	public Plan plan() {
		return plan;
	}

	/**
	 * The manoeuvre library, loaded once and kept.
	 *
	 * <p>A library that cannot be read is reported and then ignored: searching from scratch
	 * is slower but correct, whereas refusing to plan would make a bad file fatal.
	 */
	public ManeuverLibrary library() {
		if (!libraryLoadAttempted) {
			libraryLoadAttempted = true;
			try {
				Storage.LoadedLibrary loaded = Storage.loadLibrary();
				library = loaded.library();
				librarySource = loaded.source();
				ManeuverLibrary.LoadReport report = loaded.report();
				if (report.degraded()) {
					Chat.warn("manoeuvre library: " + report.loaded() + " loaded, "
						+ report.skipped() + " dropped"
						+ (report.note().isEmpty() ? "" : " - " + report.note()));
				}
			} catch (UnsupportedOperationException e) {
				// Written by a newer build: guessing at the fields would be worse than this.
				Chat.error("manoeuvre library refused: " + e.getMessage());
				library = new ManeuverLibrary();
				librarySource = "refused, planning without it";
			} catch (IOException e) {
				Chat.warn("could not read the manoeuvre library: " + e.getMessage());
				library = new ManeuverLibrary();
				librarySource = "unreadable, planning without it";
			}
		}
		return library;
	}

	public String librarySource() {
		return librarySource;
	}

	/** Forces a reload, for after practice has written new manoeuvres. */
	public void forgetLibrary() {
		libraryLoadAttempted = false;
		library = null;
	}

	// ------------------------------------------------------------- marking

	public void beginMarking(Flags flags) {
		beginMarking(flags, null);
	}

	public void beginTrainingMarking(Flags flags, List<String> arguments) {
		beginMarking(flags, List.copyOf(arguments));
	}

	private void beginMarking(Flags flags, List<String> trainingArguments) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null || minecraft.level == null) {
			Chat.error("join a world first");
			return;
		}
		if (phase != Phase.IDLE || PracticeJob.isRunning()) {
			Chat.warn("already busy; %pk stop first");
			return;
		}
		boolean markedEndpoints = trainingArguments != null && trainingArguments.contains("@endpoints");
		if (trainingArguments != null && !markedEndpoints) {
			var player = minecraft.player;
			if (!player.onGround() || player.getAbilities().flying || player.isPassenger()
				|| player.getDeltaMovement().horizontalDistanceSqr() > 0.0001) {
				Chat.error("stand still on the starting block, not flying, then %pk train");
				return;
			}
			trainingStart = PlayerState.at(player.getX(), player.getY(), player.getZ(), player.getYRot());
			trainingStart.vy = player.getDeltaMovement().y;
		} else {
			trainingStart = null;
		}
		this.trainingArguments = trainingArguments;

		this.flags = flags;
		route.clear();
		plan = null;
		phase = Phase.MARKING;
		Freecam.enable();

		Chat.good(trainingArguments == null
			? "RUN: freecam on. left click = checkpoint, right click = finish and run."
			: trainingArguments.contains("@endpoints")
				? "TRAIN endpoints: left click the start block, right click the finish block."
				: "TRAIN: freecam on. left click = checkpoint, right click = finish and TRAIN (no execution).");
		Chat.line("%pk undo removes the last one, %pk stop cancels");
		warnAboutSettings(minecraft);
	}

	/** Says up front what would make a plan invalid, rather than after the bot has fallen. */
	private void warnAboutSettings(Minecraft minecraft) {
		Preflight.report(Preflight.check(minecraft, flags), "run");
	}

	/** Left click while marking: add the aimed block as a checkpoint. */
	public boolean onMarkClick() {
		if (phase != Phase.MARKING) {
			return false;
		}
		Checkpoint checkpoint = aimedCheckpoint();
		if (checkpoint != null) {
			if (trainingArguments != null && trainingArguments.contains("@endpoints")) {
				if (trainingStart != null) {
					Chat.warn("endpoint training uses one left click for the start; right click the finish next");
					return true;
				}
				LocalPlayer player = Minecraft.getInstance().player;
				if (player == null) {
					Chat.error("lost the player while selecting the start portal");
					return true;
				}
				trainingStart = PlayerState.at(checkpoint.blockX() + 0.5, checkpoint.surfaceY(),
					checkpoint.blockZ() + 0.5, player.getYRot());
				// Endpoint practice resets and settles on the selected block before replay.
				trainingStart.vy = -PlayerSim.GRAVITY * PlayerSim.AIR_DRAG_VERTICAL;
				Chat.good("training start at " + checkpoint + "; now right click the finish block");
				return true;
			}
			route.add(checkpoint);
			Chat.info("checkpoint " + route.size() + " at " + checkpoint
				+ (checkpoint.mustLand() ? "" : " (climb)"));
		}
		return true;
	}

	private Checkpoint aimedCheckpoint() {
		Minecraft minecraft = Minecraft.getInstance();
		BlockHitResult hit = aimedBlock(minecraft);
		if (hit == null || minecraft.level == null) {
			Chat.warn("nothing in the crosshair to stand on");
			return null;
		}

		BlockPos pos = hit.getBlockPos();
		boolean climbable = minecraft.level.getBlockState(pos).is(net.minecraft.tags.BlockTags.CLIMBABLE);
		Double surface = surfaceY(minecraft, pos);
		if (surface == null) {
			Chat.warn("that block has no surface to land on");
			return null;
		}

		return (climbable
			? Checkpoint.onClimbable(pos.getX(), pos.getY(), pos.getZ())
			: Checkpoint.onSurface(pos.getX(), pos.getY(), pos.getZ(), surface))
			.withTolerance(flags.tolerance);
	}

	/** Right click while marking: that block is the finish, so plan and go. */
	public boolean onFinishClick() {
		if (phase != Phase.MARKING) {
			return false;
		}
		if (trainingArguments != null && trainingArguments.contains("@endpoints")
			&& trainingStart == null) {
			Chat.warn("left click the start portal before right clicking the finish portal");
			return true;
		}
		Checkpoint finish = aimedCheckpoint();
		if (finish == null) {
			return true;
		}
		// Confirming a block already marked last should keep it as a single goal.
		if (!finish.equals(route.last())) {
			route.add(finish);
		}
		Chat.info("finish at " + finish + (finish.mustLand() ? "" : " (climb)"));

		Freecam.disable();
		if (trainingArguments != null) {
			PlayerState start = trainingStart;
			trainingArguments = null;
			trainingStart = null;
			phase = Phase.IDLE;
			startPractice(start);
		} else {
			Chat.good("finish marked, " + route.size() + " checkpoints. planning...");
			startPlanning();
		}
		return true;
	}

	/**
	 * Captures the marked course and hands it to practice.
	 *
	 * <p>The capture happens here, on the main thread, because reading block states off the
	 * live world from a worker is a data race. Everything after this point works from the
	 * immutable grid.
	 */
	private void startPractice(PlayerState start) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.level == null || start == null) {
			Chat.error("lost the world while marking");
			return;
		}

		route.retolerance(flags.tolerance);
		List<Checkpoint> checkpoints = List.copyOf(route.checkpoints());

		BlockGrid grid;
		try {
			// A route selected by just its endpoints can bend away from the straight line.
			grid = checkpoints.size() == 1
				? WorldCapture.around(minecraft.level, start.x, start.y, start.z, checkpoints, 32)
				: WorldCapture.around(minecraft.level, start.x, start.y, start.z, checkpoints);
		} catch (WorldCapture.TooBigException e) {
			Chat.error(e.getMessage());
			return;
		}

		try {
			PracticeJob.start(grid, start, checkpoints, flags);
		} catch (RuntimeException e) {
			Chat.error("could not start practice: " + e.getMessage());
		}
	}

	public void undo() {
		Checkpoint removed = route.undo();
		if (removed == null) {
			Chat.warn("no checkpoints to remove");
		} else {
			Chat.info("removed the checkpoint at " + removed + ", " + route.size() + " left");
		}
	}

	// ------------------------------------------------------------- planning

	/** Captures the world and kicks off the search on a worker thread. */
	public void startPlanning() {
		if (PracticeJob.isRunning()) {
			Chat.warn("wait for training to finish, or %pk train stop");
			return;
		}
		// A fresh run gets a fresh retry budget; a retry keeps counting down.
		retriesLeft = flags.retries;
		planRestartsLeft = 1;
		startPlanning(List.copyOf(route.checkpoints()));
	}

	/**
	 * Plans only the given checkpoints, which is how a retry picks up from where the run
	 * got to instead of starting the course again.
	 */
	public void startPlanning(List<Checkpoint> checkpoints) {
		Minecraft minecraft = Minecraft.getInstance();
		LocalPlayer player = minecraft.player;
		if (player == null || minecraft.level == null) {
			Chat.error("join a world first");
			phase = Phase.IDLE;
			return;
		}
		if (checkpoints.isEmpty()) {
			Chat.error("no checkpoints marked");
			phase = Phase.IDLE;
			return;
		}

		// Re-checked here rather than only at marking time: the player may have eaten,
		// mounted a boat or picked up an effect while clicking out the route.
		Flags checked = flags.copy();
		if (!Preflight.report(Preflight.check(minecraft, checked), "plan this route")) {
			phase = Phase.IDLE;
			return;
		}
		flags = checked;

		// A plan describes a precise starting state. If the player is walking or
		// falling, the game will have moved on by the time the search finishes and
		// the replay starts from somewhere else, so refuse rather than plan a run
		// that is stale before it begins.
		holdStill(player);
		if (!isSteady(player)) {
			Chat.error("stand still on the ground before planning; the search can take "
				+ "several seconds and the start would move underneath it");
			phase = Phase.IDLE;
			return;
		}

		route.retolerance(flags.tolerance);

		BlockGrid grid;
		try {
			// Only the finish marked: the route can bend far from the straight line.
			grid = checkpoints.size() == 1
				? WorldCapture.around(minecraft.level, player.getX(), player.getY(), player.getZ(),
					checkpoints, 32)
				: WorldCapture.around(minecraft.level,
					player.getX(), player.getY(), player.getZ(), checkpoints);
		} catch (WorldCapture.TooBigException e) {
			Chat.error(e.getMessage());
			phase = Phase.IDLE;
			return;
		}

		PlayerState start = PlayerState.at(player.getX(), player.getY(), player.getZ(),
			player.getYRot());
		start.onGround = player.onGround();
		start.vx = player.getDeltaMovement().x;
		start.vy = player.getDeltaMovement().y;
		start.vz = player.getDeltaMovement().z;
		start.sprinting = player.isSprinting();
		planStart = start.copy();
		planCheckpoints = List.copyOf(checkpoints);
		planGrid = grid;

		Flags runFlags = flags.copy();
		List<Checkpoint> legs = List.copyOf(checkpoints);

		// Several search settings at once, because one is demonstrably not enough: practice
		// sweeps them and lands jumps that a single default search then calls unreachable.
		List<Flags> variants = Variants.of(runFlags);
		ManeuverLibrary knownMoves = library();
		List<Planner> planners = new ArrayList<>(variants.size());
		for (Flags variant : variants) {
			planners.add(new Planner(new PlayerSim(grid), variant, new GeometricGuide(),
				knownMoves));
		}

		pendingPlan = null;
		planError = null;
		activePlanner = planners.get(0);
		phase = Phase.PLANNING;

		// A long course is many seconds of search, and silence reads as a hang.
		long baseBudgetMs = (long) legs.size() * runFlags.timeBudgetMs * variants.size();
		if (baseBudgetMs > 8000) {
			Chat.info(String.format("planning %d checkpoints with up to %d search variants "
					+ "(%d ms per checkpoint per variant; backtracking can add attempts). F10 or C aborts.",
				legs.size(), variants.size(), runFlags.timeBudgetMs));
		}

		planThread = new Thread(() -> {
			Plan best = null;
			try {
				for (int i = 0; i < planners.size(); i++) {
					Planner planner = planners.get(i);
					activePlanner = planner;
					Plan attempt = planner.plan(start, legs);
					if (attempt.ok()) {
						pendingPlan = attempt;
						return;
					}
					// Keep the attempt that got furthest, so the failure message is the most
					// informative one rather than merely the last.
					if (best == null || attempt.stats().failedLeg() > best.stats().failedLeg()) {
						best = attempt;
					}
					if (planner.wasCancelled()) {
						break;
					}
				}
				pendingPlan = best;
			} catch (Throwable t) {
				planError = t.getClass().getSimpleName() + ": " + t.getMessage();
			}
		}, "NeonPK-planner");
		planThread.setDaemon(true);
		planThread.start();
	}

	private void onPlanReady(Plan ready) {
		activePlanner = null;
		planThread = null;
		plan = ready;

		if (!ready.ok()) {
			Chat.error(ready.summary());
			phase = Phase.IDLE;
			return;
		}

		Chat.good("route found: " + ready.summary());
		if (flags.dryRun) {
			Chat.info("--dry is set, so the route is only drawn");
			phase = Phase.IDLE;
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		boolean stale = minecraft.player == null || planStart == null
			|| driftedFromPlanStart(minecraft.player, planStart);

		if (stale) {
			if (planRestartsLeft > 0 && minecraft.player != null
				&& isSteady(minecraft.player) && planCheckpoints.size() > 0) {
				planRestartsLeft--;
				plan = null;
				Chat.warn("the character moved while the route was being found; "
					+ "re-capturing the start and planning again");
				startPlanning(planCheckpoints);
				return;
			}
			Chat.error("the character moved while planning, so this route no longer starts "
				+ "where you are; stand still and %pk run again");
			plan = null;
			phase = Phase.IDLE;
			return;
		}

		startRunning(ready);
	}

	/** How much the live player differs from the state the plan was computed from. */
	private static boolean driftedFromPlanStart(LocalPlayer player, PlayerState start) {
		double dx = player.getX() - start.x;
		double dy = player.getY() - start.y;
		double dz = player.getZ() - start.z;
		double velocityX = player.getDeltaMovement().x - start.vx;
		double velocityZ = player.getDeltaMovement().z - start.vz;
		return dx * dx + dy * dy + dz * dz > 0.0025
			|| velocityX * velocityX + velocityZ * velocityZ > 0.0025
			|| player.onGround() != start.onGround;
	}

	/** Standing still on a solid surface, the only state a long search can start from. */
	private static boolean isSteady(LocalPlayer player) {
		return player.onGround()
			&& !player.getAbilities().flying
			&& !player.isPassenger()
			&& player.getDeltaMovement().horizontalDistanceSqr() < 0.0025;
	}

	/**
	 * Drops movement keys for this tick. Minecraft reads the input during the player
	 * tick, after this callback, so this is what keeps the character on the block while
	 * a search runs instead of letting it walk off and invalidate the plan.
	 */
	private static void holdStill(LocalPlayer player) {
		if (player.input != null) {
			// KeyboardInput.tick() rebuilds moveVector from keyPresses later this
			// tick, so clearing the keys is enough.
			player.input.keyPresses = Input.EMPTY;
		}
		player.setSprinting(false);
	}

	// -------------------------------------------------------------- running

	private void startRunning(Plan ready) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			phase = Phase.IDLE;
			return;
		}
		executor = planGrid == null || planCheckpoints.isEmpty()
			? new Executor(ready, minecraft.player)
			: new Executor(ready, minecraft.player, new PlayerSim(planGrid), planCheckpoints.getLast());
		phase = Phase.RUNNING;
	}

	/**
	 * F10: give the keyboard back this instant.
	 *
	 * <p>Separate from {@link #stop} because it must work from any phase and must never be
	 * the thing that throws. Releasing the executor is what actually returns control, so it
	 * happens first and unconditionally.
	 */
	public void panicStop() {
		if (executor != null) {
			try {
				executor.release();
			} catch (RuntimeException ignored) {
				// Nothing useful to do; the point is that the keys are let go.
			}
			executor = null;
		}
		boolean wasBusy = phase != Phase.IDLE || PracticeJob.isRunning();
		stop("F10");
		if (wasBusy) {
			Chat.warn("stopped by F10, you have control");
		} else {
			Chat.info("nothing was running");
		}
	}

	public void stop(String reason) {
		trainingArguments = null;
		trainingStart = null;
		if (PracticeJob.isRunning()) {
			PracticeJob.stop();
			// Practice has just written manoeuvres; a later run must see them whether it
			// was stopped with the command, with C, or with F10.
			forgetLibrary();
		}
		if (executor != null) {
			executor.release();
			executor = null;
		}
		if (activePlanner != null) {
			activePlanner.cancel();
			activePlanner = null;
		}
		if (Freecam.isEnabled()) {
			Freecam.disable();
		}
		if (phase != Phase.IDLE) {
			Chat.info("stopped: " + reason);
		}
		phase = Phase.IDLE;
	}

	// ----------------------------------------------------------------- tick

	public void onClientTick(Minecraft minecraft) {
		Freecam.onClientTick(minecraft);

		if (phase == Phase.PLANNING) {
			// The start state was captured before the search began. Keeping the
			// keyboard away from the character is what makes that state still true
			// when the plan is ready to run.
			if (minecraft.player != null) {
				holdStill(minecraft.player);
			}
			if (planError != null) {
				Chat.error("planning failed: " + planError);
				planError = null;
				activePlanner = null;
				planThread = null;
				phase = Phase.IDLE;
			} else if (pendingPlan != null) {
				Plan ready = pendingPlan;
				pendingPlan = null;
				onPlanReady(ready);
			} else if (activePlanner != null) {
				int total = activePlanner.legsTotal();
				Chat.overlay(total > 0
					? String.format("NeonPK: planning checkpoint %d of %d...",
						Math.min(activePlanner.legsDone() + 1, total), total)
					: "NeonPK: planning...");
			}
		}

		if (phase == Phase.RUNNING && executor != null) {
			if (minecraft.player == null) {
				stop("the player is gone");
				return;
			}
			executor.onClientTick();

			switch (executor.status()) {
				case RUNNING -> Chat.overlay(String.format(
					"NeonPK RUN %.1fs / %.1fs | checkpoint %d/%d | drift %.2f",
					executor.tick() / 20.0, executor.totalTicks() / 20.0,
					Math.min(executor.checkpointsReached() + 1, route.size()), route.size(),
					executor.drift()));
				case FINISHED -> {
					Chat.good("finished: " + executor.message());
					executor.release();
					executor = null;
					phase = Phase.IDLE;
				}
				case DESYNCED -> onDesync();
			}
		}
	}

	/** The run went off the rails: re-plan from where the player actually is, if allowed. */
	private void onDesync() {
		String message = executor.message();
		int reached = executor.checkpointsReached();
		executor.release();
		executor = null;

		LocalPlayer player = Minecraft.getInstance().player;
		// Re-planning in mid-air is what made a desync cascade: the search takes
		// seconds, the character keeps falling through them, and the new plan is
		// stale on its first tick. On a server nothing can rewind the character,
		// so there is no safe place to continue from unless it has landed.
		if (!isSteady(player)) {
			Chat.error("run desynced (" + message + "). The character is moving or airborne, "
				+ "so there is no stable point to re-plan from; the run is stopped. "
				+ "On a server, use %pk set retries 0 to end here without retrying.");
			phase = Phase.IDLE;
			return;
		}

		if (retriesLeft <= 0) {
			Chat.error("run desynced (" + message + ")");
			phase = Phase.IDLE;
			return;
		}

		retriesLeft--;
		Chat.warn("run desynced (" + message + "), re-planning from here, "
			+ (retriesLeft + 1) + " tries left");

		// Only what is still ahead: re-planning the whole course would send the bot back
		// to the start line.
		List<Checkpoint> remaining = List.copyOf(
			route.checkpoints().subList(Math.min(reached, route.size()), route.size()));
		if (remaining.isEmpty()) {
			Chat.info("nothing left to run");
			phase = Phase.IDLE;
			return;
		}
		startPlanning(remaining);
	}

	public void onRenderTick(Minecraft minecraft) {
		if (phase == Phase.MARKING) {
			Chat.overlay((trainingArguments == null ? "NeonPK RUN" : "NeonPK TRAIN")
				+ " | left click: checkpoint | right click: "
				+ (trainingArguments == null ? "run" : "practise")
				+ " | Z undo | C cancel | " + route.size() + " marked");
		} else if (PracticeJob.isRunning()) {
			Chat.overlay(PracticeJob.overlay());
		}

		// While practising, the plan being attempted is the interesting one; the session's
		// own last plan is stale.
		Plan drawn = PracticeJob.isRunning() ? PracticeJob.activePlan() : plan;

		// Nothing is drawn once the session is idle. The checkpoints are still remembered,
		// so %pk run replays them, but leaving them lit up after a run has finished or
		// failed just litters the world with markers that no key makes go away.
		boolean active = phase != Phase.IDLE || PracticeJob.isRunning();
		if (!active && !flags.debug) {
			return;
		}
		if (route.isEmpty() && drawn == null) {
			return;
		}

		int reached = executor == null ? 0 : executor.checkpointsReached();
		boolean showPath = flags.debug || phase == Phase.RUNNING || flags.dryRun
			|| PracticeJob.isRunning();
		RouteRenderer.emit(minecraft, route, drawn, reached, showPath);

		if (phase == Phase.MARKING) {
			BlockHitResult hit = aimedBlock(minecraft);
			if (hit != null) {
				BlockPos pos = hit.getBlockPos();
				Double surface = surfaceY(minecraft, pos);
				if (surface != null) {
					RouteRenderer.emitAimedBlock(minecraft, pos.getX(), pos.getY(), surface, pos.getZ());
				}
			}
		}
	}

	public void onDisconnect() {
		stop("left the world");
		route.clear();
		plan = null;
	}

	// ------------------------------------------------------------- aiming

	/** What the camera is pointing at, out to {@link #MARK_RANGE}. */
	private static BlockHitResult aimedBlock(Minecraft minecraft) {
		var camera = Freecam.isEnabled() ? Freecam.camera() : minecraft.player;
		if (camera == null) {
			return null;
		}
		HitResult hit = camera.pick(MARK_RANGE, 0.0F, false);
		if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
			return block;
		}
		return null;
	}

	/**
	 * The height a player's feet rest at when standing on this block, or null if there is
	 * nothing to stand on.
	 */
	private static Double surfaceY(Minecraft minecraft, BlockPos pos) {
		if (minecraft.level == null) {
			return null;
		}
		BlockState state = minecraft.level.getBlockState(pos);
		if (state.is(net.minecraft.tags.BlockTags.CLIMBABLE)) {
			return pos.getY() + 0.5;
		}
		var shape = state.getCollisionShape(minecraft.level, pos);
		if (shape.isEmpty()) {
			return null;
		}
		return pos.getY() + shape.bounds().maxY;
	}

}
