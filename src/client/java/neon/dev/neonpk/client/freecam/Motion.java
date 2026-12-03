package neon.dev.neonpk.client.freecam;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Direct, unaccelerated camera flight: the keys set the velocity outright.
 *
 * <p>Adapted from Freecam by hashalite and MattSturgeon (MIT).
 */
final class Motion {

	private static final double DIAGONAL = Mth.sin((float) Math.toRadians(45));

	private Motion() {
	}

	static void apply(FreeCamera camera, double horizontalSpeed, double verticalSpeed) {
		float yaw = camera.getYRot();
		Vec3 forward = Vec3.directionFromRotation(0, yaw);
		Vec3 side = Vec3.directionFromRotation(0, yaw + 90);

		double speed = horizontalSpeed * (camera.isSprinting() ? 1.5 : 1.0);
		double velocityX = 0.0;
		double velocityY = 0.0;
		double velocityZ = 0.0;

		boolean straight = false;
		if (camera.isForwardKeyDown()) {
			velocityX += forward.x * speed;
			velocityZ += forward.z * speed;
			straight = true;
		}
		if (camera.isBackwardKeyDown()) {
			velocityX -= forward.x * speed;
			velocityZ -= forward.z * speed;
			straight = true;
		}

		boolean strafing = false;
		if (camera.isRightKeyDown()) {
			velocityX += side.x * speed;
			velocityZ += side.z * speed;
			strafing = true;
		}
		if (camera.isLeftKeyDown()) {
			velocityX -= side.x * speed;
			velocityZ -= side.z * speed;
			strafing = true;
		}

		if (straight && strafing) {
			velocityX *= DIAGONAL;
			velocityZ *= DIAGONAL;
		}

		if (camera.isJumpKeyDown()) {
			velocityY += verticalSpeed;
		}
		if (camera.isSneakKeyDown()) {
			velocityY -= verticalSpeed;
		}

		camera.setDeltaMovement(velocityX, velocityY, velocityZ);
	}
}
