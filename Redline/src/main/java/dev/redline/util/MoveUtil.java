package dev.redline.util;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

public final class MoveUtil {
	private MoveUtil() {
	}

	public static boolean hasMovementInput(LocalPlayer player) {
		Input keys = player.input.keyPresses;
		return keys.forward() != keys.backward() || keys.left() != keys.right();
	}

	/**
	 * Unit vector (horizontal) the movement keys point to, relative to the player's yaw — the same
	 * math as vanilla's {@code Entity.getInputVector}. Zero when no keys are held.
	 */
	public static Vec3 inputDirection(LocalPlayer player) {
		Input keys = player.input.keyPresses;
		double forward = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
		double strafe = (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0);
		if (forward == 0 && strafe == 0) {
			return Vec3.ZERO;
		}

		double length = Math.sqrt(forward * forward + strafe * strafe);
		forward /= length;
		strafe /= length;

		double yaw = Math.toRadians(player.getYRot());
		double sin = Math.sin(yaw);
		double cos = Math.cos(yaw);
		return new Vec3(strafe * cos - forward * sin, 0, forward * cos + strafe * sin);
	}

	/** Horizontal speed in blocks per tick. */
	public static double horizontalSpeed(Vec3 movement) {
		return Math.sqrt(movement.x * movement.x + movement.z * movement.z);
	}
}
