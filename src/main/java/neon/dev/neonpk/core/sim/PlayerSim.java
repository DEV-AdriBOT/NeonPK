package neon.dev.neonpk.core.sim;

/**
 * A tick-for-tick reimplementation of Minecraft 26.2 player movement.
 *
 * <p>Every step below mirrors a specific piece of the real code, in the real order:
 * {@code LocalPlayer.aiStep} (sprint and crouch bookkeeping) → {@code LivingEntity.aiStep}
 * (velocity cleanup, jump) → {@code LivingEntity.travelInAir} → {@code Entity.move}
 * (sneak edge back-off, axis-by-axis collision, step-up, fall damage, bounce, speed factor).
 *
 * <p>Fidelity is the whole point: a plan is only worth anything if the game reproduces it
 * exactly. {@code PlayerSimTest} pins the known-good numbers, and {@code %pk verify} replays
 * a live run against this class and reports the drift.
 *
 * <p><b>Deliberately not simulated:</b> swimming and lava movement ({@code travelInFluid}),
 * elytra, riding, levitation and jump-boost effects, and auto-jump. The planner therefore
 * treats liquids as terminal — lava is a hazard, water is a safe landing it will not swim out
 * of — and the executor refuses to run with auto-jump enabled.
 */
public final class PlayerSim {

	public static final double WIDTH = 0.6;
	public static final double HEIGHT_STANDING = 1.8;
	public static final double HEIGHT_CROUCHING = 1.5;

	/** {@code Attributes.GRAVITY} default. */
	public static final double GRAVITY = 0.08;
	/** {@code Attributes.MOVEMENT_SPEED} for players. */
	public static final double BASE_SPEED = 0.1;
	/** {@code SPEED_MODIFIER_SPRINTING}: +30% of the total. */
	public static final double SPRINT_MULTIPLIER = 1.3;
	/** {@code Attributes.JUMP_STRENGTH} default. */
	public static final float JUMP_POWER = 0.42F;
	public static final float AIR_DRAG_HORIZONTAL = 0.91F;
	public static final float AIR_DRAG_VERTICAL = 0.98F;
	/**
	 * {@code Player.getFlyingSpeed}: in-air acceleration while walking.
	 *
	 * <p>{@code Player} overrides {@code LivingEntity.getFlyingSpeed} with
	 * {@code isSprinting() ? 0.025999999F : 0.02F}, so a sprinting player accelerates 30%
	 * harder in mid-air. Using the walking value for both — which this class did until the
	 * decompiled 26.2 source was checked against it — shortens every sprint jump.
	 */
	public static final float FLYING_SPEED = 0.02F;
	/** {@code Player.getFlyingSpeed} while sprinting; note it is not exactly 0.026. */
	public static final float FLYING_SPEED_SPRINTING = 0.025999999F;
	/** {@code Attributes.SNEAKING_SPEED}. */
	public static final double SNEAKING_SPEED = 0.3;
	/** {@code Attributes.STEP_HEIGHT}. */
	public static final float STEP_HEIGHT = 0.6F;
	/** {@code Attributes.SAFE_FALL_DISTANCE}: fall damage starts beyond this. */
	public static final double SAFE_FALL_DISTANCE = 3.0;
	/** Default {@code sprintWindow}: ticks in which a second forward tap triggers sprint. */
	public static final int SPRINT_WINDOW = 7;

	private static final double DEFAULT_FRICTION = 0.6;

	private final BlockGrid grid;

	/** Scratch space so a tick allocates nothing. */
	private final int[] supportScratch = new int[3];
	private final double[] moveScratch = new double[3];
	private final float[] stepCandidates = new float[16];

	public PlayerSim(BlockGrid grid) {
		this.grid = grid;
	}

	public BlockGrid grid() {
		return grid;
	}

	// ================================================================ one tick

	/** Advances {@code state} by exactly one game tick under {@code input}. */
	public void tick(PlayerState state, SimInput input) {
		state.yaw = input.yaw();
		state.tick++;

		clientBookkeeping(state, input);
		livingAiStep(state, input);

		state.prevForwardImpulse = input.hasForwardImpulse();
		state.prevShift = input.shift();
	}

