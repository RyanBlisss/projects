package dev.redline.event.events;

import dev.redline.event.Cancellable;

/** A line the player submitted in the chat screen, before it is sent. Cancel to keep it client-side. */
public final class ChatSendEvent extends Cancellable {
	private final String message;

	public ChatSendEvent(String message) {
		this.message = message;
	}

	public String message() {
		return message;
	}
}
