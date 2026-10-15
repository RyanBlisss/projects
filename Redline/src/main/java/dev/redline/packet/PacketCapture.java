package dev.redline.packet;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.util.PacketUtil;
import net.minecraft.network.protocol.Packet;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Always-on ring buffer of the last {@value #CAPACITY} packets for the menu's packet viewer.
 * Records the same final forms as PacketLogger (outgoing after every module, incoming on arrival,
 * plus what modules held/dropped), so you can play first and inspect afterwards.
 * Chunk/light packets keep only their id — their payloads are large.
 */
public final class PacketCapture {
	public static final int CAPACITY = 2000;

	public record Entry(long time, int tick, boolean outgoing, String id, Packet<?> packet, String note) {
	}

	private final ArrayDeque<Entry> entries = new ArrayDeque<>(CAPACITY);
	private volatile boolean paused;
	private volatile int tick;
	private volatile long version;

	private final AtomicInteger sentThisSecond = new AtomicInteger();
	private final AtomicInteger receivedThisSecond = new AtomicInteger();
	private volatile int sentPerSecond;
	private volatile int receivedPerSecond;
	private long windowStart = System.currentTimeMillis();

	public void init() {
		int priority = Priority.LOWEST - 20;
		Redline.EVENTS.subscribe(new Listener<>(TickEvent.Pre.class, e -> tick++, priority, "PacketCapture"));
		Redline.EVENTS.subscribe(new Listener<>(PacketEvent.Sent.class, e -> record(true, e.packet(), null), priority, "PacketCapture"));
		Redline.EVENTS.subscribe(new Listener<>(PacketEvent.Send.class, e -> {
			if (e.isCancelled()) {
				record(true, e.packet(), "held");
			}
		}, priority, "PacketCapture"));
		Redline.EVENTS.subscribe(new Listener<>(PacketEvent.Receive.class,
			e -> record(false, e.packet(), e.isCancelled() ? "dropped" : null), priority, "PacketCapture"));
	}

	private void record(boolean outgoing, Packet<?> packet, String note) {
		if (note == null) {
			(outgoing ? sentThisSecond : receivedThisSecond).incrementAndGet();
		}
		rollRates();
		if (paused) {
			return;
		}
		String id = PacketUtil.id(packet);
		boolean heavy = id.contains("chunk") || id.contains("light");
		Entry entry = new Entry(System.currentTimeMillis(), tick, outgoing, id, heavy ? null : packet, note);
		synchronized (entries) {
			if (entries.size() == CAPACITY) {
				entries.removeFirst();
			}
			entries.addLast(entry);
			version++;
		}
	}

	private synchronized void rollRates() {
		long now = System.currentTimeMillis();
		if (now - windowStart >= 1000) {
			windowStart = now;
			sentPerSecond = sentThisSecond.getAndSet(0);
			receivedPerSecond = receivedThisSecond.getAndSet(0);
		}
	}

	public List<Entry> snapshot() {
		synchronized (entries) {
			return new ArrayList<>(entries);
		}
	}

	/** Changes whenever an entry is added or cleared — lets views skip re-filtering. */
	public long version() {
		return version;
	}

	public void clear() {
		synchronized (entries) {
			entries.clear();
			version++;
		}
	}

	public boolean isPaused() {
		return paused;
	}

	public void setPaused(boolean paused) {
		this.paused = paused;
	}

	public int sentPerSecond() {
		return sentPerSecond;
	}

	public int receivedPerSecond() {
		return receivedPerSecond;
	}
}
