package dev.redline.module.packet;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;

/** Which outgoing packets lag-style modules (Blink, FakeLag) hold back. */
public enum PacketFilter {
	/** Only position/rotation packets. */
	Movement,
	/** Everything except keep-alive/ping responses and chat. */
	All;

	public boolean holds(Packet<?> packet) {
		if (this == Movement) {
			return packet instanceof ServerboundMovePlayerPacket || packet instanceof ServerboundMoveVehiclePacket;
		}
		// Holding these would time the connection out or block chat, not test movement.
		return !(packet instanceof ServerboundKeepAlivePacket
			|| packet instanceof ServerboundPongPacket
			|| packet instanceof ServerboundChatPacket
			|| packet instanceof ServerboundChatCommandPacket
			|| packet instanceof ServerboundChatCommandSignedPacket);
	}
}
