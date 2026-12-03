package neon.dev.neonpk.client.render;

import neon.dev.neonpk.core.plan.Plan;
import neon.dev.neonpk.core.route.Checkpoint;
import neon.dev.neonpk.core.route.Route;
import neon.dev.neonpk.core.sim.PlayerState;
import net.minecraft.client.Minecraft;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Draws the checkpoints and the planned path in the world.
 *
 * <p>Uses 26.2's gizmo collector, which is emitted once per tick and drawn for that tick's
 * frames, so everything here is re-submitted every tick. Markers are drawn always-on-top:
 * while marking a course in freecam you need to see the checkpoint you placed on the far
 * side of a wall.
 */
public final class RouteRenderer {

	private static final int CHECKPOINT_COLOUR = ARGB.color(255, 80, 220, 255);
	private static final int NEXT_COLOUR = ARGB.color(255, 255, 220, 60);
	private static final int DONE_COLOUR = ARGB.color(255, 90, 200, 90);
	private static final int FINISH_COLOUR = ARGB.color(255, 255, 110, 110);
	private static final int PATH_COLOUR = ARGB.color(220, 120, 255, 160);
	private static final int JUMP_COLOUR = ARGB.color(230, 255, 200, 80);

	private RouteRenderer() {
	}

	/**
	 * Emits everything for this tick.
	 *
	 * @param reached   how many checkpoints the run has already passed
	 * @param plan      the planned route, or null when there is nothing planned yet
	 * @param showPath  whether to draw the tick-by-tick path
	 */
	public static void emit(Minecraft minecraft, Route route, Plan plan, int reached, boolean showPath) {
		if (route.isEmpty() && plan == null) {
			return;
		}

		try (Gizmos.TemporaryCollection ignored = minecraft.collectPerTickGizmos()) {
			drawCheckpoints(route, reached);
			if (plan != null && plan.ok() && showPath) {
				drawPath(plan);
			}
		}
	}

	private static void drawCheckpoints(Route route, int reached) {
		for (int i = 0; i < route.size(); i++) {
			Checkpoint checkpoint = route.get(i);
			boolean last = i == route.size() - 1;
			int colour;
			if (i < reached) {
				colour = DONE_COLOUR;
			} else if (i == reached) {
				colour = NEXT_COLOUR;
			} else {
				colour = last ? FINISH_COLOUR : CHECKPOINT_COLOUR;
			}

			// A flat plate on the block's surface rather than a full cube, so it reads as
			// "land here" instead of hiding the block itself.
			AABB plate = new AABB(
				checkpoint.blockX() + 0.08,
				checkpoint.surfaceY(),
				checkpoint.blockZ() + 0.08,
				checkpoint.blockX() + 0.92,
				checkpoint.surfaceY() + 0.06,
				checkpoint.blockZ() + 0.92
			);
			Gizmos.cuboid(plate, GizmoStyle.strokeAndFill(colour, 2.0F, ARGB.color(60, colour)))
				.setAlwaysOnTop();

			Gizmos.billboardText(
				last ? "finish" : String.valueOf(i + 1),
				new Vec3(checkpoint.blockX() + 0.5, checkpoint.surfaceY() + 0.6, checkpoint.blockZ() + 0.5),
				net.minecraft.gizmos.TextGizmo.Style.forColorAndCentered(colour)
			).setAlwaysOnTop();
		}
	}

	private static void drawPath(Plan plan) {
		var states = plan.states();
		for (int i = 1; i < states.size(); i++) {
			PlayerState from = states.get(i - 1);
			PlayerState to = states.get(i);
			// Airborne segments are coloured differently, which makes it obvious at a glance
			// where the plan intends to jump.
			int colour = to.onGround ? PATH_COLOUR : JUMP_COLOUR;
			Gizmos.line(
				new Vec3(from.x, from.y + 0.1, from.z),
				new Vec3(to.x, to.y + 0.1, to.z),
				colour,
				2.0F
			);
		}
	}

	/** Highlights the block the camera is pointing at while marking a route. */
	public static void emitAimedBlock(Minecraft minecraft, int x, int y, double surfaceY, int z) {
		try (Gizmos.TemporaryCollection ignored = minecraft.collectPerTickGizmos()) {
			AABB box = new AABB(x, surfaceY, z, x + 1.0, surfaceY + 0.04, z + 1.0);
			Gizmos.cuboid(box, GizmoStyle.stroke(ARGB.color(255, 255, 255, 255), 1.5F));
		}
	}
}
