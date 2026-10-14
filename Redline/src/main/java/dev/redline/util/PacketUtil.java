package dev.redline.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;

public final class PacketUtil {
	private static final ThreadLocal<Boolean> SILENT = ThreadLocal.withInitial(() -> false);

	private PacketUtil() {
	}

	/** Sends a packet through the normal pipeline (other modules' {@code PacketEvent.Send} listeners see it). */
	public static void send(Packet<?> packet) {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection != null) {
			connection.send(packet);
		}
	}

	/**
	 * Sends a packet without posting {@code PacketEvent.Send} (use from inside a Send listener to avoid
	 * recursion). It still posts {@code PacketEvent.Sent}, so PacketLogger sees it.
	 */
	public static void sendSilently(Packet<?> packet) {
		SILENT.set(true);
		try {
			send(packet);
		} finally {
			SILENT.set(false);
		}
	}

	public static boolean isSilent() {
		return SILENT.get();
	}

	/** Protocol id of a packet, e.g. {@code move_player_pos} (namespace omitted for vanilla). */
	public static String id(Packet<?> packet) {
		var id = packet.type().id();
		return id.getNamespace().equals("minecraft") ? id.getPath() : id.toString();
	}
}
