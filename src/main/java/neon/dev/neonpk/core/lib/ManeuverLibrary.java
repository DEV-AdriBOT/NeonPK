package neon.dev.neonpk.core.lib;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything practice has verified, indexed so a lookup during a run is cheap.
 *
 * <p>The index is by geometry fingerprint, because that is the field that almost always rules
 * a candidate out: a course the bot has never seen shares no fingerprints at all and the
 * lookup costs one hash probe before falling back to search.
 *
 * <p>The on-disk format is versioned text. An older file loads with whatever it can and
 * reports what it dropped — losing a few recordings is a far better failure than refusing to
 * start, and silently misreading them would be worse than both.
 */
public final class ManeuverLibrary {

	/** Bump when a field changes meaning. Readers refuse anything newer than they know. */
	public static final int FORMAT_VERSION = 1;

	private final Map<Integer, List<Maneuver>> byGeometry = new HashMap<>();
	private int count;

	/** What a load produced, including the parts it had to give up on. */
	public record LoadReport(int loaded, int skipped, int fileVersion, String note) {

		public boolean clean() {
			return skipped == 0 && note.isEmpty();
		}

		public boolean degraded() {
			return skipped > 0 || !note.isEmpty();
		}
	}

	public int size() {
		return count;
	}

	public boolean isEmpty() {
		return count == 0;
	}

	public void add(Maneuver maneuver) {
		byGeometry.computeIfAbsent(maneuver.geometry().fingerprint(), k -> new ArrayList<>())
			.add(maneuver);
		count++;
	}

	/**
	 * Replaces a recording of the same shape if the new one is better, else keeps the old.
	 * Practice runs the same jump many times, and only the best attempt is worth storing.
	 */
	public void offer(Maneuver candidate) {
		List<Maneuver> bucket = byGeometry.get(candidate.geometry().fingerprint());
		if (bucket != null) {
			for (int i = 0; i < bucket.size(); i++) {
				Maneuver existing = bucket.get(i);
				if (existing.entry().accepts(candidate.entry())
					&& existing.geometry().sameAs(candidate.geometry())) {
					if (candidate.quality() > existing.quality()) {
						bucket.set(i, candidate);
					}
					return;
				}
			}
		}
		add(candidate);
	}

	/** The best recording that applies here, or null to go and search instead. */
	public Maneuver bestMatch(Maneuver.Entry entry, Geometry geometry) {
		List<Maneuver> bucket = byGeometry.get(geometry.fingerprint());
		if (bucket == null) {
			return null;
		}
		Maneuver best = null;
		for (Maneuver candidate : bucket) {
			if (!candidate.matches(entry, geometry)) {
				continue;
			}
			if (best == null || candidate.quality() > best.quality()) {
				best = candidate;
			}
		}
		return best;
	}

	/**
	 * Recordings worth trying from a given launch state, best first.
	 *
	 * <p>The landing offset is an output of a manoeuvre, not something the search knows up
	 * front, so matching here is on the terrain and the launch conditions only. Each
	 * candidate still has to be re-simulated before it is believed: a recording says "this
	 * worked once", not "this is possible here".
	 */
	public List<Maneuver> candidatesFor(Geometry geometry, double speed, boolean onGround,
	                                    boolean sprinting) {
		List<Maneuver> bucket = byGeometry.get(geometry.fingerprint());
		if (bucket == null) {
			return List.of();
		}
		List<Maneuver> out = new ArrayList<>();
		for (Maneuver candidate : bucket) {
			Maneuver.Entry e = candidate.entry();
			if (e.onGround() != onGround || e.sprinting() != sprinting) {
				continue;
			}
			if (Math.abs(e.speed() - speed) > Maneuver.Entry.SPEED_SLACK) {
				continue;
			}
			if (!candidate.geometry().sameAs(geometry)) {
				continue;
			}
			out.add(candidate);
		}
		out.sort(Comparator.comparingDouble(Maneuver::quality).reversed());
		return out;
	}

	public List<Maneuver> all() {
		List<Maneuver> out = new ArrayList<>(count);
		byGeometry.values().forEach(out::addAll);
		out.sort(Comparator.comparingDouble(Maneuver::quality).reversed());
		return out;
	}

	/** How many recordings the real player has actually completed. */
	public int verifiedCount() {
		return (int) all().stream().filter(Maneuver::verifiedInGame).count();
	}

	// ------------------------------------------------------------ persistence

