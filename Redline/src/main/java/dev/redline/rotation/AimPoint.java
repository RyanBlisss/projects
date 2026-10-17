package dev.redline.rotation;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Where on a hitbox to aim. Every point is kept {@code margin} blocks inside the box, so the ray can't graze off it. */
public enum AimPoint {
	/** The spot inside the hitbox closest to where you're already looking: the smallest turn that lands on it. */
	Best,
	/** The point of the hitbox closest to your eyes. */
	Nearest,
	Center,
	Head,
	Chest,
	Legs;

	public Vec3 on(AABB box, Vec3 eye, Rotation view, double margin) {
		AABB inner = inset(box, margin);
		double cx = (inner.minX + inner.maxX) / 2;
		double cz = (inner.minZ + inner.maxZ) / 2;
		double height = inner.maxY - inner.minY;
		return switch (this) {
			case Best -> {
				// The point on your view ray nearest the box's center, pulled into the box.
				Vec3 dir = RotationUtil.direction(view);
				double t = Math.max(0, box.getCenter().subtract(eye).dot(dir));
				yield RotationUtil.closestPoint(inner, eye.add(dir.scale(t)));
			}
			case Nearest -> RotationUtil.closestPoint(inner, eye);
			case Center -> inner.getCenter();
			case Head -> new Vec3(cx, inner.maxY - Math.min(0.15, height / 2), cz);
			case Chest -> new Vec3(cx, inner.minY + height * 0.70, cz);
			case Legs -> new Vec3(cx, inner.minY + height * 0.25, cz);
		};
	}

	/** Shrinks the box by {@code margin} on every side, never past its middle. */
	private static AABB inset(AABB box, double margin) {
		double mx = Math.min(margin, box.getXsize() / 2 - 0.01);
		double my = Math.min(margin, box.getYsize() / 2 - 0.01);
		double mz = Math.min(margin, box.getZsize() / 2 - 0.01);
		return box.deflate(Math.max(0, mx), Math.max(0, my), Math.max(0, mz));
	}
}
