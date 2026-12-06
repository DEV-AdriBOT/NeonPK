package neon.dev.neonpk.core.route;

/**
 * One point the bot has to reach, created by clicking a block in freecam.
 *
 * @param surfaceY  the height the player's feet end up at when standing on the block. This
 *                  is not always {@code blockY + 1}: a slab, a path block or a layer of snow
 *                  has its surface lower, and assuming otherwise makes the checkpoint
 *                  quietly impossible to reach.
 * @param tolerance how close the player's centre has to get horizontally, in blocks
 * @param mustLand  whether the bot must land on the surface, or enter the marked climbable cell
 */
public record Checkpoint(
	int blockX,
	int blockY,
	int blockZ,
	double surfaceY,
	double tolerance,
	boolean mustLand
) {

	public static final double DEFAULT_TOLERANCE = 0.6;
	/** How far the feet may be from the surface and still count as standing on it. */
	private static final double VERTICAL_TOLERANCE = 0.251;

	/** A checkpoint on a full block, whose surface is its top face. */
	public static Checkpoint of(int x, int y, int z) {
		return new Checkpoint(x, y, z, y + 1.0, DEFAULT_TOLERANCE, true);
	}

	/** A checkpoint on a block whose collision shape does not reach the top of the block. */
	public static Checkpoint onSurface(int x, int y, int z, double surfaceY) {
		return new Checkpoint(x, y, z, surfaceY, DEFAULT_TOLERANCE, true);
	}

	public static Checkpoint onClimbable(int x, int y, int z) {
		return new Checkpoint(x, y, z, y + 0.5, DEFAULT_TOLERANCE, false);
	}

	/** Where the player stands when they have reached this checkpoint. */
	public Vec3d target() {
		return new Vec3d(blockX + 0.5, surfaceY, blockZ + 0.5);
	}

	public Checkpoint withTolerance(double tolerance) {
		return new Checkpoint(blockX, blockY, blockZ, surfaceY, tolerance, mustLand);
	}

	public Checkpoint withMustLand(boolean mustLand) {
		return new Checkpoint(blockX, blockY, blockZ, surfaceY, tolerance, mustLand);
	}

	/** Whether a player standing at the given position counts as having reached this. */
	public boolean isReachedBy(double x, double y, double z, boolean onGround) {
		if (mustLand
			? !onGround || Math.abs(y - surfaceY) > VERTICAL_TOLERANCE
				|| Math.floor(x) != blockX || Math.floor(z) != blockZ
			: Math.floor(x) != blockX || Math.floor(y) != blockY || Math.floor(z) != blockZ) {
			// A landing only counts on the marked block itself. A tolerance sphere
			// that reaches past its edge turns a brush against the corner into a
			// checkpoint, and a plan built on that arrival slides off the block.
			return false;
		}
		double dx = x - (blockX + 0.5);
		double dz = z - (blockZ + 0.5);
		return dx * dx + dz * dz <= tolerance * tolerance;
	}

	@Override
	public String toString() {
		return blockX + " " + blockY + " " + blockZ;
	}
}
