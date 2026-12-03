package neon.dev.neonpk.core.route;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The course the bot has to run: an ordered list of checkpoints, the last of which is the
 * finish. Built interactively in freecam — left click appends, right click finishes.
 */
public final class Route {

	private final List<Checkpoint> checkpoints = new ArrayList<>();
	private String name = "unnamed";

	public List<Checkpoint> checkpoints() {
		return Collections.unmodifiableList(checkpoints);
	}

	public String name() {
		return name;
	}

	public void name(String name) {
		this.name = name;
	}

	public int size() {
		return checkpoints.size();
	}

	public boolean isEmpty() {
		return checkpoints.isEmpty();
	}

	public void add(Checkpoint checkpoint) {
		checkpoints.add(checkpoint);
	}

	/** Removes and returns the last checkpoint, or null if there is none. */
	public Checkpoint undo() {
		return checkpoints.isEmpty() ? null : checkpoints.remove(checkpoints.size() - 1);
	}

	public void clear() {
		checkpoints.clear();
	}

	public Checkpoint get(int index) {
		return checkpoints.get(index);
	}

	public Checkpoint last() {
		return checkpoints.isEmpty() ? null : checkpoints.get(checkpoints.size() - 1);
	}

	/** Applies a tolerance to every checkpoint, for when the flags change. */
	public void retolerance(double tolerance) {
		for (int i = 0; i < checkpoints.size(); i++) {
			checkpoints.set(i, checkpoints.get(i).withTolerance(tolerance));
		}
	}

	public Route copy() {
		Route copy = new Route();
		copy.name = name;
		copy.checkpoints.addAll(checkpoints);
		return copy;
	}

	// ------------------------------------------------------------ persistence

	/** A deliberately boring line format: one checkpoint per line, so it diffs well. */
	public String serialize() {
		StringBuilder out = new StringBuilder();
		out.append("neonpk-route 1\n");
		out.append("name ").append(name).append('\n');
		for (Checkpoint cp : checkpoints) {
			out.append("cp ")
				.append(cp.blockX()).append(' ')
				.append(cp.blockY()).append(' ')
				.append(cp.blockZ()).append(' ')
				.append(cp.surfaceY()).append(' ')
				.append(cp.tolerance()).append(' ')
				.append(cp.mustLand())
				.append('\n');
		}
		return out.toString();
	}

	public static Route deserialize(String text) {
		Route route = new Route();
		for (String line : text.split("\n")) {
			String trimmed = line.trim();
			if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("neonpk-route")) {
				continue;
			}
			String[] parts = trimmed.split("\\s+");
			switch (parts[0]) {
				case "name" -> {
					if (parts.length > 1) {
						route.name = parts[1];
					}
				}
				case "cp" -> {
					if (parts.length < 4) {
						throw new IllegalArgumentException("malformed checkpoint line: " + line);
					}
					int x = Integer.parseInt(parts[1]);
					int y = Integer.parseInt(parts[2]);
					int z = Integer.parseInt(parts[3]);
					double surfaceY = parts.length > 4 ? Double.parseDouble(parts[4]) : y + 1.0;
					double tolerance = parts.length > 5
						? Double.parseDouble(parts[5]) : Checkpoint.DEFAULT_TOLERANCE;
					boolean mustLand = parts.length <= 6 || Boolean.parseBoolean(parts[6]);
					route.add(new Checkpoint(x, y, z, surfaceY, tolerance, mustLand));
				}
				default -> throw new IllegalArgumentException("unknown route directive: " + parts[0]);
			}
		}
		return route;
	}
}
