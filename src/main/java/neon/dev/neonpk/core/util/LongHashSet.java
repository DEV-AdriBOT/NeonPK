package neon.dev.neonpk.core.util;

/**
 * A minimal open-addressing set of longs, used as the search's closed set.
 *
 * <p>The search visits millions of states, so boxing every key into a {@code HashSet<Long>}
 * costs more than the search itself. This keeps one flat array and no allocation per probe.
 * Zero is reserved as the empty marker and tracked separately.
 */
public final class LongHashSet {

	private long[] keys;
	private int mask;
	private int size;
	private int resizeAt;
	private boolean containsZero;

	public LongHashSet() {
		this(1 << 16);
	}

	public LongHashSet(int expectedSize) {
		int capacity = Integer.highestOneBit(Math.max(16, expectedSize * 2 - 1)) << 1;
		keys = new long[capacity];
		mask = capacity - 1;
		resizeAt = (int) (capacity * 0.7);
	}

	public int size() {
		return size;
	}

	public void clear() {
		java.util.Arrays.fill(keys, 0L);
		size = 0;
		containsZero = false;
	}

	/** Adds the key; returns true if it was not already present. */
	public boolean add(long key) {
		if (key == 0L) {
			if (containsZero) {
				return false;
			}
			containsZero = true;
			size++;
			return true;
		}

		int index = index(key);
		while (true) {
			long existing = keys[index];
			if (existing == 0L) {
				keys[index] = key;
				if (++size > resizeAt) {
					grow();
				}
				return true;
			}
			if (existing == key) {
				return false;
			}
			index = (index + 1) & mask;
		}
	}

	public boolean contains(long key) {
		if (key == 0L) {
			return containsZero;
		}
		int index = index(key);
		while (true) {
			long existing = keys[index];
			if (existing == 0L) {
				return false;
			}
			if (existing == key) {
				return true;
			}
			index = (index + 1) & mask;
		}
	}

	private int index(long key) {
		// Fibonacci hashing: cheap and spreads the structured keys the planner produces.
		return (int) ((key * 0x9E3779B97F4A7C15L) >>> 40) & mask;
	}

	private void grow() {
		long[] old = keys;
		int capacity = old.length << 1;
		keys = new long[capacity];
		mask = capacity - 1;
		resizeAt = (int) (capacity * 0.7);
		for (long key : old) {
			if (key != 0L) {
				int index = index(key);
				while (keys[index] != 0L) {
					index = (index + 1) & mask;
				}
				keys[index] = key;
			}
		}
	}
}
