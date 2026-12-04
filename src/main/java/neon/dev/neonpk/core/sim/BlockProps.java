package neon.dev.neonpk.core.sim;

/**
 * Everything the physics needs to know about one kind of block, flattened out of a
 * {@code BlockState} at capture time so the simulator never touches Minecraft.
 *
 * <p>Collision boxes are in block-local coordinates (0..1), exactly as
 * {@code BlockState.getCollisionShape(...).toAabbs()} reports them.
 */
public record BlockProps(
	Aabb[] collision,
	float friction,
	float speedFactor,
	float jumpFactor,
	float bounciness,
	int flags,
	String name
) {

	public static final int FLAG_CLIMBABLE = 1;
	public static final int FLAG_WATER = 1 << 1;
	public static final int FLAG_LAVA = 1 << 2;
	/** Hurts on contact: lava, fire, magma, cactus, sweet berries, powder snow... */
	public static final int FLAG_DANGEROUS = 1 << 3;
	/** In the {@code FALLDAMAGE_RESETTING} tag (ladders, vines, scaffolding, cobweb...). */
	public static final int FLAG_FALL_RESET = 1 << 4;
	/** Cobweb and friends: multiplies movement by a tiny stuck-speed factor. */
	public static final int FLAG_STICKY_WEB = 1 << 5;
	/** A single full 1x1x1 collision box — the overwhelmingly common case, worth a fast path. */
	public static final int FLAG_FULL_CUBE = 1 << 6;
	/** Nothing to collide with at all. */
	public static final int FLAG_NO_COLLISION = 1 << 7;
	/** Slime: cancels fall damage and bounces. */
	public static final int FLAG_BOUNCY = 1 << 8;
	/**
	 * Scaffolding, which is the one climbable a sneaking player still slides down.
	 * {@code LivingEntity.handleOnClimbable} special-cases it by block, so the capture has
	 * to carry that fact across the boundary.
	 */
	public static final int FLAG_SCAFFOLDING = 1 << 9;

	private static final Aabb[] NO_BOXES = new Aabb[0];
	private static final Aabb[] FULL_CUBE = { Aabb.ofBlock() };

	public static final BlockProps AIR = new BlockProps(
		NO_BOXES, 0.6F, 1.0F, 1.0F, 0.0F, FLAG_NO_COLLISION, "air"
	);

	public static final BlockProps STONE = new BlockProps(
		FULL_CUBE, 0.6F, 1.0F, 1.0F, 0.0F, FLAG_FULL_CUBE, "stone"
	);

	public boolean has(int flag) {
		return (flags & flag) != 0;
	}

	public boolean isFullCube() {
		return (flags & FLAG_FULL_CUBE) != 0;
	}

	public boolean hasCollision() {
		return (flags & FLAG_NO_COLLISION) == 0;
	}

	public boolean isDangerous() {
		return (flags & FLAG_DANGEROUS) != 0;
	}

	public boolean isClimbable() {
		return (flags & FLAG_CLIMBABLE) != 0;
	}

	public boolean isLiquid() {
		return (flags & (FLAG_WATER | FLAG_LAVA)) != 0;
	}
}
