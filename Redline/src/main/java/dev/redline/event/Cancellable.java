package dev.redline.event;

/** Base for events whose underlying action can be prevented. Cancelling does not stop propagation. */
public abstract class Cancellable {
	private volatile boolean cancelled;

	public void cancel() {
		cancelled = true;
	}

	public void setCancelled(boolean cancelled) {
		this.cancelled = cancelled;
	}

	public boolean isCancelled() {
		return cancelled;
	}
}
