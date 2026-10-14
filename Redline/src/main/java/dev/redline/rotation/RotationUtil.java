package dev.redline.rotation;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class RotationUtil {
	private RotationUtil() {
	}

	/** Rotation that looks from {@code from} at {@code to}. */
	public static Rotation toward(Vec3 from, Vec3 to) {
		double dx = to.x - from.x;
		double dy = to.y - from.y;
		double dz = to.z - from.z;
		float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
		float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
		return new Rotation(yaw, Mth.clamp(pitch, -90f, 90f));
	}

	/**
	 * Re-expresses {@code to} so its yaw is the nearest equivalent angle to {@code from}'s, then limits
	 * each axis to {@code maxStep} degrees (0 = no limit). Keeps yaw continuous like real mouse input.
	 */
	public static Rotation step(Rotation from, Rotation to, float maxStep) {
		float dYaw = Mth.wrapDegrees(to.yaw() - from.yaw());
		float dPitch = to.pitch() - from.pitch();
		if (maxStep > 0) {
			dYaw = Mth.clamp(dYaw, -maxStep, maxStep);
			dPitch = Mth.clamp(dPitch, -maxStep, maxStep);
		}
		return new Rotation(from.yaw() + dYaw, Mth.clamp(from.pitch() + dPitch, -90f, 90f));
	}

	/**
	 * Snaps the change from {@code from} to {@code to} onto the grid real mouse input produces at the
	 * current sensitivity (vanilla: {@code (s·0.6+0.2)³ · 8 · 0.15} degrees per mouse count).
	 * Aim checks that look for "impossible" fractional deltas won't see any.
	 */
	public static Rotation snapToMouseGrid(Rotation from, Rotation to) {
		double s = Minecraft.getInstance().options.sensitivity().get() * 0.6 + 0.2;
		float grid = (float) (s * s * s * 8.0 * 0.15);
		float dYaw = Math.round((to.yaw() - from.yaw()) / grid) * grid;
		float dPitch = Math.round((to.pitch() - from.pitch()) / grid) * grid;
		return new Rotation(from.yaw() + dYaw, Mth.clamp(from.pitch() + dPitch, -90f, 90f));
	}

	/** Unit look vector, same math as {@code Entity.calculateViewVector}. */
	public static Vec3 direction(Rotation rotation) {
		float pitch = rotation.pitch() * Mth.DEG_TO_RAD;
		float yaw = -rotation.yaw() * Mth.DEG_TO_RAD;
		float cosPitch = Mth.cos(pitch);
		return new Vec3(Mth.sin(yaw) * cosPitch, -Mth.sin(pitch), Mth.cos(yaw) * cosPitch);
	}

	/** Whether a ray from {@code eye} along {@code rotation} hits {@code box} within {@code range}. */
	public static boolean hits(Vec3 eye, Rotation rotation, AABB box, double range) {
		return box.contains(eye) || box.clip(eye, eye.add(direction(rotation).scale(range))).isPresent();
	}

	/** Point of {@code box} closest to {@code point}. */
	public static Vec3 closestPoint(AABB box, Vec3 point) {
		return new Vec3(
			Mth.clamp(point.x, box.minX, box.maxX),
			Mth.clamp(point.y, box.minY, box.maxY),
			Mth.clamp(point.z, box.minZ, box.maxZ));
	}

	/** Absolute angular distance between two rotations, in degrees. */
	public static float angle(Rotation a, Rotation b) {
		float dYaw = Math.abs(Mth.wrapDegrees(a.yaw() - b.yaw()));
		float dPitch = Math.abs(a.pitch() - b.pitch());
		return (float) Math.sqrt(dYaw * dYaw + dPitch * dPitch);
	}
}
