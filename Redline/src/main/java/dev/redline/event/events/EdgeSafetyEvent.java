package dev.redline.event.events;

/**
 * Whether the local player should be kept from walking off block edges this tick — the protection
 * vanilla applies while sneaking. Setting it without sneaking is "safe walk".
 */
public final class EdgeSafetyEvent {
	private boolean safe;

	public EdgeSafetyEvent(boolean safe) {
		this.safe = safe;
	}

	public boolean safe() {
		return safe;
	}

	public void setSafe(boolean safe) {
		this.safe = safe;
	}
}
