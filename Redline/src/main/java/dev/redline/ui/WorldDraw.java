package dev.redline.ui;

import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.Vec3;

/** World-space shapes on top of vanilla's gizmos (which draw circles with only a handful of segments). */
public final class WorldDraw {
	private WorldDraw() {
	}

	/** A flat, smooth circle around {@code center} on the horizontal plane. */
	public static void circle(Vec3 center, double radius, int color, float width, int segments) {
		Vec3 previous = null;
		for (int i = 0; i <= segments; i++) {
			double angle = Math.PI * 2 * i / segments;
			Vec3 point = center.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
			if (previous != null) {
				Gizmos.line(previous, point, color, width);
			}
			previous = point;
		}
	}
}
