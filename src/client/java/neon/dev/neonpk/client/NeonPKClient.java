package neon.dev.neonpk.client;

import neon.dev.neonpk.client.freecam.Freecam;
import neon.dev.neonpk.client.train.PracticeJob;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

public class NeonPKClient implements ClientModInitializer {

	@Override
	public void onInitializeClient() {
		Keys.register();

		// The input for a tick has to be in place before the player moves, so the session
		// runs at the start of the tick and the drawing at the end of it.
		ClientTickEvents.START_CLIENT_TICK.register(minecraft -> {
			if (minecraft.level == null || minecraft.player == null) {
				Freecam.onDisconnect();
				return;
			}
			// F10 has to be read before anything else gets to queue an input for this tick.
			Keys.onClientTick(minecraft);
			PracticeJob.onClientTick();
			neon.dev.neonpk.client.verify.Verifier.onClientTick(minecraft);
			Session.get().onClientTick(minecraft);
		});

		ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
			if (minecraft.level != null && minecraft.player != null) {
				Session.get().onRenderTick(minecraft);
			}
		});
	}

	public static boolean inWorld() {
		Minecraft minecraft = Minecraft.getInstance();
		return minecraft.level != null && minecraft.player != null;
	}
}
