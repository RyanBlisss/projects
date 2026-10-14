package dev.redline.event.events;

import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

/**
 * The local player is about to move by {@link #movement()} (before collisions resolve it).
 * Only posted for self-movement ({@link MoverType#SELF}); pistons, shulkers etc. are left alone.
 * <p>
 * Replacing the vector changes exactly how far the player travels this tick, which makes it the
 * precise lever for speed tests: a multiplier here is a multiplier on blocks per tick.
 */
public final class PlayerMoveEvent {
	private Vec3 movement;

	public PlayerMoveEvent(Vec3 movement) {
		this.movement = movement;
	}

	public Vec3 movement() {
		return movement;
	}

	public void setMovement(Vec3 movement) {
		this.movement = movement;
	}

	public void setMovement(double x, double y, double z) {
		this.movement = new Vec3(x, y, z);
	}
}
