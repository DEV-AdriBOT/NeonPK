package neon.dev.neonpk.core.sim;

/** Small hand-built {@link BlockGrid}s for the physics tests. Yaw 0 faces +Z. */
final class TestWorlds {

	static final int FLOOR_Y = 63;
	static final double STAND_Y = 64.0;

	private TestWorlds() {
	}

	static BlockProps ice() {
		return new BlockProps(new Aabb[] { Aabb.ofBlock() }, 0.98F, 1.0F, 1.0F, 0.0F,
			BlockProps.FLAG_FULL_CUBE, "ice");
	}

	static BlockProps slime() {
		return new BlockProps(new Aabb[] { Aabb.ofBlock() }, 0.8F, 1.0F, 1.0F, 0.8F,
			BlockProps.FLAG_FULL_CUBE | BlockProps.FLAG_BOUNCY, "slime_block");
	}

	static BlockProps slab() {
		return new BlockProps(new Aabb[] { new Aabb(0, 0, 0, 1, 0.5, 1) }, 0.6F, 1.0F, 1.0F, 0.0F,
			0, "stone_slab");
	}

	/** An unbroken stone floor. */
	static BlockGrid flat() {
		return gapOf(0);
	}

	/**
	 * Stone floor along +Z with {@code emptyBlocks} blocks missing starting at z=1,
	 * so the player launches from the block at z=0 and lands on the one at
	 * {@code z = emptyBlocks + 1}. Zero means an unbroken floor.
	 */
	static BlockGrid gapOf(int emptyBlocks) {
		BlockGrid.Builder b = BlockGrid.builder(-20, 40, -40, 40, 50, 140);
		for (int x = -20; x < 20; x++) {
			for (int z = -40; z < 100; z++) {
				if (z >= 1 && z <= emptyBlocks) {
					continue;
				}
				b.set(x, FLOOR_Y, z, "stone", () -> BlockProps.STONE);
			}
		}
		return b.build();
	}

	/** Flat floor with a ceiling {@code height} blocks above the standing surface. */
	static BlockGrid withCeiling(int height) {
		BlockGrid.Builder b = BlockGrid.builder(-10, 50, -10, 30, 20, 30);
		for (int x = -10; x < 20; x++) {
			for (int z = -10; z < 20; z++) {
				b.set(x, FLOOR_Y, z, "stone", () -> BlockProps.STONE);
				b.set(x, FLOOR_Y + height + 1, z, "stone", () -> BlockProps.STONE);
			}
		}
		return b.build();
	}

	/**
	 * Flat floor with a slab ceiling leaving 1.5 blocks of headroom, which is exactly the
	 * crouching height: standing does not fit, crouching does.
	 */
	static BlockGrid withSlabCeiling() {
		BlockProps upperSlab = new BlockProps(new Aabb[] { new Aabb(0, 0.5, 0, 1, 1, 1) },
			0.6F, 1.0F, 1.0F, 0.0F, 0, "stone_slab_top");
		BlockGrid.Builder b = BlockGrid.builder(-10, 50, -10, 30, 20, 30);
		for (int x = -10; x < 20; x++) {
			for (int z = -10; z < 20; z++) {
				b.set(x, FLOOR_Y, z, "stone", () -> BlockProps.STONE);
				// Floor top is 64.0, so a slab bottom at 65.5 leaves 1.5 of headroom.
				b.set(x, FLOOR_Y + 2, z, upperSlab.name(), () -> upperSlab);
			}
		}
		return b.build();
	}

	/** An unbroken floor made of the given material. */
	static BlockGrid flatOf(BlockProps material) {
		BlockGrid.Builder b = BlockGrid.builder(-20, 40, -40, 40, 50, 140);
		for (int x = -20; x < 20; x++) {
			for (int z = -40; z < 100; z++) {
				b.set(x, FLOOR_Y, z, material.name(), () -> material);
			}
		}
		return b.build();
	}

	/** Floor of the given material for z&lt;=0 and nothing after: a ledge to walk off. */
	static BlockGrid ledge(BlockProps material) {
		BlockGrid.Builder b = BlockGrid.builder(-20, 40, -40, 40, 50, 80);
		for (int x = -20; x < 20; x++) {
			for (int z = -40; z <= 0; z++) {
				b.set(x, FLOOR_Y, z, material.name(), () -> material);
			}
		}
		return b.build();
	}

	/** A single pillar of {@code material} at x=0,z=0 topped at FLOOR_Y, surrounded by void. */
	static BlockGrid pillar(BlockProps material) {
		BlockGrid.Builder b = BlockGrid.builder(-8, 40, -8, 17, 50, 17);
		b.set(0, FLOOR_Y, 0, material.name(), () -> material);
		return b.build();
	}

	/** A ladder climbable at x=0,z=0 from the floor up, with a floor to stand on. */
	static BlockGrid ladderColumn(int height) {
		BlockProps ladder = new BlockProps(new Aabb[0], 0.6F, 1.0F, 1.0F, 0.0F,
			BlockProps.FLAG_CLIMBABLE | BlockProps.FLAG_NO_COLLISION
				| BlockProps.FLAG_FALL_RESET, "ladder");
		BlockGrid.Builder b = BlockGrid.builder(-5, 50, -5, 12, 40, 12);
		for (int x = -5; x < 7; x++) {
			for (int z = -5; z < 7; z++) {
				b.set(x, FLOOR_Y, z, "stone", () -> BlockProps.STONE);
			}
		}
		for (int y = FLOOR_Y + 1; y <= FLOOR_Y + height; y++) {
			b.set(0, y, 0, ladder.name(), () -> ladder);
		}
		return b.build();
	}

	static SimInput shiftOnly() {
		return new SimInput(false, false, false, false, false, true, false, 0f);
	}

	static SimInput run(boolean sprint) {
		return new SimInput(true, false, false, false, false, false, sprint, 0f);
	}

	static SimInput runJump(boolean sprint) {
		return new SimInput(true, false, false, false, true, false, sprint, 0f);
	}

	static SimInput sneakForward() {
		return new SimInput(true, false, false, false, false, true, false, 0f);
	}

	static SimInput jumpOnly() {
		return new SimInput(false, false, false, false, true, false, false, 0f);
	}
}
