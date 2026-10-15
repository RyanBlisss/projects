package dev.redline.module.movement;

import dev.redline.event.Priority;
import dev.redline.event.events.PlayerMoveEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;

/**
 * Moves through walls.
 * <ul>
 *   <li><b>Clip</b>: when you walk into a wall, jumps you {@code Distance} blocks forward if there's
 *   room on the other side — one position packet straight through the wall.</li>
 *   <li><b>NoClip</b>: disables collisions client-side (like spectator) and moves at exact speeds;
 *   every movement packet then reports you inside blocks.</li>
 * </ul>
 * Vanilla servers re-simulate moves with collisions, so expect rubber-banding without an exploit —
 * the point is to see how (and how fast) each check reacts.
 */
public final class Phase extends Module {
	public enum Mode { Clip, NoClip }

	private final EnumSetting<Mode> mode = choice("Mode", "Clip: hop through walls you walk into. NoClip: no collisions", Mode.Clip);
	private final NumberSetting distance = when(() -> mode.is(Mode.Clip), number("Distance", "Blocks to clip forward", 1.0, 0.1, 10.0, 0.1));
	private final NumberSetting cooldown = when(() -> mode.is(Mode.Clip), number("Cooldown", "Ticks between clips", 10, 0, 100, 1));
	private final NumberSetting speed = when(() -> mode.is(Mode.NoClip), number("Speed", "NoClip horizontal speed, blocks/tick", 0.30, 0.01, 5.00, 0.01));
	private final NumberSetting verticalSpeed = when(() -> mode.is(Mode.NoClip), number("VerticalSpeed", "NoClip up/down speed, blocks/tick", 0.30, 0.00, 5.00, 0.01));

	private int wait;

	public Phase() {
		super("Phase", "Move through walls", Category.Movement, Style.Blatant);
		on(PlayerUpdateEvent.class, e -> update(mc.player));
		on(PlayerMoveEvent.class, this::onMove, Priority.HIGH);
	}

	@Override
	protected void onDisable() {
		if (mc.player != null) {
			mc.player.noPhysics = mc.player.isSpectator();
		}
	}

	private void update(LocalPlayer player) {
		if (mode.is(Mode.NoClip)) {
			player.noPhysics = true; // vanilla resets this every tick in Player.tick
			player.setDeltaMovement(Vec3.ZERO);
			return;
		}

		if (wait-- > 0 || !player.horizontalCollision || !player.input.hasForwardImpulse()) {
			return;
		}
		double yaw = Math.toRadians(player.getYRot());
		Vec3 offset = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw)).scale(distance.getDouble());
		if (mc.level.noCollision(player, player.getBoundingBox().move(offset))) {
			player.setPos(player.position().add(offset));
			wait = cooldown.getInt();
		}
	}

	private void onMove(PlayerMoveEvent event) {
		if (!mode.is(Mode.NoClip)) {
			return;
		}
		LocalPlayer player = mc.player;
		Vec3 dir = MoveUtil.inputDirection(player).scale(speed.getDouble());
		Input keys = player.input.keyPresses;
		double y = (keys.jump() ? verticalSpeed.getDouble() : 0) - (keys.shift() ? verticalSpeed.getDouble() : 0);
		event.setMovement(dir.x, y, dir.z);
	}

	@Override
	public String hudInfo() {
		return mode.is(Mode.Clip) ? "Clip " + distance.display() : "NoClip";
	}
}
