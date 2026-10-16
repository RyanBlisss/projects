package dev.redline.module.movement;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;

/** Holds the forward key (and optionally sprint) for you, like keeping them pressed. */
public final class AutoWalk extends Module {
	private final BoolSetting sprint = bool("Sprint", "Also hold sprint", false);

	public AutoWalk() {
		super("AutoWalk", "Walks forward on its own", Category.Movement, Style.Ghost);
		on(TickEvent.Pre.class, e -> {
			if (mc.gui.screen() == null) {
				mc.options.keyUp.setDown(true);
				if (sprint.isOn()) {
					mc.options.keySprint.setDown(true);
				}
			}
		});
	}

	@Override
	protected void onDisable() {
		mc.options.keyUp.setDown(false);
		if (sprint.isOn()) {
			mc.options.keySprint.setDown(false);
		}
	}
}
