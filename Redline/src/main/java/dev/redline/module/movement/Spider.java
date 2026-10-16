package dev.redline.module.movement;

import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Climbs walls: while you walk into one, you move up at {@code ClimbSpeed} (a ladder is 0.20). */
public final class Spider extends Module {
	private final NumberSetting climbSpeed = number("ClimbSpeed", "Upward speed against a wall, blocks/tick (ladder 0.20)", 0.20, 0.05, 1.00, 0.01);

	public Spider() {
		super("Spider", "Climb up walls", Category.Movement, Style.Blatant);
		on(PlayerUpdateEvent.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		if (player.horizontalCollision && MoveUtil.hasMovementInput(player) && !player.getAbilities().flying) {
			Vec3 v = player.getDeltaMovement();
			player.setDeltaMovement(v.x, climbSpeed.getDouble(), v.z);
		}
	}

	@Override
	public String hudInfo() {
		return climbSpeed.display();
	}
}
