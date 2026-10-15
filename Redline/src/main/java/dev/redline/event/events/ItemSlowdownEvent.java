package dev.redline.event.events;

/**
 * Item-use slowdown for the local player. In 26.3 it comes from the used item's {@code use_effects}
 * component: {@code speed} scales movement input (0.2 for eating, bows, shields), and {@code stopsSprint}
 * is whether using it ends sprinting.
 */
public final class ItemSlowdownEvent {
	private float speed;
	private boolean stopsSprint;

	public ItemSlowdownEvent(float speed, boolean stopsSprint) {
		this.speed = speed;
		this.stopsSprint = stopsSprint;
	}

	public float speed() {
		return speed;
	}

	public void setSpeed(float speed) {
		this.speed = speed;
	}

	public boolean stopsSprint() {
		return stopsSprint;
	}

	public void setStopsSprint(boolean stopsSprint) {
		this.stopsSprint = stopsSprint;
	}
}
