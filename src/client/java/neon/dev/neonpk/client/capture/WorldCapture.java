package neon.dev.neonpk.client.capture;

import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.sim.Aabb;
import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.List;

/**
 * Freezes a chunk of the live world into a {@link BlockGrid} for the planner.
 *
 * <p>This is the only place where Minecraft's blocks are translated into the simulator's
 * terms, which keeps the physics honest: friction, speed and jump factors and collision
 * shapes are read straight off the block rather than hardcoded, so slabs, stairs, ice, soul
 * sand and honey all behave correctly without the simulator knowing those blocks exist.
 */
public final class WorldCapture {

	/** How much room to leave around the route, for run-ups, overshoots and drops. */
	private static final int PADDING_HORIZONTAL = 24;
	private static final int PADDING_UP = 16;
	private static final int PADDING_DOWN = 24;

	/** Refuse to capture something absurd rather than allocating gigabytes. */
	private static final long MAX_BLOCKS = 40_000_000L;

	private WorldCapture() {
	}

	/** Thrown when the requested region is too large to capture. */
	public static final class TooBigException extends RuntimeException {
		public TooBigException(String message) {
			super(message);
		}
	}

	/**
	 * Captures a region big enough to contain the player, every checkpoint, and room to
	 * manoeuvre around them.
	 */
	public static BlockGrid around(ClientLevel level, double playerX, double playerY, double playerZ,
	                              List<Checkpoint> checkpoints) {
		return around(level, playerX, playerY, playerZ, checkpoints, PADDING_HORIZONTAL);
	}

	public static BlockGrid around(ClientLevel level, double playerX, double playerY, double playerZ,
	                              List<Checkpoint> checkpoints, int horizontalPadding) {
		int minX = (int) Math.floor(playerX);
		int maxX = minX;
		int minY = (int) Math.floor(playerY);
		int maxY = minY;
		int minZ = (int) Math.floor(playerZ);
		int maxZ = minZ;

		for (Checkpoint checkpoint : checkpoints) {
			minX = Math.min(minX, checkpoint.blockX());
			maxX = Math.max(maxX, checkpoint.blockX());
			minY = Math.min(minY, checkpoint.blockY());
			maxY = Math.max(maxY, checkpoint.blockY());
			minZ = Math.min(minZ, checkpoint.blockZ());
			maxZ = Math.max(maxZ, checkpoint.blockZ());
		}

		int originX = minX - horizontalPadding;
		int originZ = minZ - horizontalPadding;
		int originY = Math.max(level.getMinY(), minY - PADDING_DOWN);
		int topY = Math.min(level.getMaxY(), maxY + PADDING_UP);

		int sizeX = maxX - minX + 1 + horizontalPadding * 2;
		int sizeZ = maxZ - minZ + 1 + horizontalPadding * 2;
		int sizeY = topY - originY + 1;

		long blocks = (long) sizeX * sizeY * sizeZ;
		if (blocks > MAX_BLOCKS) {
			throw new TooBigException(String.format(
				"the route spans %dx%dx%d blocks, which is too much to simulate; "
					+ "split it into shorter runs", sizeX, sizeY, sizeZ));
		}

		return capture(level, originX, originY, originZ, sizeX, sizeY, sizeZ);
	}

	public static BlockGrid capture(ClientLevel level, int originX, int originY, int originZ,
	                                int sizeX, int sizeY, int sizeZ) {
		BlockGrid.Builder builder = BlockGrid.builder(originX, originY, originZ, sizeX, sizeY, sizeZ);
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

		for (int y = originY; y < originY + sizeY; y++) {
			for (int z = originZ; z < originZ + sizeZ; z++) {
				for (int x = originX; x < originX + sizeX; x++) {
					cursor.set(x, y, z);
					BlockState state = level.getBlockState(cursor);
					if (state.isAir()) {
						continue;
					}
					BlockPos immutable = cursor.immutable();
					// Block states are interned, so the state itself is a stable palette key.
					builder.set(x, y, z, state, () -> describe(level, immutable, state));
				}
			}
		}

		return builder.build();
	}

	/** Reads everything the physics needs out of one block state. */
	private static BlockProps describe(ClientLevel level, BlockPos pos, BlockState state) {
		Block block = state.getBlock();

		VoxelShape shape = state.getCollisionShape(level, pos);
		Aabb[] boxes;
		int flags = 0;
		if (shape.isEmpty()) {
			boxes = new Aabb[0];
			flags |= BlockProps.FLAG_NO_COLLISION;
		} else {
			List<AABB> aabbs = shape.toAabbs();
			boxes = new Aabb[aabbs.size()];
			for (int i = 0; i < aabbs.size(); i++) {
				AABB box = aabbs.get(i);
				boxes[i] = new Aabb(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
			}
			if (boxes.length == 1 && isFullCube(boxes[0])) {
				flags |= BlockProps.FLAG_FULL_CUBE;
			}
		}

		if (state.is(BlockTags.CLIMBABLE)) {
			flags |= BlockProps.FLAG_CLIMBABLE;
		}
		if (state.is(BlockTags.FALL_DAMAGE_RESETTING)) {
			flags |= BlockProps.FLAG_FALL_RESET;
		}
		if (!state.getFluidState().isEmpty()) {
			flags |= state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)
				? BlockProps.FLAG_LAVA | BlockProps.FLAG_DANGEROUS
				: BlockProps.FLAG_WATER;
		}
		if (isHarmful(state)) {
			flags |= BlockProps.FLAG_DANGEROUS;
		}

		float bounciness = block.getBounceRestitution();
		if (bounciness > 0.0F) {
			flags |= BlockProps.FLAG_BOUNCY;
		}
		if (state.is(Blocks.SCAFFOLDING)) {
			flags |= BlockProps.FLAG_SCAFFOLDING;
		}
		if (state.is(Blocks.COBWEB)) {
			flags |= BlockProps.FLAG_STICKY_WEB;
		}

		return new BlockProps(
			boxes,
			block.getFriction(),
			block.getSpeedFactor(),
			block.getJumpFactor(),
			bounciness,
			flags,
			block.toString()
		);
	}

	private static boolean isFullCube(Aabb box) {
		return box.minX() == 0.0 && box.minY() == 0.0 && box.minZ() == 0.0
			&& box.maxX() == 1.0 && box.maxY() == 1.0 && box.maxZ() == 1.0;
	}

	/**
	 * Blocks the bot must never touch. Being wrong in the cautious direction is fine here:
	 * a route that avoids a campfire it could have skimmed is better than one that walks
	 * the player into lava.
	 */
	private static boolean isHarmful(BlockState state) {
		if (state.is(BlockTags.FIRE) || state.is(BlockTags.CAMPFIRES)) {
			return true;
		}
		return state.is(Blocks.LAVA)
			|| state.is(Blocks.MAGMA_BLOCK)
			|| state.is(Blocks.CACTUS)
			|| state.is(Blocks.SWEET_BERRY_BUSH)
			|| state.is(Blocks.WITHER_ROSE)
			|| state.is(Blocks.POWDER_SNOW)
			|| state.is(Blocks.POINTED_DRIPSTONE);
	}
}
