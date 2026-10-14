package dev.redline.event.events;

/** Queried when the local player's step height is needed. Vanilla default is 0.6 blocks. */
public final class StepHeightEvent {
	private float height;

	public StepHeightEvent(float height) {
		this.height = height;
	}

	public float height() {
		return height;
	}

	public void setHeight(float height) {
		this.height = height;
	}
}
