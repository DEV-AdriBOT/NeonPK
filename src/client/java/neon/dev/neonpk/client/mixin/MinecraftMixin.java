package neon.dev.neonpk.client.mixin;

import neon.dev.neonpk.client.Session;
import neon.dev.neonpk.client.freecam.Freecam;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Turns the mouse buttons into route marking while freecam is on.
 *
 * <p>Left click places a checkpoint, right click places the finish and starts the run. Both
 * are cancelled so the clicks do not also punch or place blocks — the camera is somewhere
 * else entirely and would otherwise be interacting with whatever is in front of it.
 */
@Mixin(Minecraft.class)
public class MinecraftMixin {

	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void neonpk$onLeftClick(CallbackInfoReturnable<Boolean> info) {
		if (Session.get().onMarkClick() || blocked()) {
			info.setReturnValue(false);
		}
	}

	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void neonpk$onRightClick(CallbackInfo info) {
		if (Session.get().onFinishClick() || blocked()) {
			info.cancel();
		}
	}

	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void neonpk$onHoldLeftClick(boolean attacking, CallbackInfo info) {
		// Holding the button down must not start mining through the camera, nor break the
		// course out from under a running plan.
		if (blocked()) {
			info.cancel();
		}
	}

	@Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
	private void neonpk$onPickBlock(CallbackInfo info) {
		if (blocked()) {
			info.cancel();
		}
	}

	/**
	 * Whether a click must not reach the world.
	 *
	 * <p>This covers the whole session, not just freecam. The right click that marks the
	 * finish is normally still held when freecam turns off a frame later, and the game
	 * repeats item use while the button is down — so the bot would place a block into its own
	 * landing before it had taken a step. The plan is computed against the captured world, so
	 * any block placed or broken during a run invalidates it.
	 */
	private static boolean blocked() {
		return Freecam.isEnabled() || Session.get().isBusy();
	}

	@Inject(method = "disconnect*", at = @At("HEAD"))
	private void neonpk$onDisconnect(CallbackInfo info) {
		Session.get().onDisconnect();
	}
}
