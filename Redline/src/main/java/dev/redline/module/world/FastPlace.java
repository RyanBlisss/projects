package dev.redline.module.world;

import dev.redline.event.events.TickEvent;
import dev.redline.mixin.MinecraftAccessor;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;

/** Shortens vanilla's 4-tick cooldown between right-clicks (placing blocks, using items). */
public final class FastPlace extends Module {
	private final NumberSetting delay = number("Delay", "Ticks between right-clicks while holding the key (vanilla 4)", 1, 0, 4, 1);

	public FastPlace() {
		super("FastPlace", "Places blocks and uses items faster", Category.World, Style.Ghost);
		on(TickEvent.Pre.class, e -> {
			MinecraftAccessor accessor = (MinecraftAccessor) (Object) mc;
			if (accessor.redline$getRightClickDelay() > delay.getInt()) {
				accessor.redline$setRightClickDelay(delay.getInt());
			}
		});
	}

	@Override
	public String hudInfo() {
		return String.valueOf(delay.getInt());
	}
}
