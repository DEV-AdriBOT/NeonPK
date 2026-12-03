package neon.dev.neonpk.core.route;

/** A plain double vector, so nothing in {@code core} needs Minecraft's {@code Vec3}. */
public record Vec3d(double x, double y, double z) {

	public static Vec3d of(double x, double y, double z) {
		return new Vec3d(x, y, z);
	}

	/** The centre of the top face of a block, which is where the bot wants to stand. */
	public static Vec3d standingOn(int blockX, int blockY, int blockZ) {
		return new Vec3d(blockX + 0.5, blockY + 1.0, blockZ + 0.5);
	}

	public double distanceTo(Vec3d other) {
		return Math.sqrt(distanceSqTo(other));
	}

	public double distanceSqTo(Vec3d other) {
		double dx = x - other.x;
		double dy = y - other.y;
		double dz = z - other.z;
		return dx * dx + dy * dy + dz * dz;
	}

	public double horizontalDistanceTo(Vec3d other) {
		double dx = x - other.x;
		double dz = z - other.z;
		return Math.sqrt(dx * dx + dz * dz);
	}

	public int blockX() {
		return (int) Math.floor(x);
	}

	public int blockY() {
		return (int) Math.floor(y);
	}

	public int blockZ() {
		return (int) Math.floor(z);
	}

	/** The yaw that faces from this point toward {@code target}, in Minecraft's convention. */
	public float yawTo(Vec3d target) {
		double dx = target.x - x;
		double dz = target.z - z;
		return (float) (Math.toDegrees(Math.atan2(-dx, dz)));
	}

	@Override
	public String toString() {
		return String.format("%.2f, %.2f, %.2f", x, y, z);
	}
}
