package dev.redline.event;

/** Listener priorities. Higher runs first. Any int is allowed; these are just named anchors. */
public final class Priority {
	public static final int HIGHEST = 200;
	public static final int HIGH = 100;
	public static final int NORMAL = 0;
	public static final int LOW = -100;
	/** Runs last — use for observers (e.g. PacketLogger) that should see the final outcome. */
	public static final int LOWEST = -200;

	private Priority() {
	}
}
