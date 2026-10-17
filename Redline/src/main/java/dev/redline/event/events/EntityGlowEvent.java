package dev.redline.event.events;

import net.minecraft.world.entity.Entity;

/** Whether {@code entity} is drawn with the glowing outline this frame. */
public final class EntityGlowEvent {
	private final Entity entity;
	private boolean glowing;

	public EntityGlowEvent(Entity entity, boolean glowing) {
		this.entity = entity;
		this.glowing = glowing;
	}

	public Entity entity() {
		return entity;
	}

	public boolean glowing() {
		return glowing;
	}

	public void setGlowing(boolean glowing) {
		this.glowing = glowing;
	}
}
