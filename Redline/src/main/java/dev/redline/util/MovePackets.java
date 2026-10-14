package dev.redline.util;

import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

/** Helpers for rebuilding movement packets (their fields are final). */
public final class MovePackets {
	private MovePackets() {
	}

	/** A copy of {@code packet} (same subtype) with a different onGround flag. */
	public static ServerboundMovePlayerPacket withOnGround(ServerboundMovePlayerPacket packet, boolean onGround) {
		boolean collision = packet.horizontalCollision();
		double x = packet.getX(0), y = packet.getY(0), z = packet.getZ(0);
		float yRot = packet.getYRot(0), xRot = packet.getXRot(0);

		return switch (packet) {
			case ServerboundMovePlayerPacket.PosRot _ -> new ServerboundMovePlayerPacket.PosRot(x, y, z, yRot, xRot, onGround, collision);
			case ServerboundMovePlayerPacket.Pos _ -> new ServerboundMovePlayerPacket.Pos(x, y, z, onGround, collision);
			case ServerboundMovePlayerPacket.Rot _ -> new ServerboundMovePlayerPacket.Rot(yRot, xRot, onGround, collision);
			default -> new ServerboundMovePlayerPacket.StatusOnly(onGround, collision);
		};
	}
}
