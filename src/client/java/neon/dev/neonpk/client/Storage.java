package neon.dev.neonpk.client;

import neon.dev.neonpk.core.lib.ManeuverLibrary;
import neon.dev.neonpk.core.route.Route;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Where routes and the manoeuvre library live: {@code config/neonpk/}. */
public final class Storage {

	private static final String ROUTE_SUFFIX = ".route";
	/** Also the name inside the JAR, so the export task has one thing to copy. */
	public static final String LIBRARY_FILE = "maneuvers.neonpk";

	private Storage() {
	}

	public static Path directory() {
		return FabricLoader.getInstance().getConfigDir().resolve("neonpk");
	}

	private static Path routesDirectory() {
		return directory().resolve("routes");
	}

	public static Path libraryFile() {
		return directory().resolve(LIBRARY_FILE);
	}

	/** Rejects anything that could escape the routes directory. */
	private static String sanitise(String name) {
		if (name.isEmpty() || !name.matches("[A-Za-z0-9_.-]{1,64}")) {
			throw new IllegalArgumentException(
				"route names may only use letters, digits, dots, dashes and underscores");
		}
		return name;
	}

	public static void saveRoute(String name, Route route) throws IOException {
		Path path = routesDirectory().resolve(sanitise(name) + ROUTE_SUFFIX);
		Files.createDirectories(path.getParent());
		Route copy = route.copy();
		copy.name(name);
		Files.writeString(path, copy.serialize());
	}

	public static Route loadRoute(String name) throws IOException {
		Path path = routesDirectory().resolve(sanitise(name) + ROUTE_SUFFIX);
		if (!Files.exists(path)) {
			throw new IOException("no route called " + name);
		}
		Route route = Route.deserialize(Files.readString(path));
		route.name(name);
		return route;
	}

	public static List<String> listRoutes() {
		Path directory = routesDirectory();
		if (!Files.isDirectory(directory)) {
			return List.of();
		}
		List<String> names = new ArrayList<>();
		try (Stream<Path> files = Files.list(directory)) {
			files.filter(path -> path.getFileName().toString().endsWith(ROUTE_SUFFIX))
				.forEach(path -> {
					String file = path.getFileName().toString();
					names.add(file.substring(0, file.length() - ROUTE_SUFFIX.length()));
				});
		} catch (IOException e) {
			return List.of();
		}
		names.sort(String::compareTo);
		return names;
	}

	public static void saveLibrary(ManeuverLibrary library) throws IOException {
		Path path = libraryFile();
		Files.createDirectories(path.getParent());
		// Write beside the target and move into place, so a crash mid-save cannot leave a
		// half-written library where a whole one used to be.
		Path temporary = path.resolveSibling(LIBRARY_FILE + ".tmp");
		Files.writeString(temporary, library.serialize(), StandardCharsets.UTF_8);
		Files.move(temporary, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
	}

	/** Where a library came from, so {@code %pk status} can say which one is in use. */
	public record LoadedLibrary(ManeuverLibrary library, String source,
	                            ManeuverLibrary.LoadReport report) {
	}

	/**
	 * Loads the manoeuvre library, preferring the instance's own.
	 *
	 * <p>Local wins over the copy bundled in the JAR on purpose: the point of exporting a
	 * trained JAR is to carry a starting set to another installation, and that must not
	 * shadow whatever has been practised since.
	 */
	public static LoadedLibrary loadLibrary() throws IOException {
		ManeuverLibrary library = new ManeuverLibrary();

		Path path = libraryFile();
		if (Files.exists(path)) {
			String text = Files.readString(path, StandardCharsets.UTF_8);
			return new LoadedLibrary(library, path.toString(),
				ManeuverLibrary.deserialize(text, library));
		}

		try (InputStream bundled =
			     Storage.class.getResourceAsStream("/assets/neonpk/" + LIBRARY_FILE)) {
			if (bundled == null) {
				return new LoadedLibrary(library, "nothing trained yet",
					new ManeuverLibrary.LoadReport(0, 0, ManeuverLibrary.FORMAT_VERSION, ""));
			}
			String text = new String(bundled.readAllBytes(), StandardCharsets.UTF_8);
			return new LoadedLibrary(library, "bundled in the JAR",
				ManeuverLibrary.deserialize(text, library));
		}
	}
}
