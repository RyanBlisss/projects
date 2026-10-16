package dev.redline.module.movement;

import dev.redline.event.events.JumpEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import net.minecraft.world.phys.Vec3;

/** Jumps with an exact upward velocity (vanilla 0.42 ≈ 1.25 blocks high). */
public final class HighJump extends Module {
	private final NumberSetting velocity = number("Velocity", "Jump velocity, blocks/tick (vanilla 0.42; 0.60 ≈ 2.2 blocks, 1.00 ≈ 5.7)", 0.80, 0.42, 3.00, 0.01);

	public HighJump() {
		super("HighJump", "Jump higher", Category.Movement, Style.Blatant);
		on(JumpEvent.class, e -> {
			Vec3 v = mc.player.getDeltaMovement();
			mc.player.setDeltaMovement(v.x, velocity.getDouble(), v.z);
		});
	}

	@Override
	public String hudInfo() {
		return velocity.display();
	}
}
