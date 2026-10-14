package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.mixin.MinecraftAccessor;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import net.minecraft.world.phys.HitResult;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Clicks for you while you hold a mouse button, at a randomized rate. Each click runs vanilla's own
 * click logic (attack, miss, mine, use), so the packets are exactly a real click's.
 */
public final class AutoClicker extends Module {
	private final NumberSetting minCps = number("MinCPS", "Lowest clicks per second", 9.0, 1.0, 30.0, 0.1);
	private final NumberSetting maxCps = number("MaxCPS", "Highest clicks per second", 13.0, 1.0, 30.0, 0.1);
	private final BoolSetting left = bool("Left", "Click the attack button", true);
	private final BoolSetting right = bool("Right", "Click the use button", false);
	private final BoolSetting ignoreBlocks = bool("IgnoreBlocks", "Don't left-click while aiming at a block (so mining works)", true);

	private double leftBudget;
	private double rightBudget;
	private double interval = 2;

	public AutoClicker() {
		super("AutoClicker", "Clicks while you hold a mouse button", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick());
	}

	private void tick() {
		if (mc.gui.screen() != null) {
			return;
		}
		MinecraftAccessor clicks = (MinecraftAccessor) (Object) mc;

		boolean leftHeld = left.isOn() && mc.options.keyAttack.isDown()
			&& !(ignoreBlocks.isOn() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK);
		leftBudget = leftHeld ? leftBudget + 1 : 0;
		while (leftHeld && leftBudget >= interval) {
			clicks.redline$startAttack();
			leftBudget -= interval;
			interval = nextInterval();
		}

		boolean rightHeld = right.isOn() && mc.options.keyUse.isDown();
		rightBudget = rightHeld ? rightBudget + 1 : 0;
		while (rightHeld && rightBudget >= interval) {
			clicks.redline$startUseItem();
			rightBudget -= interval;
			interval = nextInterval();
		}
	}

	/** Ticks per click for a random CPS between MinCPS and MaxCPS. */
	private double nextInterval() {
		double lo = Math.min(minCps.getDouble(), maxCps.getDouble());
		double hi = Math.max(minCps.getDouble(), maxCps.getDouble());
		return 20.0 / (lo == hi ? lo : ThreadLocalRandom.current().nextDouble(lo, hi));
	}

	@Override
	public String hudInfo() {
		return minCps.display() + "-" + maxCps.display();
	}
}
