package dev.redline.event.events;

/**
 * Client tick (20/s at normal game speed, scaled by the Timer module).
 * Only posted while in a world, so {@code mc.player} and {@code mc.level} are non-null.
 */
public final class TickEvent {
	private TickEvent() {
	}

	/** Before vanilla runs the tick (input, player movement, packet sends). */
	public static final class Pre {
		public static final Pre INSTANCE = new Pre();

		private Pre() {
		}
	}

	/** Every client tick, in a world or not (menus, loading). Rarely what a module wants. */
	public static final class Any {
		public static final Any INSTANCE = new Any();

		private Any() {
		}
	}

	/** After vanilla finished the tick. */
	public static final class Post {
		public static final Post INSTANCE = new Post();

		private Post() {
		}
	}
}
