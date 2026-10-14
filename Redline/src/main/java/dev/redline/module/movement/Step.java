package dev.redline.module.movement;

import dev.redline.event.events.StepHeightEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;

/**
 * Overrides the player's step height (vanilla 0.60). The climb happens inside a single tick, so the
 * server sees one movement packet with the full vertical change and no jump.
 */
public final class Step extends Module {
	private final NumberSetting height = number("Height", "Max height stepped up instantly, in blocks (vanilla 0.60)",
		1.00, 0.00, 10.00, 0.01);

	public Step() {
		super("Step", "Instantly step up blocks", Category.Movement, Style.Blatant);
		on(StepHeightEvent.class, e -> e.setHeight(height.getFloat()));
	}

	@Override
	public String hudInfo() {
		return height.display();
	}
}
