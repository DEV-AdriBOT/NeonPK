package neon.dev.neonpk.core.sim;

/**
 * Every piece of player state the movement code reads or writes.
 *
 * <p>Mutable and allocation-free on purpose: the search runs millions of ticks and copies
 * states constantly, so this is a plain struct rather than a record.
 */
public final class PlayerState {

	public double x;
	public double y;
	public double z;

	public double vx;
	public double vy;
	public double vz;

	public float yaw;

	/** Strafe and forward impulse after input modification; kept because collision code reads them. */
	public float xxa;
	public float zza;

	public boolean onGround;
	public boolean sprinting;
	public boolean crouching;

	public boolean horizontalCollision;
	public boolean verticalCollision;
	public boolean verticalCollisionBelow;
	public boolean minorHorizontalCollision;

	/** Set when standing on a block, so friction comes from the block actually supporting us. */
	public boolean hasSupportingBlock;
	public int supportX;
	public int supportY;
	public int supportZ;

	public double fallDistance;
	public int noJumpDelay;
	public int sprintTriggerTime;

	/** Previous tick's input, which the sprint logic genuinely reads one tick late. */
	public boolean prevForwardImpulse;
	public boolean prevShift;

	public int tick;

	/** Accumulated fall damage in half-hearts; the planner treats this as a cost or a veto. */
	public double damage;
	/** Set when the player walked into lava, fire, a cactus — an unrecoverable failure. */
	public boolean hazard;

	public PlayerState() {
	}

	public static PlayerState at(double x, double y, double z, float yaw) {
		PlayerState state = new PlayerState();
		state.x = x;
		state.y = y;
		state.z = z;
		state.yaw = yaw;
		state.onGround = true;
		return state;
	}

	public PlayerState copy() {
		PlayerState copy = new PlayerState();
		copy.copyFrom(this);
		return copy;
	}

	public void copyFrom(PlayerState other) {
		x = other.x;
		y = other.y;
		z = other.z;
		vx = other.vx;
		vy = other.vy;
		vz = other.vz;
		yaw = other.yaw;
		xxa = other.xxa;
		zza = other.zza;
		onGround = other.onGround;
		sprinting = other.sprinting;
		crouching = other.crouching;
		horizontalCollision = other.horizontalCollision;
		verticalCollision = other.verticalCollision;
		verticalCollisionBelow = other.verticalCollisionBelow;
		minorHorizontalCollision = other.minorHorizontalCollision;
		hasSupportingBlock = other.hasSupportingBlock;
		supportX = other.supportX;
		supportY = other.supportY;
		supportZ = other.supportZ;
		fallDistance = other.fallDistance;
		noJumpDelay = other.noJumpDelay;
		sprintTriggerTime = other.sprintTriggerTime;
		prevForwardImpulse = other.prevForwardImpulse;
		prevShift = other.prevShift;
		tick = other.tick;
		damage = other.damage;
		hazard = other.hazard;
	}

	public double height() {
		return crouching ? PlayerSim.HEIGHT_CROUCHING : PlayerSim.HEIGHT_STANDING;
	}

	public Aabb box() {
		return Aabb.ofPlayer(x, y, z, PlayerSim.WIDTH, height());
	}

	public double horizontalSpeed() {
		return Math.sqrt(vx * vx + vz * vz);
	}

	public double distanceSqTo(double tx, double ty, double tz) {
		double dx = x - tx;
		double dy = y - ty;
		double dz = z - tz;
		return dx * dx + dy * dy + dz * dz;
	}

	@Override
	public String toString() {
		return String.format(
			"PlayerState[%.3f %.3f %.3f v=%.4f %.4f %.4f yaw=%.1f ground=%s sprint=%s fall=%.2f]",
			x, y, z, vx, vy, vz, yaw, onGround, sprinting, fallDistance
		);
	}
}
