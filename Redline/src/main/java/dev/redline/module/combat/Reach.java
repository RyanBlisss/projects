package dev.redline.module.combat;

import dev.redline.event.events.InteractionRangeEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;

/**
 * Extends the client's interaction range, so the crosshair picks entities/blocks further away.
 * Distances are measured like the server does: from the eyes to the closest point of the hitbox.
 * (A vanilla server accepts attacks up to range + 3.0 buffer — the gap an anti-cheat must close.)
 */
public final class Reach extends Module {
	private final NumberSetting entityRange = number("Entity", "Entity reach in blocks (vanilla 3.00)", 3.50, 0.00, 8.00, 0.01);
	private final BoolSetting blocks = bool("Blocks", "Also change block reach", false);
	private final NumberSetting blockRange = when(blocks::isOn, number("Block", "Block reach in blocks (vanilla survival 4.50)", 5.00, 0.00, 8.00, 0.01));

	public Reach() {
		super("Reach", "Extends attack and interaction range", Category.Combat, Style.Blatant);
		on(InteractionRangeEvent.class, e -> {
			if (e.type() == InteractionRangeEvent.Type.Entity) {
				e.setRange(entityRange.getDouble());
			} else if (blocks.isOn()) {
				e.setRange(blockRange.getDouble());
			}
		});
	}

	@Override
	public String hudInfo() {
		return entityRange.display();
	}
}
