package dev.redline.event.events;

import net.minecraft.world.level.material.FluidState;

/**
 * Queried when vanilla asks whether the local player can stand on a fluid — the same check that
 * lets striders walk on lava. Returning {@code true} makes the fluid's surface solid for the player
 * and skips swimming physics.
 */
public final class FluidStandEvent {
	private final FluidState fluid;
	private boolean canStand;

	public FluidStandEvent(FluidState fluid, boolean canStand) {
		this.fluid = fluid;
		this.canStand = canStand;
	}

	public FluidState fluid() {
		return fluid;
	}

	public boolean canStand() {
		return canStand;
	}

	public void setCanStand(boolean canStand) {
		this.canStand = canStand;
	}
}