	/** Runs {@code ticks} ticks of the same input; returns false as soon as the run is doomed. */
	public boolean run(PlayerState state, SimInput input, int ticks) {
		for (int i = 0; i < ticks; i++) {
			tick(state, input);
			if (state.hazard) {
				return false;
			}
		}
		return true;
	}

	// ------------------------------------------------- LocalPlayer.aiStep part

	private void clientBookkeeping(PlayerState s, SimInput in) {
		if (s.sprintTriggerTime > 0) {
			s.sprintTriggerTime--;
		}

		// The real code reads these before input.tick(), so they are one tick stale.
		boolean wasForwardImpulse = s.prevForwardImpulse;
		boolean wasShiftKeyDown = s.prevShift;

		// Both the shift key and the forced-crouch test are read from keyPresses *before*
		// input.tick() installs this tick's keys, so crouching reacts to sneak one tick
		// late. That tick matters: it is the difference between the edge back-off applying
		// on the tick you land and the tick after.
		s.crouching = fits(s, HEIGHT_CROUCHING)
			&& (wasShiftKeyDown || !fits(s, HEIGHT_STANDING));

		if (wasShiftKeyDown || in.backward()) {
			s.sprintTriggerTime = 0;
		}

		if (canStartSprinting(s, in)) {
			if (!wasForwardImpulse) {
				if (s.sprintTriggerTime > 0) {
					s.sprinting = true;
				} else {
					s.sprintTriggerTime = SPRINT_WINDOW;
				}
			}
			if (in.sprint()) {
				s.sprinting = true;
			}
		}

		if (s.sprinting && shouldStopRunSprinting(s, in)) {
			s.sprinting = false;
		}
	}

	private boolean canStartSprinting(PlayerState s, SimInput in) {
		return !s.sprinting && in.hasForwardImpulse() && !s.crouching;
	}

	private boolean shouldStopRunSprinting(PlayerState s, SimInput in) {
		return !in.hasForwardImpulse()
			|| s.horizontalCollision && !s.minorHorizontalCollision;
	}

	// ------------------------------------------------ LivingEntity.aiStep part

	private void livingAiStep(PlayerState s, SimInput in) {
		if (s.noJumpDelay > 0) {
			s.noJumpDelay--;
		}

		// Players get a stricter horizontal cutoff than other entities.
		if (s.vx * s.vx + s.vz * s.vz < 9.0E-6) {
			s.vx = 0.0;
			s.vz = 0.0;
		}
		if (Math.abs(s.vy) < 0.003) {
			s.vy = 0.0;
		}

		applyInput(s, in);

		boolean jumping = in.jump();
		if (jumping) {
			if (s.onGround && s.noJumpDelay == 0) {
				jumpFromGround(s);
				s.noJumpDelay = 10;
			}
		} else {
			s.noJumpDelay = 0;
		}

		travelInAir(s, jumping, in.shift());
	}

	/** {@code LocalPlayer.applyInput} + {@code modifyInput}. */
	private void applyInput(PlayerState s, SimInput in) {
		float leftImpulse = in.leftImpulse();
		float forwardImpulse = in.forwardImpulse();

		// KeyboardInput normalises the raw key impulses first.
		float length = (float) Math.sqrt(leftImpulse * leftImpulse + forwardImpulse * forwardImpulse);
		if (length < 1.0E-5F) {
			s.xxa = 0.0F;
			s.zza = 0.0F;
			return;
		}
		float vecX = leftImpulse / length;
		float vecY = forwardImpulse / length;

		// modifyInput: a flat 0.98, then the sneak multiplier, then square-shaping.
		vecX *= 0.98F;
		vecY *= 0.98F;
		if (s.crouching) {
			vecX *= (float) SNEAKING_SPEED;
			vecY *= (float) SNEAKING_SPEED;
		}

		float modifiedLength = (float) Math.sqrt(vecX * vecX + vecY * vecY);
		if (modifiedLength > 0.0F) {
			float dirX = vecX / modifiedLength;
			float dirY = vecY / modifiedLength;
			// distanceToUnitSquare: scales the unit circle out to the unit square, so that
			// holding two keys is slightly faster than one. Capped at 1.
			float absX = Math.abs(dirX);
			float absY = Math.abs(dirY);
			float tan = absY > absX ? absX / absY : absY / absX;
			float toSquare = SimMath.sqrt(1.0F + SimMath.square(tan));
			float finalLength = Math.min(modifiedLength * toSquare, 1.0F);
			vecX = dirX * finalLength;
			vecY = dirY * finalLength;
		}

		s.xxa = vecX;
		s.zza = vecY;
	}

