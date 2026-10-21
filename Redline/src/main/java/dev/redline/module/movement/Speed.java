package dev.redline.module.movement;

import dev.redline.Redline;
import dev.redline.event.events.PlayerMoveEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.util.KeyUtil;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.MoveUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * <ul>
 *   <li><b>Ghost</b>: sprint-jumps for you whenever you sprint forward on the ground — genuinely faster
 *   than running, and identical to holding space: it presses the real jump key before the tick reads
 *   your input, so the input packet says "jump" and movement prediction sees vanilla physics.
 *   {@code AirBoost} above 1.00 adds speed in the air — that part is NOT vanilla and gets predicted.</li>
 *   <li><b>Blatant</b>: scales the horizontal distance vanilla would move this tick. Because it multiplies
 *   the final movement, {@code 1.05} means exactly 5% more blocks per tick in every situation — ideal for
 *   finding a speed check's tolerance.</li>
 * </ul>
 */
public final class Speed extends Module {
	// Ghost
	private final NumberSetting airBoost = ghostOnly(number("AirBoost", "Horizontal multiplier while airborne (1.00 = pure sprint-jumping)",
		1.00, 1.00, 1.10, 0.01));

	// Blatant
	private final NumberSetting multiplier = blatantOnly(number("Multiplier", "Horizontal distance per tick relative to vanilla (1.00 = vanilla)",
		1.20, 0.10, 10.00, 0.01));
	private final BoolSetting inAir = blatantOnly(bool("InAir", "Also apply while airborne (longer jumps)", true));
	private final BoolSetting inFluids = blatantOnly(bool("InFluids", "Also apply while in water or lava", false));

	public Speed() {
		super("Speed", "Moves faster", Category.Movement, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> autoJump(mc.player));
		on(PlayerMoveEvent.class, this::onMove);
	}

	private boolean blocked(LocalPlayer player) {
		return player.getAbilities().flying || Redline.modules().get(Fly.class).isEnabled() || !MoveUtil.hasMovementInput(player);
	}

	/** Ghost is holding the jump key for you. */
	private boolean jumping;

	@Override
	protected void onDisable() {
		if (jumping) {
			jumping = false;
			KeyUtil.restore(mc.options.keyJump);
		}
	}

	private void autoJump(LocalPlayer player) {
		// Last tick's input decides (this tick's keys aren't read yet): sprinting forward on the ground.
		boolean want = style() == Style.Ghost && !blocked(player) && player.onGround() && player.isSprinting()
			&& player.input.hasForwardImpulse() && !player.isInWater() && !player.isInLava() && mc.gui.screen() == null;
		if (want) {
			mc.options.keyJump.setDown(true);
			jumping = true;
		} else if (jumping) {
			jumping = false;
			KeyUtil.restore(mc.options.keyJump);
		}
	}

	private void onMove(PlayerMoveEvent event) {
		LocalPlayer player = mc.player;
		if (blocked(player)) {
			return;
		}

		double k;
		if (style() == Style.Ghost) {
			if (player.onGround()) {
				return;
			}
			k = airBoost.getDouble();
		} else {
			if (!inAir.isOn() && !player.onGround()) {
				return;
			}
			if (!inFluids.isOn() && (player.isInWater() || player.isInLava())) {
				return;
			}
			k = multiplier.getDouble();
		}

		Vec3 m = event.movement();
		event.setMovement(m.x * k, m.y, m.z * k);
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost ? "SprintJump" + (airBoost.getDouble() > 1.0 ? " ×" + airBoost.display() : "") : "×" + multiplier.display();
	}
}
