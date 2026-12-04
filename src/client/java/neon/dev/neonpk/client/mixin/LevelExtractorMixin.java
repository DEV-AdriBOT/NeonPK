package neon.dev.neonpk.client.mixin;

import com.llamalad7.mixinextras.expression.Definition;
import com.llamalad7.mixinextras.expression.Expression;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import neon.dev.neonpk.client.freecam.Freecam;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Draws the real player while the camera is somewhere else.
 *
 * <p>{@code LevelExtractor.extractVisibleEntities} renders a {@code LocalPlayer} only when it
 * is itself the camera entity:
 *
 * <pre>{@code && (!(entity instanceof LocalPlayer) || camera.entity() == entity)}</pre>
 *
 * <p>That is right for spectating and wrong for freecam: the point of flying the camera away
 * is to see the course <i>and</i> where the bot is standing in it. Answering "not a
 * LocalPlayer" while freecam is on satisfies the first half of the test, so the player is
 * drawn like any other entity.
 *
 * <p>Targeted with a MixinExtras expression rather than a plain injection point because
 * {@code instanceof} is not something vanilla Mixin can address: {@code INSTANCEOF} is not an
 * injection point specifier, and the surrounding {@code camera.entity()} calls appear four
 * times in the same condition, so matching by ordinal would be guesswork that breaks on the
 * next recompile.
 */
@Mixin(LevelExtractor.class)
public class LevelExtractorMixin {

	@Definition(id = "LocalPlayer", type = LocalPlayer.class)
	@Expression("? instanceof LocalPlayer")
	@ModifyExpressionValue(method = "extractVisibleEntities", at = @At("MIXINEXTRAS:EXPRESSION"))
	private boolean neonpk$showPlayerInFreecam(boolean isLocalPlayer) {
		return isLocalPlayer && !Freecam.isEnabled();
	}
}
