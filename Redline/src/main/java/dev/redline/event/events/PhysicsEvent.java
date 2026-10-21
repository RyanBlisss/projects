package dev.redline.event.events;

/** Brackets the local player's physics step ({@code super.aiStep()}: travel, jump, move) inside {@code LocalPlayer.aiStep}. */
public final class PhysicsEvent {
	private PhysicsEvent() {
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
