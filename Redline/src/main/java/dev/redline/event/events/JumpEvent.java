package dev.redline.event.events;

/** The local player just jumped off the ground; its jump velocity is already set (change it here). */
public final class JumpEvent {
	public static final JumpEvent INSTANCE = new JumpEvent();

	private JumpEvent() {
	}
}
