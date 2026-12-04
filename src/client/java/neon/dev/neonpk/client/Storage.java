package neon.dev.neonpk.client;

import neon.dev.neonpk.core.agent.Mlp;
import neon.dev.neonpk.core.route.Route;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Where routes and trained weights live: {@code config/neonpk/}. */
public final class Storage {

	private static final String ROUTE_SUFFIX = ".route";
	private static final String WEIGHTS_FILE = "weights.bin";

	private Storage() {
	}

	public static Path directory() {
		return FabricLoader.getInstance().getConfigDir().resolve("neonpk");
	}

	private static Path routesDirectory() {
		return directory().resolve("routes");
	}

	public static Path weightsFile() {
		return directory().resolve(WEIGHTS_FILE);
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

	public static void saveWeights(Mlp network) throws IOException {
		Path path = weightsFile();
		Files.createDirectories(path.getParent());
		try (DataOutputStream out = new DataOutputStream(
			new BufferedOutputStream(Files.newOutputStream(path)))) {
			network.write(out);
		}
	}

	/**
	 * Instance-local weights override the model shipped in a trained JAR. A new installation
	 * can use the bundled model without copying a config directory or any training worlds.
	 */
	public static Mlp loadWeights() throws IOException {
		Path path = weightsFile();
		if (Files.exists(path)) {
			try (DataInputStream in = new DataInputStream(
				new BufferedInputStream(Files.newInputStream(path)))) {
				return Mlp.read(in);
			}
		}
		InputStream bundled = Storage.class.getResourceAsStream("/assets/neonpk/weights.bin");
		if (bundled == null) {
			return null;
		}
		try (DataInputStream in = new DataInputStream(
			new BufferedInputStream(bundled))) {
			return Mlp.read(in);
		}
	}
}
