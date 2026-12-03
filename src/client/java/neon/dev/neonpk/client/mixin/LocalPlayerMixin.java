package neon.dev.neonpk.client.mixin;

import neon.dev.neonpk.client.freecam.Freecam;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps the real player's view pointing where the camera is while freecam is on.
 *
 * <p>Without this the player's body snaps around with the mouse while the camera flies,
 * which both looks wrong to anyone else on the server and sends a stream of pointless
 * rotation packets.
 *
 * <p>From Freecam by hashalite and MattSturgeon (MIT).
 */
@Mixin(LocalPlayer.class)
public class LocalPlayerMixin {

	@Inject(method = "isControlledCamera", at = @At("HEAD"), cancellable = true)
	private void neonpk$keepControllingCamera(CallbackInfoReturnable<Boolean> info) {
		// The player still owns its own movement even though the camera is elsewhere,
		// which is what lets the executor drive it during a run.
		if (Freecam.isEnabled()) {
			info.setReturnValue(true);
		}
	}
}
