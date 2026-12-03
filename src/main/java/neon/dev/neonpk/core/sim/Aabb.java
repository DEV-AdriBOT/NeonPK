package neon.dev.neonpk.core.sim;

/** An immutable axis-aligned box, mirroring {@code net.minecraft.world.phys.AABB}. */
public record Aabb(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {

	/** The inset Minecraft's collision code applies on the axes perpendicular to the movement. */
	public static final double EPSILON = 1.0E-7;

	public static Aabb ofBlock() {
		return new Aabb(0, 0, 0, 1, 1, 1);
	}

	/** The player's bounding box: centred on x/z, rising from the feet at {@code y}. */
	public static Aabb ofPlayer(double x, double y, double z, double width, double height) {
		double half = width / 2.0;
		return new Aabb(x - half, y, z - half, x + half, y + height, z + half);
	}

	public Aabb move(double dx, double dy, double dz) {
		return new Aabb(minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz);
	}

	public Aabb expandTowards(double dx, double dy, double dz) {
		double x0 = dx < 0.0 ? minX + dx : minX;
		double y0 = dy < 0.0 ? minY + dy : minY;
		double z0 = dz < 0.0 ? minZ + dz : minZ;
		double x1 = dx > 0.0 ? maxX + dx : maxX;
		double y1 = dy > 0.0 ? maxY + dy : maxY;
		double z1 = dz > 0.0 ? maxZ + dz : maxZ;
		return new Aabb(x0, y0, z0, x1, y1, z1);
	}

	public Aabb inflate(double x, double y, double z) {
		return new Aabb(minX - x, minY - y, minZ - z, maxX + x, maxY + y, maxZ + z);
	}

	public boolean intersects(Aabb other) {
		return minX < other.maxX && maxX > other.minX
			&& minY < other.maxY && maxY > other.minY
			&& minZ < other.maxZ && maxZ > other.minZ;
	}

	public double min(int axis) {
		return axis == 0 ? minX : axis == 1 ? minY : minZ;
	}

	public double max(int axis) {
		return axis == 0 ? maxX : axis == 1 ? maxY : maxZ;
	}

	public double centerX() {
		return (minX + maxX) / 2.0;
	}

	public double centerZ() {
		return (minZ + maxZ) / 2.0;
	}
}
