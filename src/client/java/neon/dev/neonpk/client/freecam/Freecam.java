package neon.dev.neonpk.client.freecam;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.world.entity.player.Input;

/**
 * Turns the detached camera on and off, and keeps the real player from reacting to the keys
 * while it is on.
 *
 * <p>Based on Freecam by hashalite and MattSturgeon (MIT), reduced to a single camera with no
 * tripods or config screen.
 * <a href="https://github.com/MinecraftFreecam/Freecam">github.com/MinecraftFreecam/Freecam</a>
 */
public final class Freecam {

	private static final double HORIZONTAL_SPEED = 0.6;
	private static final double VERTICAL_SPEED = 0.6;

	private static boolean enabled;
	private static FreeCamera camera;
	private static CameraType rememberedPerspective;
	private static ClientInput playerInput;
	private static ClientInput frozenInput;

	private Freecam() {
	}

	public static boolean isEnabled() {
		return enabled;
	}

	public static FreeCamera camera() {
		return camera;
	}

	public static double horizontalSpeed() {
		return HORIZONTAL_SPEED;
	}

	public static double verticalSpeed() {
		return VERTICAL_SPEED;
	}

	public static void enable() {
		Minecraft minecraft = Minecraft.getInstance();
		if (enabled || minecraft.player == null || minecraft.level == null) {
			return;
		}

		rememberedPerspective = minecraft.options.getCameraType();
		minecraft.options.setCameraType(CameraType.FIRST_PERSON);

		// Stop the real player from moving: swap its input for one that reports nothing.
		playerInput = minecraft.player.input;
		frozenInput = new ClientInput();
		minecraft.player.input = frozenInput;

		camera = new FreeCamera();
		camera.copyPosition(minecraft.player);
		camera.spawn();
		minecraft.setCameraEntity(camera);

		enabled = true;
	}

	public static void disable() {
		Minecraft minecraft = Minecraft.getInstance();
		if (!enabled) {
			return;
		}
		enabled = false;

		if (camera != null) {
			camera.despawn();
			camera = null;
		}
		if (minecraft.player != null) {
			minecraft.setCameraEntity(minecraft.player);
			if (playerInput != null) {
				minecraft.player.input = playerInput;
			}
			// Whatever was held while flying must not leak into the real player.
			minecraft.player.input.keyPresses = Input.EMPTY;
		}
		if (rememberedPerspective != null) {
			minecraft.options.setCameraType(rememberedPerspective);
			rememberedPerspective = null;
		}
		playerInput = null;
		frozenInput = null;
	}

	/** Keeps the real player frozen even if something else reassigns its input. */
	public static void onClientTick(Minecraft minecraft) {
		if (!enabled) {
			return;
		}
		if (minecraft.player == null || minecraft.level == null) {
			disable();
			return;
		}
		if (minecraft.player.input != frozenInput) {
			playerInput = minecraft.player.input;
			minecraft.player.input = frozenInput;
		}
	}

	public static void onDisconnect() {
		if (enabled) {
			disable();
		}
	}
}
