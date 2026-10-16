package dev.redline.module.movement;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;

/** Holds the sneak key for you — exactly like keeping it pressed. */
public final class Sneak extends Module {
	public Sneak() {
		super("Sneak", "Always sneak", Category.Movement, Style.Ghost);
		on(TickEvent.Pre.class, e -> mc.options.keyShift.setDown(true));
	}

	@Override
	protected void onDisable() {
		mc.options.keyShift.setDown(false);
	}
}
