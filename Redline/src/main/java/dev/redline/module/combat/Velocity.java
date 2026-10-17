package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.event.events.VelocityEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.KeyUtil;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * <ul>
 *   <li><b>Ghost</b> — jump reset: knockback is applied untouched, and the jump key is pressed for you
 *   a random {@code MinDelay}–{@code MaxDelay} ticks after it lands, held {@code HoldTicks}, then given
 *   back — a real key press, so the input packet the server gets says "jump", like a player timing it.</li>
 *   <li><b>Blatant</b> — scaling: percentages apply to the <em>change</em> in velocity the server asks
 *   for. 100% is exactly vanilla, 0% keeps your velocity as if the packet never came, values between
 *   are linear (e.g. 98.5% to probe a velocity check's tolerance).</li>
 * </ul>
 */
public final class Velocity extends Module {
	private final NumberSetting chance = number("Chance", "% of knockback events affected (the rest are vanilla)", 100.0, 0.0, 100.0, 1.0);

	// Ghost
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Fewest ticks after the hit before jumping (0 = same tick)", 0, 0, 5, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Most ticks after the hit before jumping (random in between)", 1, 0, 5, 1));
	private final NumberSetting holdTicks = ghostOnly(number("HoldTicks", "How long the jump key stays pressed, ticks", 2, 1, 6, 1));
	private final BoolSetting onlyWhileMoving = ghostOnly(bool("OnlyWhileMoving", "Only while you hold a movement key (players rarely jump-reset standing still)", false));

	// Blatant
	private final NumberSetting horizontal = blatantOnly(number("Horizontal", "Horizontal knockback taken, % of vanilla", 0.0, 0.0, 200.0, 0.1));
	private final NumberSetting vertical = blatantOnly(number("Vertical", "Vertical knockback taken, % of vanilla", 0.0, 0.0, 200.0, 0.1));
	private final BoolSetting explosions = blatantOnly(bool("Explosions", "Also modify explosion knockback", true));

	/** Ticks until the jump-reset jump, or -1 when none is pending. */
	private int jumpIn = -1;
	/** Ticks the jump key is still held by us, 0 when it's yours. */
	private int holding;

	public Velocity() {
		super("Velocity", "Reduces or scales knockback", Category.Combat, Style.Ghost, Style.Blatant);
		on(VelocityEvent.class, this::onVelocity);
		// Pressed before the player's tick reads its input, given back after it.
		on(TickEvent.Pre.class, e -> tickJumpReset(mc.player));
		on(TickEvent.Post.class, e -> releaseJump());
	}

	@Override
	protected void onEnable() {
		jumpIn = -1;
		holding = 0;
	}

	@Override
	protected void onDisable() {
		if (holding > 0) {
			holding = 0;
			KeyUtil.restore(mc.options.keyJump);
		}
	}

	private void onVelocity(VelocityEvent event) {
		if (ThreadLocalRandom.current().nextDouble(100.0) >= chance.getDouble()) {
			return;
		}
		if (style() == Style.Ghost) {
			if (event.source() == VelocityEvent.Source.Motion && mc.player.onGround()
				&& (!onlyWhileMoving.isOn() || MoveUtil.hasMovementInput(mc.player))) {
				int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
				int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
				jumpIn = ThreadLocalRandom.current().nextInt(lo, hi + 1);
			}
			return;
		}
		if (event.source() == VelocityEvent.Source.Explosion && !explosions.isOn()) {
			return;
		}

		double h = horizontal.getDouble() / 100.0;
		double v = vertical.getDouble() / 100.0;
		Vec3 requested = event.velocity();

		if (event.source() == VelocityEvent.Source.Explosion) {
			// Already an impulse added on top of the current velocity.
			event.setVelocity(new Vec3(requested.x * h, requested.y * v, requested.z * h));
		} else {
			Vec3 current = mc.player.getDeltaMovement();
			event.setVelocity(new Vec3(
				current.x + (requested.x - current.x) * h,
				current.y + (requested.y - current.y) * v,
				current.z + (requested.z - current.z) * h));
		}
	}

	private void tickJumpReset(LocalPlayer player) {
		if (jumpIn < 0) {
			return;
		}
		if (jumpIn-- == 0 && player.onGround() && mc.gui.screen() == null) {
			mc.options.keyJump.setDown(true);
			holding = holdTicks.getInt();
		}
	}

	private void releaseJump() {
		if (holding > 0 && --holding == 0) {
			KeyUtil.restore(mc.options.keyJump);
		}
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost
			? "JumpReset"
			: "H" + horizontal.display() + "% V" + vertical.display() + "%";
	}
}