	/** {@code LivingEntity.jumpFromGround}. */
	private void jumpFromGround(PlayerState s) {
		float jumpPower = JUMP_POWER * blockJumpFactor(s);
		if (jumpPower <= 1.0E-5F) {
			return;
		}

		s.vy = Math.max(jumpPower, s.vy);
		if (s.sprinting) {
			float angle = s.yaw * (float) (Math.PI / 180.0);
			s.vx += -SimMath.sin(angle) * 0.2;
			s.vz += SimMath.cos(angle) * 0.2;
		}
	}

	/** {@code LivingEntity.travelInAir}. */
	private void travelInAir(PlayerState s, boolean jumping, boolean shift) {
		BlockProps below = blockBelowThatAffectsMovement(s);
		float blockFriction = s.onGround ? below.friction() : 1.0F;

		// handleRelativeFrictionAndCalculateMovement
		moveRelative(s, frictionInfluencedSpeed(s, blockFriction));

		BlockProps inBlock = grid.at(SimMath.floor(s.x), SimMath.floor(s.y), SimMath.floor(s.z));
		boolean climbable = inBlock.isClimbable();
		if (climbable) {
			s.fallDistance = 0.0;
			s.vx = SimMath.clamp(s.vx, -0.15, 0.15);
			s.vz = SimMath.clamp(s.vz, -0.15, 0.15);
			s.vy = Math.max(s.vy, -0.15);
			// Holding sneak on a ladder stops the slide entirely, which is how you wait on
			// one. This reads the current tick's key, not the lagged `crouching` flag:
			// isSuppressingSlidingDownLadder() is isShiftKeyDown(), and travel runs after
			// input.tick() has installed this tick's keys.
			if (s.vy < 0.0 && shift && !inBlock.has(BlockProps.FLAG_SCAFFOLDING)) {
				s.vy = 0.0;
			}
		}

		move(s);

		double movementX = s.vx;
		double movementY = s.vy;
		double movementZ = s.vz;

		// LivingEntity.handleRelativeFrictionAndCalculateMovement checks onClimbable
		// again after move: entering grants the boost, leaving does not.
		if ((s.horizontalCollision || jumping)
			&& grid.at(SimMath.floor(s.x), SimMath.floor(s.y), SimMath.floor(s.z)).isClimbable()) {
			movementY = 0.2;
		}

		movementY -= GRAVITY;

		float airDrag = AIR_DRAG_HORIZONTAL;
		float friction = blockFriction * airDrag;
		s.vx = movementX * friction;
		s.vy = movementY * AIR_DRAG_VERTICAL;
		s.vz = movementZ * friction;
	}

	/** {@code LivingEntity.getFrictionInfluencedSpeed}. */
	private float frictionInfluencedSpeed(PlayerState s, float blockFriction) {
		if (!s.onGround) {
			return s.sprinting ? FLYING_SPEED_SPRINTING : FLYING_SPEED;
		}
		float speed = speed(s);
		return blockFriction > 0.6F
			? speed * (0.21600002F / (blockFriction * blockFriction * blockFriction))
			: speed;
	}

	private float speed(PlayerState s) {
		return (float) (BASE_SPEED * (s.sprinting ? SPRINT_MULTIPLIER : 1.0));
	}

	/** {@code Entity.moveRelative} / {@code getInputVector}. */
	private void moveRelative(PlayerState s, float speed) {
		double lengthSq = s.xxa * s.xxa + s.zza * s.zza;
		if (lengthSq < 1.0E-7) {
			return;
		}

		double inX = s.xxa;
		double inZ = s.zza;
		if (lengthSq > 1.0) {
			double length = Math.sqrt(lengthSq);
			inX /= length;
			inZ /= length;
		}
		inX *= speed;
		inZ *= speed;

		float angle = s.yaw * (float) (Math.PI / 180.0);
		float sin = SimMath.sin(angle);
		float cos = SimMath.cos(angle);
		s.vx += inX * cos - inZ * sin;
		s.vz += inZ * cos + inX * sin;
	}