	public String serialize() {
		StringBuilder out = new StringBuilder();
		out.append("neonpk-maneuvers ").append(FORMAT_VERSION).append('\n');
		for (Maneuver m : all()) {
			Maneuver.Entry e = m.entry();
			Geometry g = m.geometry();
			out.append("m\t").append(m.name())
				.append('\t').append(e.dx()).append('\t').append(e.dy()).append('\t').append(e.dz())
				.append('\t').append(e.speed()).append('\t').append(e.driftAngle())
				.append('\t').append(e.onGround()).append('\t').append(e.sprinting())
				.append('\t').append(g.radius()).append('\t').append(g.forward())
				.append('\t').append(Base64.getEncoder().encodeToString(g.heights()))
				.append('\t').append(Base64.getEncoder().encodeToString(g.headroom()))
				.append('\t').append(Base64.getEncoder().encodeToString(m.keys()))
				.append('\t').append(encodeYaw(m.yawOffsets()))
				.append('\t').append(m.margin())
				.append('\t').append(m.measuredDrift())
				.append('\t').append(m.verifiedRuns())
				.append('\n');
		}
		return out.toString();
	}

	/**
	 * Reads a library, keeping whatever parses.
	 *
	 * @throws UnsupportedOperationException if the file was written by a newer build, where
	 *         guessing at the fields would be worse than refusing
	 */
	public static LoadReport deserialize(String text, ManeuverLibrary into) {
		int version = 0;
		int loaded = 0;
		int skipped = 0;
		String note = "";

		for (String rawLine : text.split("\n")) {
			String line = rawLine.strip();
			if (line.isEmpty() || line.startsWith("#")) {
				continue;
			}
			if (line.startsWith("neonpk-maneuvers")) {
				String[] header = line.split("\\s+");
				version = header.length > 1 ? parseIntOr(header[1], 0) : 0;
				if (version > FORMAT_VERSION) {
					throw new UnsupportedOperationException(
						"the manoeuvre library is version " + version + " but this build only "
							+ "understands " + FORMAT_VERSION + "; update the mod or move the file aside");
				}
				continue;
			}
			if (!line.startsWith("m\t")) {
				skipped++;
				continue;
			}
			try {
				into.add(parseManeuver(line.split("\t")));
				loaded++;
			} catch (RuntimeException e) {
				// One bad line must not cost the whole library.
				skipped++;
			}
		}

		if (version == 0) {
			note = "the file had no version header, so it was read as version " + FORMAT_VERSION;
		} else if (version < FORMAT_VERSION) {
			note = "the file is version " + version + ", read with version " + FORMAT_VERSION
				+ " defaults; re-verify these manoeuvres before trusting them";
		}

		return new LoadReport(loaded, skipped, version, note);
	}

	private static Maneuver parseManeuver(String[] f) {
		if (f.length < 18) {
			throw new IllegalArgumentException("expected 18 fields, got " + f.length);
		}
		Maneuver.Entry entry = new Maneuver.Entry(
			Double.parseDouble(f[2]), Double.parseDouble(f[3]), Double.parseDouble(f[4]),
			Double.parseDouble(f[5]), Double.parseDouble(f[6]),
			Boolean.parseBoolean(f[7]), Boolean.parseBoolean(f[8])
		);
		Geometry geometry = new Geometry(
			Integer.parseInt(f[9]), Integer.parseInt(f[10]),
			Base64.getDecoder().decode(f[11]), Base64.getDecoder().decode(f[12])
		);
		byte[] keys = Base64.getDecoder().decode(f[13]);
		float[] yaw = decodeYaw(f[14]);
		if (yaw.length != keys.length) {
			throw new IllegalArgumentException("yaw and key counts disagree");
		}
		return new Maneuver(f[1], entry, geometry, keys, yaw,
			Double.parseDouble(f[15]), Double.parseDouble(f[16]), Integer.parseInt(f[17]));
	}

	private static String encodeYaw(float[] yaw) {
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < yaw.length; i++) {
			if (i > 0) {
				out.append(',');
			}
			out.append(yaw[i]);
		}
		return out.toString();
	}

	private static float[] decodeYaw(String text) {
		if (text.isEmpty()) {
			return new float[0];
		}
		String[] parts = text.split(",");
		float[] out = new float[parts.length];
		for (int i = 0; i < parts.length; i++) {
			out[i] = Float.parseFloat(parts[i]);
		}
		return out;
	}

	private static int parseIntOr(String text, int fallback) {
		try {
			return Integer.parseInt(text);
		} catch (NumberFormatException e) {
			return fallback;
		}
	}
}
