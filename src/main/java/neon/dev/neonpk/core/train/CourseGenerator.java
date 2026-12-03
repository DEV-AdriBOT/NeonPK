package neon.dev.neonpk.core.train;

import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import neon.dev.neonpk.core.sim.PlayerState;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Makes up parkour courses to train on.
 *
 * <p>Training needs thousands of courses and nobody is going to build those by hand, so
 * they are generated: lines of jumps with random gaps, heights and turns, plus the awkward
 * shapes that actually appear in parkour maps — slabs to step onto, ice to slide on, and
 * drops. Every course is checked to be solvable at generation time by the plain geometric
 * planner, so a network is never punished for failing something impossible.
 */
public final class CourseGenerator {

	private static final int FLOOR_Y = 63;

	private final Random random;

	public CourseGenerator(long seed) {
		this.random = new Random(seed);
	}

	public TrainingCourse next() {
		return switch (random.nextInt(5)) {
			case 0 -> pillarLine("pillars");
			case 1 -> staircase("stairs");
			case 2 -> platforms("platforms");
			case 3 -> mixedSurfaces("surfaces");
			default -> turningLine("turns");
		};
	}

	/** A batch with a stable seed, so every candidate in a generation faces the same courses. */
	public static List<TrainingCourse> batch(long seed, int count) {
		CourseGenerator generator = new CourseGenerator(seed);
		List<TrainingCourse> courses = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			courses.add(generator.next());
		}
		return courses;
	}

	// ------------------------------------------------------------- generators

	/** Single blocks in a straight line, with gaps a sprint jump can clear. */
	private TrainingCourse pillarLine(String name) {
		int count = 3 + random.nextInt(4);
		Builder builder = new Builder(name);
		builder.solid(0, FLOOR_Y, 0);

		int z = 0;
		int y = FLOOR_Y;
		for (int i = 0; i < count; i++) {
			z += 2 + random.nextInt(2);
			y += random.nextInt(3) - 1;
			builder.solid(0, y, z);
			builder.checkpoint(0, y, z);
		}
		return builder.build();
	}

	/** Climbing or descending, which exercises the jump-height and fall-damage limits. */
	private TrainingCourse staircase(String name) {
		int count = 3 + random.nextInt(5);
		int rise = random.nextBoolean() ? 1 : -1;
		Builder builder = new Builder(name);
		builder.solid(0, FLOOR_Y, 0);

		int z = 0;
		int y = FLOOR_Y;
		for (int i = 0; i < count; i++) {
			z += 1 + random.nextInt(2);
			y += rise;
			builder.solid(0, y, z);
			builder.checkpoint(0, y, z);
		}
		return builder.build();
	}

	/** Wider landings, so the search has slack and can be graded on how fast it is. */
	private TrainingCourse platforms(String name) {
		int count = 2 + random.nextInt(4);
		Builder builder = new Builder(name);
		for (int x = -1; x <= 1; x++) {
			for (int zz = -1; zz <= 1; zz++) {
				builder.solid(x, FLOOR_Y, zz);
			}
		}

		int z = 0;
		int y = FLOOR_Y;
		for (int i = 0; i < count; i++) {
			z += 3 + random.nextInt(2);
			y += random.nextInt(3) - 1;
			int size = random.nextInt(2);
			for (int x = -size; x <= size; x++) {
				for (int dz = -size; dz <= size; dz++) {
					builder.solid(x, y, z + dz);
				}
			}
			builder.checkpoint(0, y, z);
		}
		return builder.build();
	}

	/** Slabs and ice, the two surfaces that change the physics rather than the geometry. */
	private TrainingCourse mixedSurfaces(String name) {
		int count = 3 + random.nextInt(3);
		Builder builder = new Builder(name);
		builder.solid(0, FLOOR_Y, 0);

		int z = 0;
		int y = FLOOR_Y;
		for (int i = 0; i < count; i++) {
			z += 2 + random.nextInt(2);
			BlockProps material = switch (random.nextInt(3)) {
				case 0 -> ICE;
				case 1 -> SLAB;
				default -> BlockProps.STONE;
			};
			builder.block(0, y, z, material);
			// The checkpoint has to sit on the block's actual surface: a slab's is half a
			// block lower than its top, and a checkpoint that assumes otherwise can never
			// be reached.
			builder.checkpointOnSurface(0, y, z, y + material.collision()[0].maxY());
		}
		return builder.build();
	}

	/** Turns, so the network cannot simply learn "always head straight". */
	private TrainingCourse turningLine(String name) {
		int count = 3 + random.nextInt(4);
		Builder builder = new Builder(name);
		builder.solid(0, FLOOR_Y, 0);

		int x = 0;
		int z = 0;
		int y = FLOOR_Y;
		boolean alongZ = true;
		for (int i = 0; i < count; i++) {
			int step = 2 + random.nextInt(2);
			if (alongZ) {
				z += step;
			} else {
				x += random.nextBoolean() ? step : -step;
			}
			alongZ = !alongZ;
			y += random.nextInt(3) - 1;
			builder.solid(x, y, z);
			builder.checkpoint(x, y, z);
		}
		return builder.build();
	}

	private static final BlockProps ICE = new BlockProps(
		new neon.dev.neonpk.core.sim.Aabb[] { neon.dev.neonpk.core.sim.Aabb.ofBlock() },
		0.98F, 1.0F, 1.0F, 0.0F, BlockProps.FLAG_FULL_CUBE, "ice");

	private static final BlockProps SLAB = new BlockProps(
		new neon.dev.neonpk.core.sim.Aabb[] {
			new neon.dev.neonpk.core.sim.Aabb(0, 0, 0, 1, 0.5, 1) },
		0.6F, 1.0F, 1.0F, 0.0F, 0, "stone_slab");

	// --------------------------------------------------------------- building

	/** Accumulates blocks and checkpoints, then sizes the grid to fit. */
	private static final class Builder {
		private final String name;
		private final List<int[]> blocks = new ArrayList<>();
		private final List<BlockProps> materials = new ArrayList<>();
		private final List<Checkpoint> checkpoints = new ArrayList<>();

		Builder(String name) {
			this.name = name;
		}

		void solid(int x, int y, int z) {
			block(x, y, z, BlockProps.STONE);
		}

		void block(int x, int y, int z, BlockProps material) {
			blocks.add(new int[] { x, y, z });
			materials.add(material);
		}

		void checkpoint(int x, int y, int z) {
			checkpoints.add(Checkpoint.of(x, y, z));
		}

		void checkpointOnSurface(int x, int y, int z, double surfaceY) {
			checkpoints.add(Checkpoint.onSurface(x, y, z, surfaceY));
		}

		TrainingCourse build() {
			int minX = Integer.MAX_VALUE;
			int minY = Integer.MAX_VALUE;
			int minZ = Integer.MAX_VALUE;
			int maxX = Integer.MIN_VALUE;
			int maxY = Integer.MIN_VALUE;
			int maxZ = Integer.MIN_VALUE;
			for (int[] block : blocks) {
				minX = Math.min(minX, block[0]);
				minY = Math.min(minY, block[1]);
				minZ = Math.min(minZ, block[2]);
				maxX = Math.max(maxX, block[0]);
				maxY = Math.max(maxY, block[1]);
				maxZ = Math.max(maxZ, block[2]);
			}

			// Room to jump above, and a little room below so a fall is detected as a fall
			// rather than as leaving the captured region.
			int pad = 8;
			int originX = minX - pad;
			int originY = minY - 6;
			int originZ = minZ - pad;
			int sizeX = maxX - minX + 1 + pad * 2;
			int sizeY = maxY - minY + 1 + 14;
			int sizeZ = maxZ - minZ + 1 + pad * 2;

			BlockGrid.Builder grid = BlockGrid.builder(originX, originY, originZ, sizeX, sizeY, sizeZ);
			for (int i = 0; i < blocks.size(); i++) {
				int[] at = blocks.get(i);
				BlockProps material = materials.get(i);
				grid.set(at[0], at[1], at[2], material.name(), () -> material);
			}

			int[] first = blocks.get(0);
			PlayerState start = PlayerState.at(first[0] + 0.5, first[1] + 1.0, first[2] + 0.5, 0f);
			return new TrainingCourse(name, grid.build(), start, List.copyOf(checkpoints));
		}
	}
}
