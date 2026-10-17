package dev.redline.module.movement;

import dev.redline.event.events.TickEvent;
import dev.redline.mixin.MinecraftAccessor;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Looks alive while you're away: every {@code Interval} seconds (± {@code Jitter}) it does one random
 * enabled action through the real key bindings / click logic — a short walk, a jump, a glance, or a
 * swing at the air — so the server sees normal input, not injected packets.
 */
public final class AntiAFK extends Module {
	private final NumberSetting interval = number("Interval", "Seconds between actions", 45, 5, 600, 1);
	private final NumberSetting jitter = number("Jitter", "Random variation of the interval, %", 30, 0, 100, 1);
	private final BoolSetting walk = bool("Walk", "Take a couple of steps forward or back", true);
	private final BoolSetting jump = bool("Jump", "Jump", true);
	private final NumberSetting walkTicks = when(walk::isOn, number("WalkTicks", "Longest step, ticks (each step is random up to this)", 9, 1, 40, 1));
	private final BoolSetting look = bool("Look", "Glance around a little", true);
	private final NumberSetting lookYaw = when(look::isOn, number("LookYaw", "Largest sideways glance, degrees", 30, 1, 180, 1));
	private final NumberSetting lookPitch = when(look::isOn, number("LookPitch", "Largest up/down glance, degrees", 6, 0, 90, 1));
	private final BoolSetting swing = bool("Swing", "Swing at the air (only when not aiming at anything)", false);

	private int untilNext;
	private KeyMapping held;
	private int holdTicks;

	public AntiAFK() {
		super("AntiAFK", "Keeps you from being kicked for idling", Category.Movement, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		untilNext = nextInterval();
	}

	@Override
	protected void onDisable() {
		release();
	}

	private int nextInterval() {
		double base = interval.getDouble() * 20;
		double spread = base * jitter.getDouble() / 100;
		return (int) Math.max(20, base + ThreadLocalRandom.current().nextDouble(-spread, spread + 1e-9));
	}

	private void release() {
		if (held != null) {
			held.setDown(false);
			held = null;
		}
	}

	private void tick(LocalPlayer player) {
		if (held != null && --holdTicks <= 0) {
			release();
		}
		if (--untilNext > 0 || mc.gui.screen() != null) {
			return;
		}
		untilNext = nextInterval();

		List<Runnable> actions = new ArrayList<>();
		if (walk.isOn()) {
			actions.add(() -> press(ThreadLocalRandom.current().nextBoolean() ? mc.options.keyUp : mc.options.keyDown,
				1 + ThreadLocalRandom.current().nextInt(walkTicks.getInt())));
		}
		if (jump.isOn()) {
			actions.add(() -> press(mc.options.keyJump, 2));
		}
		if (look.isOn()) {
			// Entity.turn takes mouse units: 0.15 degrees each.
			actions.add(() -> player.turn(ThreadLocalRandom.current().nextDouble(-1, 1) * lookYaw.getDouble() / 0.15,
				ThreadLocalRandom.current().nextDouble(-1, 1) * lookPitch.getDouble() / 0.15));
		}
		if (swing.isOn() && mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.MISS) {
			actions.add(() -> ((MinecraftAccessor) (Object) mc).redline$startAttack());
		}
		if (!actions.isEmpty()) {
			actions.get(ThreadLocalRandom.current().nextInt(actions.size())).run();
		}
	}

	private void press(KeyMapping key, int ticks) {
		release();
		key.setDown(true);
		held = key;
		holdTicks = ticks;
	}

	@Override
	public String hudInfo() {
		return untilNext / 20 + "s";
	}
}
