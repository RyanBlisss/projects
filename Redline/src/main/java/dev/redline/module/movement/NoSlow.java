package dev.redline.module.movement;

import dev.redline.event.events.BlockSlowdownEvent;
import dev.redline.event.events.ItemSlowdownEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;

/**
 * Removes slowdowns: item use (eating, drawing a bow, blocking) up to full speed, sprinting while using
 * items, and no sticking in cobwebs/berry bushes/powder snow or slowing on soul sand/honey.
 * <p>
 * Blatant only. A movement-prediction anti-cheat (Flatline's Simulation flags every tick you're 0.001 blocks
 * off vanilla physics) catches any slowdown removal big enough to matter, so there is no "ghost" NoSlow.
 */
public final class NoSlow extends Module {
	private final NumberSetting itemSpeed = number("ItemSpeed", "Movement while using an item, fraction of normal (vanilla 0.20)", 1.00, 0.20, 1.00, 0.01);
	private final BoolSetting keepSprint = bool("KeepSprint", "Keep sprinting while using an item", true);
	private final BoolSetting webs = bool("Webs", "Don't get stuck in cobwebs, berry bushes and powder snow", true);
	private final BoolSetting soulSand = bool("SoulSand", "Full speed on soul sand and honey", true);

	public NoSlow() {
		super("NoSlow", "Removes slowdowns from items and blocks", Category.Movement, Style.Blatant);
		on(ItemSlowdownEvent.class, e -> {
			e.setSpeed(Math.max(e.speed(), itemSpeed.getFloat()));
			if (keepSprint.isOn()) {
				e.setStopsSprint(false);
			}
		});
		on(BlockSlowdownEvent.Stuck.class, e -> {
			if (webs.isOn()) {
				e.cancel();
			}
		});
		on(BlockSlowdownEvent.Speed.class, e -> {
			if (soulSand.isOn()) {
				e.setFactor(Math.max(e.factor(), 1f));
			}
		});
	}

	@Override
	public String hudInfo() {
		return itemSpeed.display();
	}
}
