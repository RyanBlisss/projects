package dev.redline.module.movement;

import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MovePackets;
import dev.redline.util.PacketUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

/**
 * The server applies fall damage from its own fall distance, which it resets whenever a movement
 * packet claims {@code onGround = true}. Both modes exploit that; they differ in what the server sees.
 */
public final class NoFall extends Module {
	public enum Mode { Spoof, Packet }

	private final EnumSetting<Mode> mode = choice("Mode",
		"Spoof: flag every movement packet as on-ground once falling. Packet: send one extra on-ground packet per fall interval",
		Mode.Spoof);
	private final NumberSetting distance = number("Distance",
		"Spoof: fall distance before spoofing starts. Packet: blocks fallen between packets (vanilla damage starts above 3.00)",
		2.00, 0.00, 20.00, 0.05);

	/** Client fall distance at the last extra packet (Packet mode). */
	private double lastPacketFall;

	public NoFall() {
		super("NoFall", "Prevents fall damage", Category.Movement, Style.Blatant);
		on(PacketEvent.Send.class, this::onSend);
		// Post-tick: the tick's own movement packet has already been sent.
		on(TickEvent.Post.class, e -> onTickEnd(mc.player));
	}

	@Override
	protected void onEnable() {
		lastPacketFall = 0;
	}

	private boolean canApply(LocalPlayer player) {
		// Spoofing ground while gliding would stop the elytra server-side.
		return player != null && !player.isFallFlying() && !player.getAbilities().flying;
	}

	private void onSend(PacketEvent.Send event) {
		LocalPlayer player = mc.player;
		if (!mode.is(Mode.Spoof) || !canApply(player)) {
			return;
		}
		if (event.packet() instanceof ServerboundMovePlayerPacket move && !move.isOnGround() && player.fallDistance >= distance.getDouble()) {
			event.setPacket(MovePackets.withOnGround(move, true));
		}
	}

	private void onTickEnd(LocalPlayer player) {
		if (!mode.is(Mode.Packet) || !canApply(player)) {
			return;
		}
		if (player.fallDistance < lastPacketFall) {
			lastPacketFall = 0; // landed or reset
		}
		if (player.fallDistance - lastPacketFall >= Math.max(distance.getDouble(), 0.05)) {
			PacketUtil.send(new ServerboundMovePlayerPacket.StatusOnly(true, player.horizontalCollision));
			lastPacketFall = player.fallDistance;
		}
	}

	@Override
	public String hudInfo() {
		return mode.display();
	}
}
