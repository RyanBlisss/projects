package dev.redline.module.movement;

import dev.redline.event.events.LevitationEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;

/** Moves as if the Levitation effect weren't there (shulker bullets): you fall and jump normally. */
public final class AntiLevitation extends Module {
	public AntiLevitation() {
		super("AntiLevitation", "Ignore the levitation effect", Category.Movement, Style.Blatant);
		on(LevitationEvent.class, LevitationEvent::cancel);
	}
}
