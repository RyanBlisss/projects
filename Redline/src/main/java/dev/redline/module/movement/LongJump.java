package dev.redline.module.movement;

import dev.redline.event.events.JumpEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Launches you far on jump: horizontal speed set to {@code Boost} (a vanilla sprint-jump is ~0.47). */
public final class LongJump extends Module {
	private final NumberSetting boost = number("Boost", "Horizontal speed at take-off, blocks/tick (vanilla sprint-jump ~0.47)", 1.00, 0.30, 5.00, 0.01);
	private final BoolSetting autoDisable = bool("AutoDisable", "Turn off after landing", true);

	private boolean airborne;

	public LongJump() {
		super("LongJump", "Jump far", Category.Movement, Style.Blatant);
		on(JumpEvent.class, e -> launch(mc.player));
		on(PlayerUpdateEvent.class, e -> {
			if (airborne && mc.player.onGround()) {
				airborne = false;
				if (autoDisable.isOn()) {
					setEnabled(false);
				}
			}
		});
	}

	@Override
	protected void onEnable() {
		airborne = false;
	}

	private void launch(LocalPlayer player) {
		Vec3 dir = MoveUtil.inputDirection(player);
		if (dir.lengthSqr() == 0) {
			dir = RotationUtil.direction(new Rotation(player.getYRot(), 0));
		}
		Vec3 v = player.getDeltaMovement();
		player.setDeltaMovement(dir.x * boost.getDouble(), v.y, dir.z * boost.getDouble());
		airborne = true;
	}

	@Override
	public String hudInfo() {
		return boost.display();
	}
}
