package neon.dev.neonpk.core.sim;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A frozen cuboid of the world: the only thing the simulator knows about geometry.
 *
 * <p>Blocks are stored as indices into a small palette, so a 256x128x256 region costs
 * ~16 MB and every lookup is one array read. Positions are absolute world coordinates;
 * anything outside the captured region reads as {@link #outside}.
 */
public final class BlockGrid {

	private final int minX;
	private final int minY;
	private final int minZ;
	private final int sizeX;
	private final int sizeY;
	private final int sizeZ;
	private final short[] cells;
	private final BlockProps[] palette;
	private final BlockProps outside;
	/** Lowest y anywhere in the region with a collision box; drives {@link #nothingBelow}. */
	private final int lowestSolidOverall;

	private BlockGrid(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ,
	                  short[] cells, BlockProps[] palette, BlockProps outside) {
		this.minX = minX;
		this.minY = minY;
		this.minZ = minZ;
		this.sizeX = sizeX;
		this.sizeY = sizeY;
		this.sizeZ = sizeZ;
		this.cells = cells;
		this.palette = palette;
		this.outside = outside;

		int lowest = Integer.MIN_VALUE;
		scan:
		for (int ly = 0; ly < sizeY; ly++) {
			for (int lz = 0; lz < sizeZ; lz++) {
				for (int lx = 0; lx < sizeX; lx++) {
					if (palette[cells[(ly * sizeZ + lz) * sizeX + lx] & 0xFFFF].hasCollision()) {
						lowest = minY + ly;
						break scan;
					}
				}
			}
		}
		this.lowestSolidOverall = lowest;
	}

	public static Builder builder(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) {
		return new Builder(minX, minY, minZ, sizeX, sizeY, sizeZ);
	}

	public int minX() {
		return minX;
	}

	public int minY() {
		return minY;
	}

	public int minZ() {
		return minZ;
	}

	public int maxX() {
		return minX + sizeX - 1;
	}

	public int maxY() {
		return minY + sizeY - 1;
	}

	public int maxZ() {
		return minZ + sizeZ - 1;
	}

	public int sizeX() {
		return sizeX;
	}

	public int sizeY() {
		return sizeY;
	}

	public int sizeZ() {
		return sizeZ;
	}

	/** What the simulator assumes about blocks beyond the captured region. */
	public BlockProps outside() {
		return outside;
	}

	public boolean contains(int x, int y, int z) {
		int lx = x - minX;
		int ly = y - minY;
		int lz = z - minZ;
		return lx >= 0 && ly >= 0 && lz >= 0 && lx < sizeX && ly < sizeY && lz < sizeZ;
	}

	public BlockProps at(int x, int y, int z) {
		int lx = x - minX;
		int ly = y - minY;
		int lz = z - minZ;
		if (lx < 0 || ly < 0 || lz < 0 || lx >= sizeX || ly >= sizeY || lz >= sizeZ) {
			return outside;
		}
		return palette[cells[(ly * sizeZ + lz) * sizeX + lx] & 0xFFFF];
	}

	public BlockProps[] palette() {
		return palette;
	}

	// ---------------------------------------------------------------- collision

	/**
	 * How far the box may actually move along {@code axis}, mirroring
	 * {@code Shapes.collide}: perpendicular axes are tested with a 1e-7 inset so that boxes
	 * merely touching face-to-face do not block each other.
	 *
	 * @param axis 0 = x, 1 = y, 2 = z
	 */
	public double collide(int axis, Aabb box, double distance) {
		if (Math.abs(distance) < Aabb.EPSILON) {
			return 0.0;
		}

		Aabb swept = box.expandTowards(axis == 0 ? distance : 0.0,
			axis == 1 ? distance : 0.0,
			axis == 2 ? distance : 0.0);

		int x0 = SimMath.floor(swept.minX()) - 1;
		int x1 = SimMath.floor(swept.maxX()) + 1;
		int y0 = SimMath.floor(swept.minY()) - 1;
		int y1 = SimMath.floor(swept.maxY()) + 1;
		int z0 = SimMath.floor(swept.minZ()) - 1;
		int z1 = SimMath.floor(swept.maxZ()) + 1;

		int axisA = axis == 0 ? 1 : 0;
		int axisB = axis == 2 ? 1 : 2;
		double boxMinA = box.min(axisA) + Aabb.EPSILON;
		double boxMaxA = box.max(axisA) - Aabb.EPSILON;
		double boxMinB = box.min(axisB) + Aabb.EPSILON;
		double boxMaxB = box.max(axisB) - Aabb.EPSILON;
		double boxMin = box.min(axis);
		double boxMax = box.max(axis);

		for (int y = y0; y <= y1; y++) {
			for (int z = z0; z <= z1; z++) {
				for (int x = x0; x <= x1; x++) {
					BlockProps props = at(x, y, z);
					if (!props.hasCollision()) {
						continue;
					}

					Aabb[] boxes = props.collision();
					for (Aabb local : boxes) {
						double colMinA, colMaxA, colMinB, colMaxB, colMin, colMax;
						if (axis == 0) {
							colMin = local.minX() + x;
							colMax = local.maxX() + x;
							colMinA = local.minY() + y;
							colMaxA = local.maxY() + y;
							colMinB = local.minZ() + z;
							colMaxB = local.maxZ() + z;
						} else if (axis == 1) {
							colMin = local.minY() + y;
							colMax = local.maxY() + y;
							colMinA = local.minX() + x;
							colMaxA = local.maxX() + x;
							colMinB = local.minZ() + z;
							colMaxB = local.maxZ() + z;
						} else {
							colMin = local.minZ() + z;
							colMax = local.maxZ() + z;
							colMinA = local.minX() + x;
							colMaxA = local.maxX() + x;
							colMinB = local.minY() + y;
							colMaxB = local.maxY() + y;
						}

						if (boxMinA >= colMaxA || boxMaxA <= colMinA
							|| boxMinB >= colMaxB || boxMaxB <= colMinB) {
							continue;
						}

						if (distance > 0.0) {
							if (colMin >= boxMax - Aabb.EPSILON) {
								distance = Math.min(distance, colMin - boxMax);
							}
						} else if (colMax <= boxMin + Aabb.EPSILON) {
							distance = Math.max(distance, colMax - boxMin);
						}

						if (Math.abs(distance) < Aabb.EPSILON) {
							return 0.0;
						}
					}
				}
			}
		}

		return distance;
	}

	/** Whether any block collision box overlaps {@code box} — used for fit and suffocation checks. */
	public boolean intersectsSolid(Aabb box) {
		int x0 = SimMath.floor(box.minX());
		int x1 = SimMath.floor(box.maxX());
		int y0 = SimMath.floor(box.minY());
		int y1 = SimMath.floor(box.maxY());
		int z0 = SimMath.floor(box.minZ());
		int z1 = SimMath.floor(box.maxZ());

		for (int y = y0; y <= y1; y++) {
			for (int z = z0; z <= z1; z++) {
				for (int x = x0; x <= x1; x++) {
					BlockProps props = at(x, y, z);
					if (!props.hasCollision()) {
						continue;
					}
					for (Aabb local : props.collision()) {
						if (box.intersects(local.move(x, y, z))) {
							return true;
						}
					}
				}
			}
		}
		return false;
	}

	/**
	 * Whether a falling player at {@code box} is past everything in the region and so cannot
	 * land anywhere, ever.
	 *
	 * <p>This is the single most valuable prune the search has. Without it a route that has
	 * already walked off into the void still looks promising — it keeps getting closer to the
	 * goal horizontally — and the search burns its whole budget on thousands of
	 * near-identical doomed falls.
	 *
	 * <p>Note the deliberate weakness: it compares against the lowest collision box in the
	 * <i>whole</i> region, not the columns the player currently overlaps. A player in
	 * mid-jump between two pillars is directly above empty space but is still going to land
	 * on the far pillar, so a per-column test would throw away perfectly good jumps.
	 */
	public boolean nothingBelow(Aabb box) {
		return box.minY() < lowestSolidOverall;
	}

	/** The lowest y anywhere in the region that has a collision box. */
	public int lowestSolidOverall() {
		return lowestSolidOverall;
	}

	/** Whether the player would take contact damage anywhere inside {@code box}. */
	public boolean intersectsDangerous(Aabb box) {
		int x0 = SimMath.floor(box.minX());
		int x1 = SimMath.floor(box.maxX());
		int y0 = SimMath.floor(box.minY());
		int y1 = SimMath.floor(box.maxY());
		int z0 = SimMath.floor(box.minZ());
		int z1 = SimMath.floor(box.maxZ());

		for (int y = y0; y <= y1; y++) {
			for (int z = z0; z <= z1; z++) {
				for (int x = x0; x <= x1; x++) {
					if (at(x, y, z).isDangerous()) {
						return true;
					}
				}
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- builder

	/** Collects blocks into a palette while capturing; not thread safe. */
	public static final class Builder {
		private final int minX;
		private final int minY;
		private final int minZ;
		private final int sizeX;
		private final int sizeY;
		private final int sizeZ;
		private final short[] cells;
		private final List<BlockProps> palette = new ArrayList<>();
		private final Map<Object, Short> interned = new HashMap<>();
		private BlockProps outside = BlockProps.AIR;

		private Builder(int minX, int minY, int minZ, int sizeX, int sizeY, int sizeZ) {
			this.minX = minX;
			this.minY = minY;
			this.minZ = minZ;
			this.sizeX = sizeX;
			this.sizeY = sizeY;
			this.sizeZ = sizeZ;
			this.cells = new short[sizeX * sizeY * sizeZ];
			this.palette.add(BlockProps.AIR);
			this.interned.put(BlockProps.AIR, (short) 0);
		}

		public Builder outside(BlockProps props) {
			this.outside = props;
			return this;
		}

		/**
		 * Interns {@code props} and stores it at an absolute world position.
		 *
		 * @param key a stable identity for the block state (the {@code BlockState} itself works)
		 */
		public Builder set(int x, int y, int z, Object key, java.util.function.Supplier<BlockProps> props) {
			int lx = x - minX;
			int ly = y - minY;
			int lz = z - minZ;
			if (lx < 0 || ly < 0 || lz < 0 || lx >= sizeX || ly >= sizeY || lz >= sizeZ) {
				return this;
			}

			Short index = interned.get(key);
			if (index == null) {
				if (palette.size() > Short.MAX_VALUE) {
					throw new IllegalStateException("NeonPK: block palette overflow");
				}
				index = (short) palette.size();
				palette.add(props.get());
				interned.put(key, index);
			}
			cells[(ly * sizeZ + lz) * sizeX + lx] = index;
			return this;
		}

		public BlockGrid build() {
			return new BlockGrid(minX, minY, minZ, sizeX, sizeY, sizeZ, cells,
				palette.toArray(new BlockProps[0]), outside);
		}
	}
}
