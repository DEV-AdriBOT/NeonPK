package neon.dev.neonpk.core.lib;

import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;

/**
 * A fingerprint of the blocks around a move, so a recording is only replayed on terrain that
 * looks the same.
 *
 * <p>Storing the inputs alone would be wrong: the same keys from the same velocity land
 * somewhere else entirely if there is a wall in the way or the landing block is a slab rather
 * than a full cube. What matters for the physics is which cells have collision and roughly how
 * tall they are, not which block it is — a jump onto smooth quartz behaves exactly like a jump
 * onto stone. So the fingerprint records a coarse surface height per column, not block names.
 *
 * <p>The region is expressed in launch-relative, bearing-rotated coordinates, which is what
 * makes a manoeuvre reusable in any direction.
 *
 * @param radius     columns sampled either side of the launch-to-landing line
 * @param forward    columns sampled along it, starting one behind the launch
 * @param heights    per-column surface height relative to the launch feet, quantised to
 *                   eighths of a block; {@link #NO_SURFACE} where there is nothing
 * @param headroom   per-column free height above that surface, in quantised eighths
 */
public record Geometry(int radius, int forward, byte[] heights, byte[] headroom) {

	/** A column with no collision box anywhere in the sampled vertical range. */
	public static final byte NO_SURFACE = Byte.MIN_VALUE;

	/**
	 * The sampling window used everywhere, chosen to cover the longest jump the physics
	 * allows plus the run-up: a sprint jump reaches 3.63 blocks, so six columns forward
	 * spans launch, flight and landing, and two either side catches walls that matter.
	 */
	public static final int DEFAULT_RADIUS = 2;
	public static final int DEFAULT_FORWARD = 7;

	/** How far below and above the launch the sampler looks, in blocks. */
	private static final int SCAN_DOWN = 6;
	private static final int SCAN_UP = 4;
	/** Headroom beyond this is "plenty" and not worth distinguishing. */
	private static final int HEADROOM_CAP = 24;

	/**
	 * Samples the grid around a move.
	 *
	 * @param bearingDegrees direction from launch to landing, Minecraft yaw convention
	 */
	public static Geometry sample(BlockGrid grid, double launchX, double launchY, double launchZ,
	                              double bearingDegrees, int radius, int forward) {
		int width = radius * 2 + 1;
		byte[] heights = new byte[width * forward];
		byte[] headroom = new byte[width * forward];

		// Minecraft yaw: 0 faces +Z, and +X is to the right of that.
		double radians = Math.toRadians(bearingDegrees);
		double aheadX = -Math.sin(radians);
		double aheadZ = Math.cos(radians);
		double rightX = aheadZ;
		double rightZ = -aheadX;

		for (int f = 0; f < forward; f++) {
			for (int r = -radius; r <= radius; r++) {
				// One column behind the launch, so a run-up that needs a wall behind it is
				// not confused with one that is open.
				double along = f - 1;
				double sampleX = launchX + aheadX * along + rightX * r;
				double sampleZ = launchZ + aheadZ * along + rightZ * r;
				int blockX = (int) Math.floor(sampleX);
				int blockZ = (int) Math.floor(sampleZ);

				int index = f * width + (r + radius);
				fillColumn(grid, blockX, blockZ, launchY, heights, headroom, index);
			}
		}

		return new Geometry(radius, forward, heights, headroom);
	}

	/** Finds the highest surface in the column and how much room is above it. */
	private static void fillColumn(BlockGrid grid, int blockX, int blockZ, double launchY,
	                               byte[] heights, byte[] headroom, int index) {
		int baseY = (int) Math.floor(launchY);
		double bestSurface = Double.NEGATIVE_INFINITY;

		for (int y = baseY + SCAN_UP; y >= baseY - SCAN_DOWN; y--) {
			BlockProps props = grid.at(blockX, y, blockZ);
			if (!props.hasCollision()) {
				continue;
			}
			double top = Double.NEGATIVE_INFINITY;
			for (var box : props.collision()) {
				top = Math.max(top, y + box.maxY());
			}
			// Scanning downwards, the first hit is the highest surface.
			if (top > bestSurface) {
				bestSurface = top;
				break;
			}
		}

		if (bestSurface == Double.NEGATIVE_INFINITY) {
			heights[index] = NO_SURFACE;
			headroom[index] = HEADROOM_CAP;
			return;
		}

		heights[index] = quantise(bestSurface - launchY);

		// How far up from that surface is clear, which is what decides whether a jump from
		// this column bonks its head.
		int free = 0;
		int startY = (int) Math.floor(bestSurface + 1.0E-6);
		for (int y = startY + 1; y <= startY + 4; y++) {
			if (grid.at(blockX, y, blockZ).hasCollision()) {
				break;
			}
			free += 8;
		}
		headroom[index] = (byte) Math.min(free, HEADROOM_CAP);
	}

	/** Eighths of a block, clamped into a byte. */
	private static byte quantise(double blocks) {
		long eighths = Math.round(blocks * 8.0);
		if (eighths <= NO_SURFACE + 1) {
			return (byte) (NO_SURFACE + 1);
		}
		return (byte) Math.min(eighths, Byte.MAX_VALUE);
	}

	/** Whether two fingerprints describe the same terrain. */
	public boolean sameAs(Geometry other) {
		if (other == null || radius != other.radius || forward != other.forward) {
			return false;
		}
		return java.util.Arrays.equals(heights, other.heights)
			&& java.util.Arrays.equals(headroom, other.headroom);
	}

	public int columns() {
		return heights.length;
	}

	/** A cheap hash for bucketing the library, so matching is not a linear scan. */
	public int fingerprint() {
		return 31 * java.util.Arrays.hashCode(heights) + java.util.Arrays.hashCode(headroom);
	}
}
