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
		if (Session.get().onMarkClick()) {
			info.setReturnValue(false);
		} else if (Freecam.isEnabled()) {
			info.setReturnValue(false);
		}
	}

	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void neonpk$onRightClick(CallbackInfo info) {
		if (Session.get().onFinishClick() || Freecam.isEnabled()) {
			info.cancel();
		}
	}

	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void neonpk$onHoldLeftClick(boolean attacking, CallbackInfo info) {
		// Holding the button down must not start mining through the camera.
		if (Freecam.isEnabled()) {
			info.cancel();
		}
	}

	@Inject(method = "pickBlockOrEntity", at = @At("HEAD"), cancellable = true)
	private void neonpk$onPickBlock(CallbackInfo info) {
		if (Freecam.isEnabled()) {
			info.cancel();
		}
	}

	@Inject(method = "disconnect*", at = @At("HEAD"))
	private void neonpk$onDisconnect(CallbackInfo info) {
		Session.get().onDisconnect();
	}
}
