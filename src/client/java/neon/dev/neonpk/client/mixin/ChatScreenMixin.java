package neon.dev.neonpk.client.mixin;

import neon.dev.neonpk.client.command.Commands;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Catches {@code %} commands as the chat box is submitted.
 *
 * <p>Intercepting here rather than at the packet means the line never reaches the server:
 * on a multiplayer server a stray {@code %pk start} would otherwise show up in public chat.
 */
@Mixin(ChatScreen.class)
public class ChatScreenMixin {

	@Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
	private void neonpk$interceptCommand(String message, boolean addToHistory, CallbackInfo info) {
		if (Commands.handles(message) && Commands.dispatch(message)) {
			info.cancel();
		}
	}
}
