package neon.dev.neonpk.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * The three keys that have to work without opening the chat box.
 *
 * <p>Typing {@code %pk stop} is fine for setting something up and useless for stopping a bot
 * that is running at a wall: by the time the chat box is open the run is over. So undo, cancel
 * and the panic stop are real key bindings, registered through Fabric so the player can rebind
 * them if Z or C clashes with another mod.
 *
 * <p>They are polled once per client tick rather than hooked into the input handler, which
 * keeps them out of the way of other mods' camera and input mixins.
 */
public final class Keys {

	private static KeyMapping undo;
	private static KeyMapping cancel;
	private static KeyMapping panic;

	private Keys() {
	}

	public static void register() {
		undo = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.neonpk.undo", InputConstants.Type.KEYSYM, InputConstants.KEY_Z,
			KeyMapping.Category.MISC));
		cancel = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.neonpk.cancel", InputConstants.Type.KEYSYM, InputConstants.KEY_C,
			KeyMapping.Category.MISC));
		panic = KeyMappingHelper.registerKeyMapping(new KeyMapping(
			"key.neonpk.panic", InputConstants.Type.KEYSYM, InputConstants.KEY_F10,
			KeyMapping.Category.MISC));
	}

	/** Drains the key queues. Called at the start of the client tick, before the bot moves. */
	public static void onClientTick(Minecraft minecraft) {
		if (undo == null) {
			return;
		}

		// consumeClick drains a queue, so a press is never missed and never handled twice,
		// even on a tick where the game lagged.
		boolean panicked = false;
		while (panic.consumeClick()) {
			panicked = true;
		}
		if (panicked) {
			// F10 works in every mode, including while the search is still running, and it
			// is the one key that must never be conditional on anything.
			Session.get().panicStop();
		}

		Session.Phase phase = Session.get().phase();

		boolean cancelled = false;
		while (cancel.consumeClick()) {
			cancelled = true;
		}
		if (cancelled && !panicked) {
			if (phase == Session.Phase.MARKING) {
				Session.get().stop("selection cancelled (C)");
			} else if (phase != Session.Phase.IDLE) {
				Session.get().stop("cancelled (C)");
			}
		}

		boolean undone = false;
		while (undo.consumeClick()) {
			undone = true;
		}
		if (undone && !panicked && !cancelled && phase == Session.Phase.MARKING) {
			Session.get().undo();
		}
	}
}
