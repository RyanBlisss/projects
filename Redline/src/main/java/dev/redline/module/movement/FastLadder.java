package dev.redline.module.movement;

import dev.redline.event.events.PlayerMoveEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** Faster ladders, vines and scaffolding: exact up/down speeds (vanilla 0.20 up, 0.15 down). */
public final class FastLadder extends Module {
	private final NumberSetting up = number("UpSpeed", "Climbing speed, blocks/tick (vanilla 0.20)", 0.40, 0.20, 2.00, 0.01);
	private final NumberSetting down = number("DownSpeed", "Sliding-down speed, blocks/tick (vanilla 0.15)", 0.30, 0.15, 2.00, 0.01);

	public FastLadder() {
		super("FastLadder", "Climb ladders faster", Category.Movement, Style.Blatant);
		on(PlayerMoveEvent.class, this::onMove);
	}

	private void onMove(PlayerMoveEvent event) {
		LocalPlayer player = mc.player;
		if (!player.onClimbable() || player.getAbilities().flying) {
			return;
		}
		Vec3 m = event.movement();
		if (m.y > 0) {
			event.setMovement(m.x, up.getDouble(), m.z);
		} else if (m.y < 0 && !player.isShiftKeyDown()) {
			event.setMovement(m.x, -down.getDouble(), m.z);
		}
	}

	@Override
	public String hudInfo() {
		return up.display();
	}
}
