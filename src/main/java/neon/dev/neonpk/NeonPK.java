package neon.dev.neonpk;

import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Common entry point.
 *
 * <p>NeonPK is entirely client-side — it plans and presses keys, it does not change the
 * world — so there is nothing to do here. The simulator, planner and trainer live in
 * {@code neon.dev.neonpk.core} and deliberately have no Minecraft dependency at all, which
 * is why they sit in this source set: they can be unit tested and trained without the game.
 */
public class NeonPK implements ModInitializer {

	public static final String MOD_ID = "neonpk";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
