package dev.redline.module.movement;

import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Caps your fall speed so you float down at {@code FallSpeed} blocks per tick (vanilla terminal
 * velocity is ~3.9). Horizontal movement is untouched.
 */
public final class Glide extends Module {
	private final NumberSetting fallSpeed = number("FallSpeed", "Max downward speed, blocks/tick", 0.03, 0.00, 1.00, 0.01);

	public Glide() {
		super("Glide", "Fall slowly", Category.Movement, Style.Blatant);
		on(PlayerUpdateEvent.class, e -> update(mc.player));
	}

	private void update(LocalPlayer player) {
		if (player.onGround() || player.getAbilities().flying || player.isFallFlying() || player.isInWater() || player.isInLava()) {
			return;
		}
		Vec3 v = player.getDeltaMovement();
		if (v.y < -fallSpeed.getDouble()) {
			player.setDeltaMovement(v.x, -fallSpeed.getDouble(), v.z);
		}
	}

	@Override
	public String hudInfo() {
		return fallSpeed.display();
	}
}
