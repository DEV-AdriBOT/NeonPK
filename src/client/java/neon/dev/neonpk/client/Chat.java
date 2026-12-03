package neon.dev.neonpk.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/** Client-side messages, all prefixed so it is obvious they came from the mod. */
public final class Chat {

	private static final Component PREFIX = Component.literal("[NeonPK] ")
		.withStyle(ChatFormatting.AQUA);

	private Chat() {
	}

	public static void info(String message) {
		send(Component.literal(message).withStyle(ChatFormatting.WHITE));
	}

	public static void good(String message) {
		send(Component.literal(message).withStyle(ChatFormatting.GREEN));
	}

	public static void warn(String message) {
		send(Component.literal(message).withStyle(ChatFormatting.YELLOW));
	}

	public static void error(String message) {
		send(Component.literal(message).withStyle(ChatFormatting.RED));
	}

	/** A line with no prefix, for listings that follow a prefixed heading. */
	public static void line(String message) {
		raw(Component.literal("  " + message).withStyle(ChatFormatting.GRAY));
	}

	public static void send(Component message) {
		raw(Component.empty().append(PREFIX).append(message));
	}

	private static void raw(Component message) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != null) {
			minecraft.player.sendSystemMessage(message);
		}
	}

	/** The one-line status shown above the hotbar while a run is in progress. */
	public static void overlay(String message) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.player != null) {
			minecraft.player.sendOverlayMessage(
				Component.literal(message).withStyle(ChatFormatting.AQUA));
		}
	}
}
