package neon.dev.neonpk.client.mixin;

import neon.dev.neonpk.client.command.Commands;
import net.minecraft.client.Minecraft;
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
		if (!Commands.handles(message)) {
			return;
		}

		// Vanilla records the line for the up-arrow history inside handleChatInput, just
		// before sending it, so cancelling the method also loses the history entry. Doing it
		// here keeps the arrow keys working for our commands too — they are long enough to
		// retype that this matters.
		Minecraft minecraft = Minecraft.getInstance();
		if (addToHistory && !message.isBlank() && minecraft.gui != null) {
			minecraft.gui.hud.getChat().addRecentChat(message.trim());
		}

		if (Commands.dispatch(message)) {
			info.cancel();
		}
	}
}
