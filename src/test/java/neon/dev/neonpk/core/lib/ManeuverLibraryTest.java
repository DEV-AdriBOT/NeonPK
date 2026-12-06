package neon.dev.neonpk.core.lib;

import neon.dev.neonpk.core.sim.BlockGrid;
import neon.dev.neonpk.core.sim.BlockProps;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ManeuverLibraryTest {

	@Test
	@DisplayName("a recording is reused when the entry state and terrain both match")
	void matchingRecordingIsReused() {
		ManeuverLibrary library = new ManeuverLibrary();
		Geometry geometry = sampleFlat();
		Maneuver stored = maneuver("sprintjump", entry(0, 0, 4, 0.28, true), geometry, 0.3, 2);
		library.add(stored);

		assertSame(stored, library.bestMatch(entry(0, 0, 4, 0.28, true), geometry));
	}

	@Test
	@DisplayName("a recording is refused when the terrain differs, even if the state matches")
	void differentTerrainIsRefused() {
		ManeuverLibrary library = new ManeuverLibrary();
		library.add(maneuver("sprintjump", entry(0, 0, 4, 0.28, true), sampleFlat(), 0.3, 2));

		// Same jump, but now there is a gap in the floor: the recording says nothing useful.
		assertNull(library.bestMatch(entry(0, 0, 4, 0.28, true), sampleWithGap()),
			"a recording must not be replayed on terrain it was not made on");
	}

	@Test
	@DisplayName("a walking player does not get a recording made at a sprint")
	void sprintIsCategorical() {
		ManeuverLibrary library = new ManeuverLibrary();
		Geometry geometry = sampleFlat();
		library.add(maneuver("sprintjump", entry(0, 0, 4, 0.28, true), geometry, 0.3, 2));

		assertNull(library.bestMatch(entry(0, 0, 4, 0.28, false), geometry),
			"sprint state is not something to interpolate over");
	}

	@Test
	@DisplayName("offer keeps the better of two recordings of the same jump")
	void offerKeepsTheBest() {
		ManeuverLibrary library = new ManeuverLibrary();
		Geometry geometry = sampleFlat();
		Maneuver tight = maneuver("a", entry(0, 0, 4, 0.28, true), geometry, 0.05, 1);
		Maneuver roomy = maneuver("b", entry(0, 0, 4, 0.28, true), geometry, 0.40, 1);

		library.offer(tight);
		library.offer(roomy);

		assertEquals(1, library.size(), "the same jump must not be stored twice");
		assertEquals("b", library.bestMatch(entry(0, 0, 4, 0.28, true), geometry).name(),
			"the landing with more margin wins");

		// And a worse one offered afterwards does not displace it.
		library.offer(tight);
		assertEquals("b", library.bestMatch(entry(0, 0, 4, 0.28, true), geometry).name());
	}

	@Test
	@DisplayName("a verified recording beats an unverified one with more margin")
	void verifiedWins() {
		Geometry geometry = sampleFlat();
		Maneuver simulated = maneuver("sim", entry(0, 0, 4, 0.28, true), geometry, 0.9, 0);
		Maneuver verified = maneuver("real", entry(0, 0, 4, 0.28, true), geometry, 0.2, 3);
		assertTrue(verified.quality() > simulated.quality(),
			"landing it in the game counts for more than a roomy simulation");
	}

	@Test
	@DisplayName("a library survives a round trip through its file format")
	void roundTrip() {
		ManeuverLibrary original = new ManeuverLibrary();
		original.add(maneuver("one", entry(1.5, -2.0, 4.25, 0.2806, true), sampleFlat(), 0.31, 2));
		original.add(maneuver("two", entry(0, 1.0, 3.0, 0.1, false), sampleWithGap(), 0.12, 0));

		ManeuverLibrary reloaded = new ManeuverLibrary();
		ManeuverLibrary.LoadReport report =
			ManeuverLibrary.deserialize(original.serialize(), reloaded);

		assertTrue(report.clean(), "a file this build wrote must reload cleanly: " + report.note());
		assertEquals(2, report.loaded());
		assertEquals(2, reloaded.size());

		Maneuver back = reloaded.bestMatch(entry(1.5, -2.0, 4.25, 0.2806, true), sampleFlat());
		assertNotNull(back);
		assertEquals("one", back.name());
		assertEquals(0.31, back.margin(), 1.0E-9);
		assertEquals(2, back.verifiedRuns());
	}

	@Test
	@DisplayName("an eight-minute whole-course recording survives save and reload intact")
	void longWholeCourseRoundTrips() {
		Geometry geometry = sampleFlat();
		Maneuver.Entry entry = entry(10, 2, 20, 0.28, true);
		int ticks = 9_600;
		byte[] keys = new byte[ticks];
		float[] yaw = new float[ticks];
		for (int i = 0; i < ticks; i++) {
			keys[i] = (byte) (i % 3 == 0 ? 81 : 65);
			yaw[i] = (i % 40) - 20;
		}
		ManeuverLibrary original = new ManeuverLibrary();
		original.add(maneuver("local-jump", entry(0, 0, 4, 0.28, true), geometry, 0.4, 1));
		Maneuver whole = new Maneuver("course-route:" + ticks, entry, geometry,
			keys, yaw, 0.15, 0.003, 1);
		original.offer(whole);
		assertEquals("course-route:" + ticks,
			original.candidatesFor(geometry, 0.28, true, true).getFirst().name(),
			"the verified whole-route replay should be offered before local moves");

		ManeuverLibrary reloaded = new ManeuverLibrary();
		var report = ManeuverLibrary.deserialize(original.serialize(), reloaded);
		assertTrue(report.clean(), report.note());
		assertEquals(2, report.loaded());
		Maneuver restored = reloaded.candidatesFor(geometry, 0.28, true, true).getFirst();
		assertEquals("course-route:" + ticks, restored.name());
		assertEquals(ticks, restored.ticks());
		assertArrayEquals(keys, restored.keys());
		assertArrayEquals(yaw, restored.yawOffsets());
		assertEquals(1, restored.verifiedRuns());
	}

	@Test
	@DisplayName("a corrupt line is dropped and reported, not fatal")
	void corruptLineIsSkipped() {
		ManeuverLibrary library = new ManeuverLibrary();
		String text = "neonpk-maneuvers 1\nm\tbroken\tnot-a-number\n";
		ManeuverLibrary.LoadReport report = ManeuverLibrary.deserialize(text, library);

		assertEquals(0, report.loaded());
		assertEquals(1, report.skipped());
		assertTrue(report.degraded());
	}

	@Test
	@DisplayName("a file with no version header loads but says so")
	void missingHeaderDegrades() {
		ManeuverLibrary library = new ManeuverLibrary();
		ManeuverLibrary.LoadReport report = ManeuverLibrary.deserialize("", library);

		assertEquals(0, report.fileVersion());
		assertTrue(report.degraded(), "reading an unversioned file must be flagged");
		assertFalse(report.note().isEmpty());
	}

	@Test
	@DisplayName("a file from a newer build is refused rather than misread")
	void newerVersionIsRefused() {
		ManeuverLibrary library = new ManeuverLibrary();
		String text = "neonpk-maneuvers " + (ManeuverLibrary.FORMAT_VERSION + 1) + "\n";

		UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class,
			() -> ManeuverLibrary.deserialize(text, library));
		assertTrue(thrown.getMessage().contains("only understands"),
			"the message has to tell the player what to do: " + thrown.getMessage());
	}

	@Test
	@DisplayName("a replay is rotated onto the bearing it is asked for")
	void replayRotates() {
		Maneuver m = new Maneuver("j", entry(0, 0, 4, 0.28, true), sampleFlat(),
			new byte[] { 1, 17 }, new float[] { 0.0F, -10.0F }, 0.3, -1, 0);

		var inputs = m.replay(90.0);
		assertEquals(2, inputs.size());
		assertEquals(90.0F, inputs.get(0).yaw(), 1.0E-4);
		assertEquals(80.0F, inputs.get(1).yaw(), 1.0E-4, "the stored offset is relative");
		assertTrue(inputs.get(1).jump(), "key bits survive the round trip");
	}

	// ----------------------------------------------------------------- helpers

	private static Maneuver.Entry entry(double dx, double dy, double dz, double speed,
	                                    boolean sprinting) {
		return new Maneuver.Entry(dx, dy, dz, speed, 0.0, true, sprinting);
	}

	private static Maneuver maneuver(String name, Maneuver.Entry entry, Geometry geometry,
	                                 double margin, int verifiedRuns) {
		return new Maneuver(name, entry, geometry,
			new byte[] { 1, 1, 1 }, new float[] { 0, 0, 0 },
			margin, verifiedRuns > 0 ? 0.002 : -1, verifiedRuns);
	}

	private static Geometry sampleFlat() {
		return Geometry.sample(floor(true), 0.5, 64.0, 0.5, 0.0, 2, 6);
	}

	private static Geometry sampleWithGap() {
		return Geometry.sample(floor(false), 0.5, 64.0, 0.5, 0.0, 2, 6);
	}

	/** A stone floor at y=63, optionally unbroken. */
	private static BlockGrid floor(boolean unbroken) {
		BlockGrid.Builder b = BlockGrid.builder(-10, 50, -10, 30, 25, 30);
		for (int x = -10; x < 20; x++) {
			for (int z = -10; z < 20; z++) {
				if (!unbroken && z >= 2 && z <= 3) {
					continue;
				}
				b.set(x, 63, z, "stone", () -> BlockProps.STONE);
			}
		}
		return b.build();
	}
}
