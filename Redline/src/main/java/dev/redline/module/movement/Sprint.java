package dev.redline.module.movement;

import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;

public final class Sprint extends Module {
	public enum Mode { Legit, Omni }

	private final EnumSetting<Mode> mode = choice("Mode",
		"Legit: only when moving forward, like holding the sprint key. Omni: in any direction (vanilla can't sprint sideways/backwards)",
		Mode.Legit);
	private final BoolSetting ignoreHunger = bool("IgnoreHunger", "Sprint even with 6 or less food (vanilla forbids it)", false);
	private final BoolSetting ignoreCollision = bool("IgnoreCollision", "Keep sprinting while running into walls", false);

	public Sprint() {
		super("Sprint", "Keeps you sprinting", Category.Movement, Style.Ghost);
		// Runs after vanilla's own sprint start/stop logic, so this has the final word for this tick.
		on(PlayerUpdateEvent.class, e -> update(mc.player));
	}

	private void update(LocalPlayer player) {
		boolean moving = mode.is(Mode.Omni) ? MoveUtil.hasMovementInput(player) : player.input.hasForwardImpulse();
		boolean fed = ignoreHunger.isOn() || player.getAbilities().mayfly || player.getFoodData().getFoodLevel() > 6;
		boolean blocked = player.horizontalCollision && !ignoreCollision.isOn();

		if (moving && fed && !blocked && !player.isShiftKeyDown() && !player.isUsingItem()) {
			player.setSprinting(true);
		}
	}

	@Override
	public String hudInfo() {
		return mode.display();
	}
}
