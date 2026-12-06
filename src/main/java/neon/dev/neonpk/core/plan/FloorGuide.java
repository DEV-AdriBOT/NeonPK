package neon.dev.neonpk.core.plan;

import neon.dev.neonpk.core.route.Vec3d;
import neon.dev.neonpk.core.sim.Aabb;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.PlayerSim;
import neon.dev.neonpk.core.sim.PlayerState;

/** A small reverse distance field to guide walking around walls on level ground. */
final class FloorGuide {
	private final int minX, minZ, width, length;
	private final int[] distance;

	private FloorGuide(int minX, int minZ, int width, int length) {
		this.minX = minX;
		this.minZ = minZ;
		this.width = width;
		this.length = length;
		this.distance = new int[width * length];
	}

	static FloorGuide build(BlockGrid grid, PlayerState start, Vec3d goal, long deadline) {
		if (Math.abs(start.y - goal.y()) > 1e-5) {
			return null;
		}
		int x = (int) Math.floor(start.x), z = (int) Math.floor(start.z);
		int minX = Math.max(grid.minX(), Math.min(x, goal.blockX()) - 6);
		int minZ = Math.max(grid.minZ(), Math.min(z, goal.blockZ()) - 6);
		int width = Math.min(grid.maxX(), Math.max(x, goal.blockX()) + 6) - minX + 1;
		int length = Math.min(grid.maxZ(), Math.max(z, goal.blockZ()) + 6) - minZ + 1;
		if (width <= 0 || length <= 0 || (long) width * length > 16_384) {
			return null;
		}
		FloorGuide guide = new FloorGuide(minX, minZ, width, length);
		int seed = guide.index(goal.blockX(), goal.blockZ());
		if (seed < 0) {
			return null;
		}
		int[] queue = new int[guide.distance.length];
		guide.distance[seed] = 1;
		queue[0] = seed;
		int tail = 1;
		for (int head = 0; head < tail; head++) {
			if ((head & 31) == 0 && (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted())) {
				return null;
			}
			int cell = queue[head];
			int worldX = minX + cell % width, worldZ = minZ + cell / width;
			for (int dir = 0; dir < 4; dir++) {
				int nx = worldX + (dir == 0 ? 1 : dir == 1 ? -1 : 0);
				int nz = worldZ + (dir == 2 ? 1 : dir == 3 ? -1 : 0);
				int next = guide.index(nx, nz);
				if (next < 0 || guide.distance[next] != 0) {
					continue;
				}
				Aabb body = Aabb.ofPlayer(nx + 0.5, goal.y(), nz + 0.5,
					PlayerSim.WIDTH, PlayerSim.HEIGHT_STANDING);
				if (grid.intersectsSolid(body) || grid.collide(1, body, -0.02) < -0.001) {
					guide.distance[next] = -1;
					continue;
				}
				guide.distance[next] = guide.distance[cell] + 1;
				queue[tail++] = next;
			}
		}
		return guide;
	}

	double estimate(PlayerState state, double fallback) {
		int cell = index((int) Math.floor(state.x), (int) Math.floor(state.z));
		if (cell < 0 || distance[cell] <= 0) {
			return fallback + 16;
		}
		return Math.max(fallback, (distance[cell] - 1) / GeometricGuide.SPRINT_SPEED);
	}

	private int index(int x, int z) {
		int ix = x - minX, iz = z - minZ;
		return ix < 0 || ix >= width || iz < 0 || iz >= length ? -1 : iz * width + ix;
	}
}
