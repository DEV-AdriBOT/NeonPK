package neon.dev.neonpk.client.freecam;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * A camera position with its three basis vectors, so the camera can be moved relative to
 * where it is looking.
 *
 * <p>Adapted from Freecam by hashalite and MattSturgeon (MIT), which in turn mirrors the
 * maths in {@code net.minecraft.client.Camera}.
 * <a href="https://github.com/MinecraftFreecam/Freecam">github.com/MinecraftFreecam/Freecam</a>
 */
public final class FreecamPosition {

	public double x;
	public double y;
	public double z;
	public float pitch;
	public float yaw;

	private final Quaternionf rotation = new Quaternionf(0.0F, 0.0F, 0.0F, 1.0F);
	private final Vector3f verticalPlane = new Vector3f(0.0F, 1.0F, 0.0F);
	private final Vector3f diagonalPlane = new Vector3f(1.0F, 0.0F, 0.0F);
	private final Vector3f horizontalPlane = new Vector3f(0.0F, 0.0F, 1.0F);

	public FreecamPosition(Entity entity) {
		x = entity.getX();
		y = swimmingY(entity);
		z = entity.getZ();
		setRotation(entity.getYRot(), entity.getXRot());
	}

	public void setRotation(float yaw, float pitch) {
		this.pitch = pitch;
		this.yaw = yaw;

		rotation.rotationYXZ(-yaw * ((float) Math.PI / 180), pitch * ((float) Math.PI / 180), 0.0F);

		horizontalPlane.set(0.0F, 0.0F, 1.0F);
		verticalPlane.set(0.0F, 1.0F, 0.0F);
		diagonalPlane.set(1.0F, 0.0F, 0.0F);

		horizontalPlane.rotate(rotation);
		verticalPlane.rotate(rotation);
		diagonalPlane.rotate(rotation);
	}

	/** The camera entity is always in the swimming pose, so its eye height is consistent. */
	private static double swimmingY(Entity entity) {
		if (entity.getPose() == Pose.SWIMMING) {
			return entity.getY();
		}
		return entity.getY() - entity.getEyeHeight(Pose.SWIMMING) + entity.getEyeHeight(entity.getPose());
	}
}
