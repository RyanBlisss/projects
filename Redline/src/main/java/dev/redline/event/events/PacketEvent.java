package dev.redline.event.events;

import dev.redline.event.Cancellable;
import net.minecraft.network.protocol.Packet;

/**
 * Packet events for the client's own connection only (never the integrated server's side).
 */
public final class PacketEvent {
	private PacketEvent() {
	}

	/**
	 * A packet the client wants to send. Cancel to drop it, or {@link #setPacket} to replace it.
	 * Not posted for packets sent via {@code PacketUtil.sendSilently}.
	 */
	public static final class Send extends Cancellable {
		private Packet<?> packet;

		public Send(Packet<?> packet) {
			this.packet = packet;
		}

		public Packet<?> packet() {
			return packet;
		}

		public void setPacket(Packet<?> packet) {
			this.packet = packet;
		}
	}

	/**
	 * A packet that is actually going to the wire — after every {@link Send} listener ran,
	 * and including silent sends. This is what the server (and its anti-cheat) will see.
	 * May fire off the main thread.
	 */
	public record Sent(Packet<?> packet) {
	}

	/**
	 * A packet received from the server, before vanilla handles it. Cancel to drop it.
	 * <b>Posted on the network thread</b>: only read/modify the packet here, never touch the world.
	 */
	public static final class Receive extends Cancellable {
		private final Packet<?> packet;

		public Receive(Packet<?> packet) {
			this.packet = packet;
		}

		public Packet<?> packet() {
			return packet;
		}
	}
}