	// --------------------------------------------------------- Entity.move

	/** {@code Entity.move(MoverType.SELF, delta)} for a player. */
	private void move(PlayerState s) {
		double deltaX = s.vx;
		double deltaY = s.vy;
		double deltaZ = s.vz;

		// maybeBackOffFromEdge: the sneak-at-the-edge mechanic.
		if (s.crouching && deltaY <= 0.0 && isAboveGround(s)) {
			double[] backedOff = backOffFromEdge(s, deltaX, deltaZ);
			deltaX = backedOff[0];
			deltaZ = backedOff[1];
		}

		collide(s, deltaX, deltaY, deltaZ);
		double movedX = moveScratch[0];
		double movedY = moveScratch[1];
		double movedZ = moveScratch[2];

		boolean xCollision = !SimMath.equal(deltaX, movedX);
		boolean zCollision = !SimMath.equal(deltaZ, movedZ);
		s.horizontalCollision = xCollision || zCollision;

		boolean movedVertically = Math.abs(deltaY) > 0.0;
		if (movedVertically) {
			s.verticalCollision = deltaY != movedY;
			s.verticalCollisionBelow = s.verticalCollision && deltaY < 0.0;
			s.onGround = s.verticalCollisionBelow;
		}

		s.minorHorizontalCollision = s.horizontalCollision
			&& isHorizontalCollisionMinor(s, movedX, movedZ);

		s.x += movedX;
		s.y += movedY;
		s.z += movedZ;

		updateSupportingBlock(s, movedX, movedZ);

		BlockProps standingOn = checkFallDamage(s, movedY);

		// restituteMovementAfterCollisions
		double restitution = 0.0;
		if (xCollision) {
			s.vx = -s.vx * restitution;
		}
		if (zCollision) {
			s.vz = -s.vz * restitution;
		}
		if (s.verticalCollision && movedVertically) {
			double verticalRestitution = 0.0;
			if (s.verticalCollisionBelow && !(-s.vy < GRAVITY)) {
				verticalRestitution = standingOn.bounciness();
			}
			if (verticalRestitution > 0.0) {
				double portionWithMovement = movedY / s.vy;
				double gravityCompensation = portionWithMovement * GRAVITY;
				// Mth.lerp(portionWithMovement, 1.0, airDrag)
				double effectiveDrag = 1.0 + portionWithMovement * (AIR_DRAG_VERTICAL - 1.0);
				s.vy = (gravityCompensation - s.vy) * effectiveDrag * verticalRestitution;
			} else {
				s.vy = 0.0;
			}
		}

		// The soul sand / honey slowdown is applied to the velocity after moving.
		float speedFactor = blockSpeedFactor(s);
		if (speedFactor != 1.0F) {
			s.vx *= speedFactor;
			s.vz *= speedFactor;
		}

		if (grid.intersectsDangerous(s.box())) {
			s.hazard = true;
		}
	}

	/** {@code Entity.collide}: axis-by-axis sweep plus the step-up retry. */
	private void collide(PlayerState s, double deltaX, double deltaY, double deltaZ) {
		Aabb box = s.box();
		sweep(box, deltaX, deltaY, deltaZ);
		double movedX = moveScratch[0];
		double movedY = moveScratch[1];
		double movedZ = moveScratch[2];

		boolean xCollision = deltaX != movedX;
		boolean yCollision = deltaY != movedY;
		boolean zCollision = deltaZ != movedZ;
		boolean onGroundAfterCollision = yCollision && deltaY < 0.0;

		if ((onGroundAfterCollision || s.onGround) && (xCollision || zCollision)) {
			Aabb groundedBox = onGroundAfterCollision ? box.move(0.0, movedY, 0.0) : box;
			int candidateCount = collectStepUpHeights(groundedBox, deltaX, deltaZ, (float) movedY);
			double bestHorizontalSq = movedX * movedX + movedZ * movedZ;

			for (int i = 0; i < candidateCount; i++) {
				float candidate = stepCandidates[i];
				sweepFrom(groundedBox, deltaX, candidate, deltaZ);
				double stepX = moveScratch[0];
				double stepY = moveScratch[1];
				double stepZ = moveScratch[2];
				if (stepX * stepX + stepZ * stepZ > bestHorizontalSq) {
					double distanceToGround = box.minY() - groundedBox.minY();
					moveScratch[0] = stepX;
					moveScratch[1] = stepY - distanceToGround;
					moveScratch[2] = stepZ;
					return;
				}
			}
		}

		moveScratch[0] = movedX;
		moveScratch[1] = movedY;
		moveScratch[2] = movedZ;
	}

