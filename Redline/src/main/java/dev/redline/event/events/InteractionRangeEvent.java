package dev.redline.event.events;

/**
 * Queried whenever the local player's interaction range is needed (crosshair picking, block
 * breaking/placing checks). Vanilla: 3.0 for entities, 4.5 for blocks (survival).
 */
public final class InteractionRangeEvent {
	public enum Type { Entity, Block }

	private final Type type;
	private double range;

	public InteractionRangeEvent(Type type, double range) {
		this.type = type;
		this.range = range;
	}

	public Type type() {
		return type;
	}

	public double range() {
		return range;
	}

	public void setRange(double range) {
		this.range = range;
	}
}
