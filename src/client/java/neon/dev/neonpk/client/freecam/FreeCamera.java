package neon.dev.neonpk.client.freecam;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.Vec2;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * The detached camera: a client-only fake player that flies around while the real player
 * stands still.
 *
 * <p>Adapted from Freecam by hashalite and MattSturgeon (MIT), trimmed to what marking a
 * route needs and updated for 26.2's input API.
 * <a href="https://github.com/MinecraftFreecam/Freecam">github.com/MinecraftFreecam/Freecam</a>
 */
public final class FreeCamera extends AbstractClientPlayer {

	/** An id far outside anything the server will send, so it cannot collide. */
	public static final int ENTITY_ID = -31500;

	private static final Minecraft MC = Minecraft.getInstance();

	private final KeyboardInput keyboardInput;

	private float yBob;
	private float xBob;
	private float yBobO;
	private float xBobO;

	public FreeCamera() {
		super(MC.level, new GameProfile(UUID.randomUUID(), "NeonPKCamera"));

		setId(ENTITY_ID);
		setPose(Pose.SWIMMING);
		getAbilities().flying = true;
		// Fly through blocks: the whole point is to look at the course from anywhere.
		noPhysics = true;
		setInvisible(true);
		keyboardInput = new KeyboardInput(MC.options);
	}

	@Override
	public void tick() {
		keyboardInput.tick();
		applyMotion();
		super.tick();
	}

	public void applyPosition(FreecamPosition position) {
		snapTo(position.x, position.y, position.z, position.yaw, position.pitch);
		xBob = getXRot();
		yBob = getYRot();
		// Without this the camera lurches on the first frame after entering freecam.
		xBobO = xBob;
		yBobO = yBob;
	}

	@Override
	public void copyPosition(@NotNull Entity entity) {
		applyPosition(new FreecamPosition(entity));
	}

	public void spawn() {
		((ClientLevel) level()).addEntity(this);
	}

	public void despawn() {
		((ClientLevel) level()).removeEntity(getId(), RemovalReason.DISCARDED);
	}

	/** Flat, direct flight: velocity straight from the keys, no acceleration or gravity. */
	private void applyMotion() {
		getAbilities().flying = true;
		setOnGround(false);
		Motion.apply(this, Freecam.horizontalSpeed(), Freecam.verticalSpeed());
	}

	// ----------------------------------------------------- behave like a camera

	/** No fall damage sound when the camera drifts into the floor. */
	@Override
	protected void checkFallDamage(double heightDifference, boolean onGround,
	                               @NotNull BlockState landedState, @NotNull BlockPos landedPosition) {
	}

	/** Ladders and vines must not slow the camera down. */
	@Override
	public boolean onClimbable() {
		return false;
	}

	/** Neither must water. */
	@Override
	public boolean isInWater() {
		return false;
	}

	@Override
	public boolean canCollideWith(@NotNull Entity other) {
		return false;
	}

	@Override
	public void setPose(@NotNull Pose pose) {
		super.setPose(Pose.SWIMMING);
	}

	@Override
	public @NotNull PushReaction getPistonPushReaction() {
		return PushReaction.IGNORE;
	}

	@Override
	public float getViewXRot(float partialTick) {
		return getXRot();
	}

	@Override
	public float getViewYRot(float partialTick) {
		return getYRot();
	}

	@Override
	public boolean isEffectiveAi() {
		return true;
	}

	@Override
	public boolean canSimulateMovement() {
		return true;
	}

	@Override
	protected void applyInput() {
		Vec2 moveVector = keyboardInput.getMoveVector();
		if (moveVector.lengthSquared() != 0.0F) {
			moveVector = moveVector.scale(0.98F);
		}
		xxa = moveVector.x;
		zza = moveVector.y;
		jumping = keyboardInput.keyPresses.jump();
		setSprinting(MC.options.keySprint.isDown() && keyboardInput.keyPresses.forward());

		yBobO = yBob;
		xBobO = xBob;
		xBob += (getXRot() - xBob) * 0.5F;
		yBob += (getYRot() - yBob) * 0.5F;
	}

	// ------------------------------------------------------------ key readers

	public boolean isForwardKeyDown() {
		return keyboardInput.keyPresses.forward();
	}

	public boolean isBackwardKeyDown() {
		return keyboardInput.keyPresses.backward();
	}

	public boolean isLeftKeyDown() {
		return keyboardInput.keyPresses.left();
	}

	public boolean isRightKeyDown() {
		return keyboardInput.keyPresses.right();
	}

	public boolean isJumpKeyDown() {
		return keyboardInput.keyPresses.jump();
	}

	public boolean isSneakKeyDown() {
		return keyboardInput.keyPresses.shift();
	}

	public float xBob() {
		return xBob;
	}

	public float yBob() {
		return yBob;
	}

	public float xBobO() {
		return xBobO;
	}

	public float yBobO() {
		return yBobO;
	}
}
