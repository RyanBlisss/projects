package dev.redline.module.movement;

import dev.redline.event.events.BlockSlowdownEvent;
import dev.redline.event.events.ItemSlowdownEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;

/**
 * Removes slowdowns.
 * <ul>
 *   <li><b>Ghost</b>: only softens item-use slowdown (eating, drawing a bow, blocking) from vanilla's
 *   0.20 to at most 0.40 of normal speed — a small edge that's hard to see.</li>
 *   <li><b>Blatant</b>: any item-use speed up to full, keep sprinting while using items, and ignore
 *   cobwebs/berry bushes/powder snow and soul sand/honey.</li>
 * </ul>
 */
public final class NoSlow extends Module {
	private final NumberSetting itemSpeed = number("ItemSpeed",
		"Movement while using an item, fraction of normal (vanilla 0.20; Ghost caps it at 0.40)", 0.30, 0.20, 1.00, 0.01);
	private final NumberSetting ghostCap = ghostOnly(number("GhostCap", "Ghost: never faster than this while using an item (vanilla 0.20)", 0.40, 0.20, 1.00, 0.01));
	private final BoolSetting keepSprint = blatantOnly(bool("KeepSprint", "Keep sprinting while using an item", true));
	private final BoolSetting webs = blatantOnly(bool("Webs", "Don't get stuck in cobwebs, berry bushes and powder snow", true));
	private final BoolSetting soulSand = blatantOnly(bool("SoulSand", "Full speed on soul sand and honey", true));

	public NoSlow() {
		super("NoSlow", "Removes slowdowns from items and blocks", Category.Movement, Style.Ghost, Style.Blatant);
		on(ItemSlowdownEvent.class, e -> {
			boolean ghost = style() == Style.Ghost;
			e.setSpeed(Math.max(e.speed(), effectiveSpeed()));
			if (!ghost && keepSprint.isOn()) {
				e.setStopsSprint(false);
			}
		});
		on(BlockSlowdownEvent.Stuck.class, e -> {
			if (style() == Style.Blatant && webs.isOn()) {
				e.cancel();
			}
		});
		on(BlockSlowdownEvent.Speed.class, e -> {
			if (style() == Style.Blatant && soulSand.isOn()) {
				e.setFactor(Math.max(e.factor(), 1f));
			}
		});
	}

	private float effectiveSpeed() {
		return style() == Style.Ghost ? Math.min(itemSpeed.getFloat(), ghostCap.getFloat()) : itemSpeed.getFloat();
	}

	@Override
	public String hudInfo() {
		return String.format(java.util.Locale.ROOT, "%.2f", effectiveSpeed());
	}
}
