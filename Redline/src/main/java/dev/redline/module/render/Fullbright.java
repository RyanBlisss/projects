package dev.redline.module.render;

import dev.redline.event.events.LightmapEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;

/** Lights the world up as if you had Night Vision ({@code Strength} 100% = full Night Vision). */
public final class Fullbright extends Module {
	private final NumberSetting strength = number("Strength", "How bright, % (100 = like Night Vision)", 100, 0, 100, 1);

	public Fullbright() {
		super("Fullbright", "See in the dark", Category.Render, Style.Ghost);
		on(LightmapEvent.class, e -> {
			float level = strength.getFloat() / 100;
			if (e.state().nightVisionEffectIntensity < level) {
				e.state().nightVisionEffectIntensity = level;
				e.state().needsUpdate = true;
			}
		});
	}

	@Override
	public String hudInfo() {
		return strength.getInt() + "%";
	}
}
