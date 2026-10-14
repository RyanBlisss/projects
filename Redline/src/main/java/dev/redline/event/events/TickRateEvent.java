package dev.redline.event.events;

/**
 * Queried each frame for how many real milliseconds one client tick lasts (vanilla 50 ms = 20 TPS,
 * or the server's /tick rate). Lowering it makes the client simulate — and send packets — faster.
 */
public final class TickRateEvent {
	private float millisPerTick;

	public TickRateEvent(float millisPerTick) {
		this.millisPerTick = millisPerTick;
	}

	public float millisPerTick() {
		return millisPerTick;
	}

	public void setMillisPerTick(float millisPerTick) {
		this.millisPerTick = millisPerTick;
	}
}
