package neon.dev.neonpk.client.mixin;

import neon.dev.neonpk.client.freecam.FreeCamera;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Snaps the camera's eye height when switching to and from the detached camera, instead of
 * letting it slide there over several frames.
 *
 * <p>From Freecam by hashalite and MattSturgeon (MIT).
 */
@Mixin(Camera.class)
public class CameraMixin {

	@Shadow
	private Entity entity;
	@Shadow
	private float eyeHeightOld;
	@Shadow
	private float eyeHeight;

	@Inject(method = "setEntity", at = @At("HEAD"))
	private void neonpk$onSetEntity(Entity entity, CallbackInfo info) {
		if (entity == null || this.entity == null) {
			return;
		}
		if (entity instanceof FreeCamera || this.entity instanceof FreeCamera) {
			this.eyeHeightOld = this.eyeHeight = entity.getEyeHeight();
		}
	}
}