	private void sweep(Aabb box, double deltaX, double deltaY, double deltaZ) {
		sweepFrom(box, deltaX, deltaY, deltaZ);
	}

	/** {@code collideWithShapes}: y first, then x and z ordered by magnitude. */
	private void sweepFrom(Aabb box, double deltaX, double deltaY, double deltaZ) {
		double resolvedX = 0.0;
		double resolvedY = 0.0;
		double resolvedZ = 0.0;

		if (deltaY != 0.0) {
			resolvedY = grid.collide(1, box, deltaY);
		}

		boolean zFirst = Math.abs(deltaX) < Math.abs(deltaZ);
		if (zFirst) {
			if (deltaZ != 0.0) {
				resolvedZ = grid.collide(2, box.move(resolvedX, resolvedY, resolvedZ), deltaZ);
			}
			if (deltaX != 0.0) {
				resolvedX = grid.collide(0, box.move(resolvedX, resolvedY, resolvedZ), deltaX);
			}
		} else {
			if (deltaX != 0.0) {
				resolvedX = grid.collide(0, box.move(resolvedX, resolvedY, resolvedZ), deltaX);
			}
			if (deltaZ != 0.0) {
				resolvedZ = grid.collide(2, box.move(resolvedX, resolvedY, resolvedZ), deltaZ);
			}
		}

		moveScratch[0] = resolvedX;
		moveScratch[1] = resolvedY;
		moveScratch[2] = resolvedZ;
	}

	/** {@code collectCandidateStepUpHeights}, sorted ascending. */
	private int collectStepUpHeights(Aabb groundedBox, double deltaX, double deltaZ, float heightToSkip) {
		Aabb region = groundedBox.expandTowards(deltaX, STEP_HEIGHT, deltaZ);
		int count = 0;

		int x0 = SimMath.floor(region.minX());
		int x1 = SimMath.floor(region.maxX());
		// Walls and fences can stick out of a block below the feet. Their top
		// is still a step-up candidate, just as it is in the collision sweep.
		int y0 = SimMath.floor(region.minY()) - 1;
		int y1 = SimMath.floor(region.maxY());
		int z0 = SimMath.floor(region.minZ());
		int z1 = SimMath.floor(region.maxZ());

		for (int y = y0; y <= y1 && count < stepCandidates.length; y++) {
			for (int z = z0; z <= z1 && count < stepCandidates.length; z++) {
				for (int x = x0; x <= x1 && count < stepCandidates.length; x++) {
					BlockProps props = grid.at(x, y, z);
					if (!props.hasCollision()) {
						continue;
					}
					for (Aabb local : props.collision()) {
						Aabb world = local.move(x, y, z);
						if (!world.intersects(region)) {
							continue;
						}
						for (int edge = 0; edge < 2; edge++) {
							float relative = (float) ((edge == 0 ? world.minY() : world.maxY()) - groundedBox.minY());
							if (relative < 0.0F || relative == heightToSkip || relative > STEP_HEIGHT) {
								continue;
							}
							boolean duplicate = false;
							for (int i = 0; i < count; i++) {
								if (stepCandidates[i] == relative) {
									duplicate = true;
									break;
								}
							}
							if (!duplicate && count < stepCandidates.length) {
								stepCandidates[count++] = relative;
							}
						}
					}
				}
			}
		}

		// Insertion sort: there are at most a handful of candidates.
		for (int i = 1; i < count; i++) {
			float value = stepCandidates[i];
			int j = i - 1;
			while (j >= 0 && stepCandidates[j] > value) {
				stepCandidates[j + 1] = stepCandidates[j];
				j--;
			}
			stepCandidates[j + 1] = value;
		}
		return count;
	}

