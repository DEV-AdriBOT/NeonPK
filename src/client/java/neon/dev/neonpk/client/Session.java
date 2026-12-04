package neon.dev.neonpk.client;

import neon.dev.neonpk.client.capture.WorldCapture;
import neon.dev.neonpk.client.exec.Executor;
import neon.dev.neonpk.client.freecam.Freecam;
import neon.dev.neonpk.client.render.RouteRenderer;
import neon.dev.neonpk.client.train.TrainingJob;
import neon.dev.neonpk.core.agent.Mlp;
import neon.dev.neonpk.core.agent.NnGuide;
import neon.dev.neonpk.core.config.Flags;
import neon.dev.neonpk.core.plan.GeometricGuide;
import neon.dev.neonpk.core.plan.Guide;
import neon.dev.neonpk.core.plan.Plan;
import neon.dev.neonpk.core.plan.Planner;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.route.Route;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.io.IOException;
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

	private Mlp network;
	private boolean networkLoadAttempted;

	private Plan plan;
	private Executor executor;
	private Planner activePlanner;
	private Thread planThread;
	private volatile Plan pendingPlan;
	private volatile String planError;
	private int retriesLeft;

	private Session() {
	}

	public static Session get() {
		return INSTANCE;
	}

	public Phase phase() {
		return phase;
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

	/** The guide the planner will use, falling back to the geometric one. */
	public Guide guideFor(BlockGrid grid) {
		if (!flags.useNn) {
			return new GeometricGuide();
		}
		Mlp loaded = network();
		if (loaded == null) {
			return new GeometricGuide();
		}
		try {
			return new NnGuide(loaded, grid);
		} catch (IllegalArgumentException e) {
			// Weights saved by an older build whose feature layout has since changed.
			// Planning with the plain heuristic is far better than refusing to run.
			Chat.warn("the saved weights do not fit this version (" + e.getMessage()
				+ "), using the geometric heuristic; retrain with %pk train");
			network = null;
			return new GeometricGuide();
		}
	}

	public Mlp network() {
		if (!networkLoadAttempted) {
			networkLoadAttempted = true;
			try {
				network = Storage.loadWeights();
			} catch (IOException e) {
				Chat.warn("could not read the trained weights: " + e.getMessage());
				network = null;
			}
		}
		return network;
	}

	public void network(Mlp network) {
		this.network = network;
		this.networkLoadAttempted = true;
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
		if (phase != Phase.IDLE || TrainingJob.isRunning()) {
			Chat.warn("already busy; %pk stop first");
			return;
		}
		if (trainingArguments != null) {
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
			: "TRAIN: freecam on. left click = checkpoint, right click = finish and TRAIN (no execution).");
		Chat.line("%pk undo removes the last one, %pk stop cancels");
		warnAboutSettings(minecraft);
	}

	/** Things that would silently desync a run, worth saying before it happens. */
	private void warnAboutSettings(Minecraft minecraft) {
		if (minecraft.options.autoJump().get()) {
			Chat.warn("auto-jump is on; it is not simulated and will desync the run. "
				+ "Turn it off in Controls.");
		}
		if (minecraft.player != null && minecraft.player.getFoodData().getFoodLevel() <= 6
			&& !minecraft.player.getAbilities().mayfly) {
			Chat.warn("food is below 7, so the player cannot sprint and the plan will not match");
		}
	}

	/** Left click while marking: add the aimed block as a checkpoint. */
	public boolean onMarkClick() {
		if (phase != Phase.MARKING) {
			return false;
		}

		Minecraft minecraft = Minecraft.getInstance();
		BlockHitResult hit = aimedBlock(minecraft);
		if (hit == null) {
			Chat.warn("nothing in the crosshair to stand on");
			return true;
		}

		BlockPos pos = hit.getBlockPos();
		Double surface = surfaceY(minecraft, pos);
		if (surface == null) {
			Chat.warn("that block has no surface to land on");
			return true;
		}

		Checkpoint checkpoint = Checkpoint
			.onSurface(pos.getX(), pos.getY(), pos.getZ(), surface)
			.withTolerance(flags.tolerance);
		route.add(checkpoint);
		Chat.info("checkpoint " + route.size() + " at " + checkpoint);
		return true;
	}

	/** Right click while marking: that block is the finish, so plan and go. */
	public boolean onFinishClick() {
		if (phase != Phase.MARKING) {
			return false;
		}
		// The block being right-clicked is the finish line, so it becomes the last checkpoint.
		int previousSize = route.size();
		onMarkClick();
		if (route.size() == previousSize) {
			Chat.warn("aim at the block to finish on");
			return true;
		}

		Freecam.disable();
		if (trainingArguments != null) {
			List<String> arguments = trainingArguments;
			PlayerState start = trainingStart;
			trainingArguments = null;
			trainingStart = null;
			phase = Phase.IDLE;
			try {
				TrainingJob.start(arguments, start);
			} catch (RuntimeException e) {
				Chat.error("could not start training: " + e.getMessage());
			}
		} else {
			Chat.good("finish marked, " + route.size() + " checkpoints. planning...");
			startPlanning();
		}
		return true;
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
		if (TrainingJob.isRunning()) {
			Chat.warn("wait for training to finish, or %pk train stop");
			return;
		}
		// A fresh run gets a fresh retry budget; a retry keeps counting down.
		retriesLeft = flags.retries;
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

		route.retolerance(flags.tolerance);

		BlockGrid grid;
		try {
			grid = WorldCapture.around(minecraft.level,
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

		Flags runFlags = flags.copy();
		List<Checkpoint> legs = List.copyOf(checkpoints);
		Planner planner = new Planner(new PlayerSim(grid), runFlags, guideFor(grid));

		pendingPlan = null;
		planError = null;
		activePlanner = planner;
		phase = Phase.PLANNING;

		planThread = new Thread(() -> {
			try {
				pendingPlan = planner.plan(start, legs);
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

		startRunning(ready);
	}

	// -------------------------------------------------------------- running

	private void startRunning(Plan ready) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player == null) {
			phase = Phase.IDLE;
			return;
		}
		executor = new Executor(ready, minecraft.player);
		phase = Phase.RUNNING;
	}

	public void stop(String reason) {
		trainingArguments = null;
		trainingStart = null;
		if (TrainingJob.isRunning()) {
			TrainingJob.stop();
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
			} else {
				Chat.overlay("NeonPK: planning...");
			}
		}

		if (phase == Phase.RUNNING && executor != null) {
			if (minecraft.player == null) {
				stop("the player is gone");
				return;
			}
			executor.onClientTick();

			switch (executor.status()) {
				case RUNNING -> Chat.overlay(String.format("NeonPK %d/%d  cp %d/%d  drift %.2f",
					executor.tick(), executor.totalTicks(),
					executor.checkpointsReached(), route.size(), executor.drift()));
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
				+ " | left: checkpoint | right: "
				+ (trainingArguments == null ? "run" : "train") + " | " + route.size() + " checkpoints");
		} else if (TrainingJob.isRunning()) {
			Chat.overlay("NeonPK TRAIN | " + TrainingJob.describe());
		}
		if (route.isEmpty() && plan == null) {
			return;
		}

		int reached = executor == null ? 0 : executor.checkpointsReached();
		boolean showPath = flags.debug || phase == Phase.RUNNING || flags.dryRun;
		RouteRenderer.emit(minecraft, route, plan, reached, showPath);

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
		var shape = state.getCollisionShape(minecraft.level, pos);
		if (shape.isEmpty()) {
			return null;
		}
		return pos.getY() + shape.bounds().maxY;
	}

}
