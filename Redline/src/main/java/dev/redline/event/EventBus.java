package dev.redline.event;

import dev.redline.Redline;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * Minimal synchronous event bus.
 * <p>
 * Events are dispatched by their <em>exact</em> class (no superclass walking), which keeps
 * {@link #post} to a single map lookup. Listeners run in descending {@link Priority} order.
 * <p>
 * Thread safety: subscribing and posting may happen from any thread. Note that
 * {@link dev.redline.event.events.PacketEvent.Receive} is posted from the network thread.
 */
public final class EventBus {
	private final Map<Class<?>, List<Listener<?>>> listeners = new ConcurrentHashMap<>();
	private volatile BiConsumer<Listener<?>, Throwable> errorObserver;

	/** Also notify {@code observer} when a listener throws (used by the dev test harness). */
	public void observeErrors(BiConsumer<Listener<?>, Throwable> observer) {
		this.errorObserver = observer;
	}

	public void subscribe(Listener<?> listener) {
		List<Listener<?>> list = listeners.computeIfAbsent(listener.type(), type -> new CopyOnWriteArrayList<>());
		synchronized (list) {
			if (list.contains(listener)) {
				return;
			}

			int index = 0;
			while (index < list.size() && list.get(index).priority() >= listener.priority()) {
				index++;
			}
			list.add(index, listener);
		}
	}

	public void unsubscribe(Listener<?> listener) {
		List<Listener<?>> list = listeners.get(listener.type());
		if (list != null) {
			list.remove(listener);
		}
	}

	/**
	 * Delivers {@code event} to every listener of its exact class and returns it, so callers
	 * can inspect cancellation or modified fields afterwards.
	 */
	@SuppressWarnings("unchecked")
	public <E> E post(E event) {
		List<Listener<?>> list = listeners.get(event.getClass());
		if (list == null) {
			return event;
		}

		for (Listener<?> listener : list) {
			try {
				((Listener<E>) listener).handler().accept(event);
			} catch (Throwable t) {
				// One broken module must never crash the game or drop the connection.
				Redline.LOGGER.error("Listener of {} threw on {}", listener.ownerName(), event.getClass().getSimpleName(), t);
				BiConsumer<Listener<?>, Throwable> observer = errorObserver;
				if (observer != null) {
					observer.accept(listener, t);
				}
			}
		}
		return event;
	}
}
