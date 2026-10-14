package dev.redline.event.events;

/**
 * Posted every tick inside {@code LocalPlayer.aiStep}, after vanilla processed input and sprint
 * logic but right before physics ({@code travel}/{@code move}) run.
 * <p>
 * This is the place to set sprinting, abilities or velocity: changes here apply to this tick's
 * movement, and are what the movement packet (sent later in the tick) reflects.
 */
public final class PlayerUpdateEvent {
	public static final PlayerUpdateEvent INSTANCE = new PlayerUpdateEvent();

	private PlayerUpdateEvent() {
	}
}
