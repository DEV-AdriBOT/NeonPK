package neon.dev.neonpk.client.mixin;

import neon.dev.neonpk.client.freecam.FreeCamera;
import neon.dev.neonpk.client.freecam.Freecam;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Points the mouse at the detached camera while freecam is on.
 *
 * <p>{@code MouseHandler.turnPlayer} always calls {@code minecraft.player.turn(...)} — it has
 * no notion of a camera entity at all. Without this the camera is stuck facing one way while
 * the real player silently spins underneath, so leaving freecam dumps you facing somewhere
 * you never chose.
 *
 * <p>Redirecting the call rather than injecting at the head keeps all of vanilla's sensitivity,
 * smoothing and axis-inversion maths, which is the part that has to feel right.
 */
@Mixin(MouseHandler.class)
public class MouseHandlerMixin {

	@Redirect(
		method = "turnPlayer",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V")
	)
	private void neonpk$turnCameraInstead(LocalPlayer player, double yaw, double pitch) {
		FreeCamera camera = Freecam.camera();
		if (Freecam.isEnabled() && camera != null) {
			// The real player keeps the heading it had when freecam started; the executor
			// sets its yaw itself when a plan runs.
			camera.turn(yaw, pitch);
			return;
		}
		player.turn(yaw, pitch);
	}
}
