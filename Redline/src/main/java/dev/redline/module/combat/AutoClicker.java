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
 * click logic (attack, miss, mine, use), so the packets are exactly a real click's. By default it only
 * left-clicks when your crosshair is on an entity — not on blocks (so mining works) or at nothing.
 */
public final class AutoClicker extends Module {
	private final NumberSetting minCps = number("MinCPS", "Lowest clicks per second", 9.0, 1.0, 30.0, 0.1);
	private final NumberSetting maxCps = number("MaxCPS", "Highest clicks per second", 13.0, 1.0, 30.0, 0.1);
	private final BoolSetting left = bool("Left", "Click the attack button", true);
	private final BoolSetting onEntities = when(left::isOn, bool("OnEntities", "Left-click while aiming at an entity", true));
	private final BoolSetting onBlocks = when(left::isOn, bool("OnBlocks", "Left-click while aiming at a block (off = mining works normally)", false));
	private final BoolSetting onAir = when(left::isOn, bool("OnAir", "Left-click while aiming at nothing", false));
	private final NumberSetting minCharge = when(left::isOn, number("MinCharge", "Don't click before the attack is charged to this, % (0 = off)", 0, 0, 100, 1));
	private final BoolSetting right = bool("Right", "Click the use button", false);

	private double leftBudget;
	private double rightBudget;
	private double interval = 2;

	public AutoClicker() {
		super("AutoClicker", "Clicks while you hold a mouse button", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick());
	}

	private boolean leftAllowedHere() {
		HitResult.Type type = mc.hitResult == null ? HitResult.Type.MISS : mc.hitResult.getType();
		return switch (type) {
			case ENTITY -> onEntities.isOn();
			case BLOCK -> onBlocks.isOn();
			case MISS -> onAir.isOn();
		};
	}

	private void tick() {
		if (mc.gui.screen() != null) {
			return;
		}
		MinecraftAccessor clicks = (MinecraftAccessor) (Object) mc;

		boolean leftHeld = left.isOn() && mc.options.keyAttack.isDown() && leftAllowedHere()
			&& mc.player.getAttackStrengthScale(0.5f) * 100 >= minCharge.getDouble();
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