	/** {@code LocalPlayer.isHorizontalCollisionMinor}: did we barely scrape the wall? */
	private boolean isHorizontalCollisionMinor(PlayerState s, double movedX, double movedZ) {
		float angle = s.yaw * (float) (Math.PI / 180.0);
		double sin = SimMath.sin(angle);
		double cos = SimMath.cos(angle);
		double globalX = s.xxa * cos - s.zza * sin;
		double globalZ = s.zza * cos + s.xxa * sin;
		double desiredSq = globalX * globalX + globalZ * globalZ;
		double movedSq = movedX * movedX + movedZ * movedZ;
		if (desiredSq < 1.0E-5 || movedSq < 1.0E-5) {
			return false;
		}
		double dot = globalX * movedX + globalZ * movedZ;
		double between = Math.acos(dot / Math.sqrt(desiredSq * movedSq));
		return between < 0.13962634F;
	}

	// --------------------------------------------------------- sneak at edges

	/** {@code Player.isAboveGround}. */
	private boolean isAboveGround(PlayerState s) {
		return s.onGround
			|| s.fallDistance < STEP_HEIGHT && !canFallAtLeast(s, 0.0, 0.0, STEP_HEIGHT - s.fallDistance);
	}

	/** {@code Player.canFallAtLeast}. */
	private boolean canFallAtLeast(PlayerState s, double deltaX, double deltaZ, double minHeight) {
		Aabb box = s.box();
		Aabb probe = new Aabb(
			box.minX() + Aabb.EPSILON + deltaX,
			box.minY() - minHeight - Aabb.EPSILON,
			box.minZ() + Aabb.EPSILON + deltaZ,
			box.maxX() - Aabb.EPSILON + deltaX,
			box.minY(),
			box.maxZ() - Aabb.EPSILON + deltaZ
		);
		return !grid.intersectsSolid(probe);
	}

	/** {@code Player.maybeBackOffFromEdge}, which is what makes sneaking safe on ledges. */
	private double[] backOffFromEdge(PlayerState s, double deltaX, double deltaZ) {
		double maxDownStep = STEP_HEIGHT;
		double stepX = Math.signum(deltaX) * 0.05;
		double stepZ = Math.signum(deltaZ) * 0.05;

		while (deltaX != 0.0 && canFallAtLeast(s, deltaX, 0.0, maxDownStep)) {
			if (Math.abs(deltaX) <= 0.05) {
				deltaX = 0.0;
				break;
			}
			deltaX -= stepX;
		}

		while (deltaZ != 0.0 && canFallAtLeast(s, 0.0, deltaZ, maxDownStep)) {
			if (Math.abs(deltaZ) <= 0.05) {
				deltaZ = 0.0;
				break;
			}
			deltaZ -= stepZ;
		}

		while (deltaX != 0.0 && deltaZ != 0.0 && canFallAtLeast(s, deltaX, deltaZ, maxDownStep)) {
			if (Math.abs(deltaX) <= 0.05) {
				deltaX = 0.0;
			} else {
				deltaX -= stepX;
			}
			if (Math.abs(deltaZ) <= 0.05) {
				deltaZ = 0.0;
			} else {
				deltaZ -= stepZ;
			}
		}

		return new double[] { deltaX, deltaZ };
	}

	// ------------------------------------------------------- blocks underfoot

	/** {@code Entity.checkSupportingBlock} / {@code Level.findSupportingBlock}. */
	private void updateSupportingBlock(PlayerState s, double movedX, double movedZ) {
		if (!s.onGround) {
			s.hasSupportingBlock = false;
			return;
		}

		Aabb box = s.box();
		Aabb probe = new Aabb(box.minX(), box.minY() - 1.0E-6, box.minZ(), box.maxX(), box.minY(), box.maxZ());
		if (findSupportingBlock(s, probe)) {
			return;
		}
		// Retry from where we came from, as the real code does on a collision.
		if (findSupportingBlock(s, probe.move(-movedX, 0.0, -movedZ))) {
			return;
		}
		s.hasSupportingBlock = false;
	}

