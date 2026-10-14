package dev.redline.module.packet;

import dev.redline.event.events.TickRateEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;

/**
 * Speeds up (or slows down) the client's game loop. At ×1.10 the client simulates and sends
 * 22 ticks per second instead of 20 — the classic "timer" / balance check target.
 * Scales whatever rate is active, including a server-side {@code /tick rate}.
 */
public final class Timer extends Module {
	private final NumberSetting speed = number("Speed", "Game speed multiplier (1.00 = vanilla 20 TPS)", 1.10, 0.10, 10.00, 0.01);

	public Timer() {
		super("Timer", "Changes the client's tick rate", Category.Packet, Style.Blatant);
		on(TickRateEvent.class, e -> e.setMillisPerTick(e.millisPerTick() / speed.getFloat()));
	}

	@Override
	public String hudInfo() {
		return "×" + speed.display();
	}
}
