package dev.redline.module.movement;

import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Jumps for you at the last moment before you'd walk off a block edge — perfect parkour timing. */
public final class Parkour extends Module {
	private final NumberSetting lookahead = number("Lookahead", "How many ticks of movement ahead to check for the edge", 1.0, 0.2, 3.0, 0.1);

	public Parkour() {
		super("Parkour", "Jumps at block edges", Category.Movement, Style.Ghost);
		on(PlayerUpdateEvent.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		if (!player.onGround() || player.isShiftKeyDown() || !MoveUtil.hasMovementInput(player)) {
			return;
		}
		Vec3 v = player.getDeltaMovement();
		double k = lookahead.getDouble();
		AABB ahead = player.getBoundingBox().move(v.x * k, -0.6, v.z * k);
		if (mc.level.noCollision(player, ahead)) {
			player.jumpFromGround();
		}
	}

	@Override
	public String hudInfo() {
		return lookahead.display();
	}
}
