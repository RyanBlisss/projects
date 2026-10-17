package dev.redline.module.render;

import dev.redline.event.events.HurtCamEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;

/** No camera shake when you take damage. */
public final class NoHurtCam extends Module {
	public NoHurtCam() {
		super("NoHurtCam", "No camera shake when hit", Category.Render, Style.Ghost);
		on(HurtCamEvent.class, HurtCamEvent::cancel);
	}
}
