package dev.redline.event;

import java.util.function.Consumer;

/**
 * A handler for one event type. Identity-based equality, so the same handler can be
 * subscribed and unsubscribed repeatedly (modules do this on every toggle).
 *
 * @param owner used only for error messages, may be {@code null}
 */
public record Listener<E>(Class<E> type, Consumer<E> handler, int priority, Object owner) {
	public String ownerName() {
		return owner == null ? "<anonymous>" : owner.toString();
	}

	@Override
	public boolean equals(Object o) {
		return this == o;
	}

	@Override
	public int hashCode() {
		return System.identityHashCode(this);
	}
}
