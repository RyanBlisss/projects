package dev.redline.module.combat;

import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.event.events.VelocityEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * <ul>
 *   <li><b>Ghost</b> — jump reset: knockback is applied untouched, but you jump on the tick it lands
 *   (after {@code JumpDelay} ticks), like a player timing the jump key.</li>
 *   <li><b>Blatant</b> — scaling: percentages apply to the <em>change</em> in velocity the server asks
 *   for. 100% is exactly vanilla, 0% keeps your velocity as if the packet never came, values between
 *   are linear (e.g. 98.5% to probe a velocity check's tolerance).</li>
 * </ul>
 */
public final class Velocity extends Module {
	private final NumberSetting chance = number("Chance", "% of knockback events affected (the rest are vanilla)", 100.0, 0.0, 100.0, 1.0);

	// Ghost
	private final NumberSetting jumpDelay = ghostOnly(number("JumpDelay", "Ticks after the hit before jumping (0 = same tick)", 0, 0, 5, 1));

	// Blatant
	private final NumberSetting horizontal = blatantOnly(number("Horizontal", "Horizontal knockback taken, % of vanilla", 0.0, 0.0, 200.0, 0.1));
	private final NumberSetting vertical = blatantOnly(number("Vertical", "Vertical knockback taken, % of vanilla", 0.0, 0.0, 200.0, 0.1));
	private final BoolSetting explosions = blatantOnly(bool("Explosions", "Also modify explosion knockback", true));

	/** Ticks until the jump-reset jump, or -1 when none is pending. */
	private int jumpIn = -1;

	public Velocity() {
		super("Velocity", "Reduces or scales knockback", Category.Combat, Style.Ghost, Style.Blatant);
		on(VelocityEvent.class, this::onVelocity);
		on(PlayerUpdateEvent.class, e -> tickJumpReset(mc.player));
	}

	@Override
	protected void onEnable() {
		jumpIn = -1;
	}

	private void onVelocity(VelocityEvent event) {
		if (ThreadLocalRandom.current().nextDouble(100.0) >= chance.getDouble()) {
			return;
		}
		if (style() == Style.Ghost) {
			if (event.source() == VelocityEvent.Source.Motion && mc.player.onGround()) {
				jumpIn = jumpDelay.getInt();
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
		if (jumpIn-- == 0 && player.onGround()) {
			player.jumpFromGround();
		}
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost
			? "JumpReset"
			: "H" + horizontal.display() + "% V" + vertical.display() + "%";
	}
}
