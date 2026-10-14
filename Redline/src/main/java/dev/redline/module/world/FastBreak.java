package dev.redline.module.world;

import dev.redline.event.events.BreakProgressEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.mixin.MultiPlayerGameModeAccessor;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;

/**
 * <ul>
 *   <li><b>Ghost</b>: removes the pause vanilla adds between finishing one block and starting the next
 *   ({@code BreakDelay}, vanilla 5 ticks). Each block still takes its full legit time.</li>
 *   <li><b>Blatant</b>: also multiplies mining progress per tick, so blocks break faster than the
 *   server expects — what break-speed checks look for.</li>
 * </ul>
 */
public final class FastBreak extends Module {
	private final NumberSetting breakDelay = number("BreakDelay", "Ticks between blocks (vanilla 5)", 0, 0, 5, 1);
	private final NumberSetting multiplier = blatantOnly(number("Multiplier", "Mining speed multiplier", 1.50, 1.00, 10.00, 0.01));

	public FastBreak() {
		super("FastBreak", "Mines blocks faster", Category.World, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> {
			MultiPlayerGameModeAccessor gameMode = (MultiPlayerGameModeAccessor) (Object) mc.gameMode;
			if (gameMode != null && gameMode.redline$getDestroyDelay() > breakDelay.getInt()) {
				gameMode.redline$setDestroyDelay(breakDelay.getInt());
			}
		});
		on(BreakProgressEvent.class, e -> {
			if (style() == Style.Blatant) {
				e.setProgress(e.progress() * multiplier.getFloat());
			}
		});
	}

	@Override
	public String hudInfo() {
		return style() == Style.Blatant ? "×" + multiplier.display() : "delay " + breakDelay.getInt();
	}
}
