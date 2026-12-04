package neon.dev.neonpk.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import neon.dev.neonpk.client.freecam.Freecam;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Draws the real player while the camera is somewhere else.
 *
 * <p>{@code LevelExtractor.extractVisibleEntities} only renders a {@code LocalPlayer} when it
 * is itself the camera entity:
 *
 * <pre>{@code && (!(entity instanceof LocalPlayer) || camera.entity() == entity)}</pre>
 *
 * <p>That is right for spectating, and wrong for freecam: the whole point of flying the camera
 * away is to look at the course <i>and</i> at where the bot is standing. Reporting "not a
 * LocalPlayer" while freecam is on makes the first half of that test pass, so the player is
 * drawn like any other entity.
 */
@Mixin(LevelExtractor.class)
public class LevelExtractorMixin {

	@ModifyExpressionValue(
		method = "extractVisibleEntities",
		at = @At(value = "INSTANCEOF", target = "Lnet/minecraft/client/player/LocalPlayer;")
	)
	private boolean neonpk$showPlayerInFreecam(boolean isLocalPlayer) {
		return isLocalPlayer && !Freecam.isEnabled();
	}
}
