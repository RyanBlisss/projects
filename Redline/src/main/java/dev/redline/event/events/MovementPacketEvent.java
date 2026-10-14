package dev.redline.event.events;

/**
 * Brackets {@code LocalPlayer.sendChanges()}, where the tick's movement/rotation packet is built
 * from the player's current state. State changed in {@link Pre} and undone in {@link Post} is seen
 * by the server but not by the local camera — the basis of silent rotations.
 */
public final class MovementPacketEvent {
	private MovementPacketEvent() {
	}

	public static final class Pre {
		public static final Pre INSTANCE = new Pre();

		private Pre() {
		}
	}

	public static final class Post {
		public static final Post INSTANCE = new Post();

		private Post() {
		}
	}
}
