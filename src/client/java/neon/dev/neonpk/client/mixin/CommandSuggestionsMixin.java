package neon.dev.neonpk.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import neon.dev.neonpk.client.command.Commands;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collection;

/**
 * Gives {@code %pk} the same tab-completion the slash commands get.
 *
 * <p>Vanilla only builds a Brigadier tree for lines starting with {@code /}; anything else
 * falls through to a plain word-completion branch fed by
 * {@code ClientPacketListener.getCustomTabSuggestions()} — the player-name completions. That
 * branch already does everything needed: it finds the word under the caret, filters by prefix,
 * draws the popup and handles Tab. So rather than reimplement a suggestion UI, this swaps the
 * candidate list when the line is one of ours and lets vanilla do the rest.
 */
@Mixin(CommandSuggestions.class)
public class CommandSuggestionsMixin {

	@Shadow
	@Final
	private EditBox input;

	@ModifyExpressionValue(
		method = "updateCommandInfo",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/ClientSuggestionProvider;getCustomTabSuggestions()Ljava/util/Collection;"
		)
	)
	private Collection<String> neonpk$suggestOwnCommands(Collection<String> original) {
		String text = this.input.getValue();
		if (!Commands.handles(text)) {
			return original;
		}
		return Commands.completionsFor(text, this.input.getCursorPosition());
	}
}