	private boolean findSupportingBlock(PlayerState s, Aabb probe) {
		int x0 = SimMath.floor(probe.minX());
		int x1 = SimMath.floor(probe.maxX());
		int y0 = SimMath.floor(probe.minY());
		int y1 = SimMath.floor(probe.maxY());
		int z0 = SimMath.floor(probe.minZ());
		int z1 = SimMath.floor(probe.maxZ());

		boolean found = false;
		double bestDistance = Double.MAX_VALUE;

		for (int y = y0; y <= y1; y++) {
			for (int z = z0; z <= z1; z++) {
				for (int x = x0; x <= x1; x++) {
					BlockProps props = grid.at(x, y, z);
					if (!props.hasCollision()) {
						continue;
					}
					boolean collides = false;
					for (Aabb local : props.collision()) {
						if (probe.intersects(local.move(x, y, z))) {
							collides = true;
							break;
						}
					}
					if (!collides) {
						continue;
					}

					double dx = x + 0.5 - s.x;
					double dy = y + 0.5 - s.y;
					double dz = z + 0.5 - s.z;
					double distance = dx * dx + dy * dy + dz * dz;
					if (distance < bestDistance) {
						bestDistance = distance;
						supportScratch[0] = x;
						supportScratch[1] = y;
						supportScratch[2] = z;
						found = true;
					}
				}
			}
		}

		if (found) {
			s.hasSupportingBlock = true;
			s.supportX = supportScratch[0];
			s.supportY = supportScratch[1];
			s.supportZ = supportScratch[2];
		}
		return found;
	}

	/** {@code Entity.getBlockPosBelowThatAffectsMyMovement} = {@code getOnPos(0.500001f)}. */
	private BlockProps blockBelowThatAffectsMovement(PlayerState s) {
		int y = SimMath.floor(s.y - 0.500001);
		if (s.hasSupportingBlock) {
			return grid.at(s.supportX, y, s.supportZ);
		}
		return grid.at(SimMath.floor(s.x), y, SimMath.floor(s.z));
	}

	/** {@code Entity.getBlockJumpFactor}: the block we are inside wins, else the one below. */
	private float blockJumpFactor(PlayerState s) {
		float here = grid.at(SimMath.floor(s.x), SimMath.floor(s.y), SimMath.floor(s.z)).jumpFactor();
		return here == 1.0F ? blockBelowThatAffectsMovement(s).jumpFactor() : here;
	}

	/** {@code Entity.getBlockSpeedFactor}. */
	private float blockSpeedFactor(PlayerState s) {
		BlockProps here = grid.at(SimMath.floor(s.x), SimMath.floor(s.y), SimMath.floor(s.z));
		float factor = here.speedFactor();
		if (here.has(BlockProps.FLAG_WATER)) {
			return factor;
		}
		return factor == 1.0F ? blockBelowThatAffectsMovement(s).speedFactor() : factor;
	}

	// ------------------------------------------------------------ fall damage

	/**
	 * {@code Entity.checkFallDamage} plus {@code LivingEntity.calculateFallDamage}.
	 *
	 * @return the block landed on, needed for the bounce calculation
	 */
	private BlockProps checkFallDamage(PlayerState s, double movedY) {
		BlockProps landedOn = blockBelowThatAffectsMovement(s);

		if (movedY < 0.0) {
			s.fallDistance -= movedY;
		}

		if (s.onGround) {
			if (s.fallDistance > 0.0) {
				if (landedOn.has(BlockProps.FLAG_BOUNCY) || landedOn.has(BlockProps.FLAG_FALL_RESET)) {
					s.fallDistance = 0.0;
				} else {
					double power = s.fallDistance + 1.0E-6 - SAFE_FALL_DISTANCE;
					if (power > 0.0) {
						s.damage += Math.floor(power);
					}
				}
			}
			s.fallDistance = 0.0;
		}

		return landedOn;
	}

	// ------------------------------------------------------------------ shape

	/** Whether the player's box at the given height is free of blocks. */
	public boolean fits(PlayerState s, double height) {
		return !grid.intersectsSolid(Aabb.ofPlayer(s.x, s.y, s.z, WIDTH, height));
	}

	/** Whether the player would be standing somewhere legal at all. */
	public boolean isValid(PlayerState s) {
		return !s.hazard && !grid.intersectsSolid(s.box());
	}
}
