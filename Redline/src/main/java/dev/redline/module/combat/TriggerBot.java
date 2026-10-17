package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Attacks when your crosshair is on a valid target — after a random human delay, once your attack is
 * charged to {@code Charge}, optionally only while you hold left click and only on crit timing.
 * Your aim is never touched.
 * <p>
 * {@code Mace}: while you're in the air (at least {@code MaceMinFall} fallen), it clicks the moment your
 * crosshair is on a target — no charge, delay or crit timing; a smash doesn't need them. Once per fall.
 */
public final class TriggerBot extends Module {
	public enum CritTiming { Off, WhenAirborne, Only }

	private final NumberSetting charge = number("Charge", "Attack charge required, % (100 = full cooldown)", 95, 0, 100, 1);
	private final NumberSetting minDelay = number("MinDelay", "Shortest delay after the crosshair lands on a target, ms", 50, 0, 1000, 5);
	private final NumberSetting maxDelay = number("MaxDelay", "Longest delay, ms", 150, 0, 1000, 5);
	private final BoolSetting onlyWhileHolding = bool("OnlyWhileHolding", "Only while you hold left click", false);
	private final EnumSetting<CritTiming> critTiming = choice("CritTiming",
		"Off: any time. WhenAirborne: in the air, wait until falling. Only: only ever hit while falling", CritTiming.Off);
	private final NumberSetting hitChance = number("HitChance", "Chance to actually click when ready, % (lower = more human misses)", 100, 1, 100, 1);
	private final BoolSetting requireWeapon = bool("RequireWeapon", "Only with a sword, axe, mace or spear in hand", false);
	private final NumberSetting grace = number("Grace",
		"Ticks the crosshair may slip off a target without restarting the delay (smooths out aim assist)", 3, 0, 20, 1);
	private final BoolSetting mace = bool("Mace", "In the air: click instantly when the crosshair is on a target", false);
	private final NumberSetting maceMinFall = when(mace::isOn, number("MaceMinFall", "Only after falling this far, blocks (a smash needs more than 1.5)", 0.0, 0.0, 20.0, 0.5));
	private final BoolSetting maceOnly = when(mace::isOn, bool("MaceOnly", "Only with a mace in hand", true));
	private final Targets targets = targets(true, true, false);

	private Entity aimedAt;
	private long attackAt;
	private int offTargetTicks;
	/** Mace mode: already hit during this fall (only the first hit of a fall smashes). */
	private boolean hitThisFall;

	public TriggerBot() {
		super("TriggerBot", "Attacks when your crosshair is on a target", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		Entity target = mc.hitResult instanceof EntityHitResult hit ? hit.getEntity() : null;
		if (mc.gui.screen() != null || (onlyWhileHolding.isOn() && !mc.options.keyAttack.isDown())
			|| (requireWeapon.isOn() && !CombatUtil.isWeapon(player.getMainHandItem()))) {
			aimedAt = null;
			return;
		}
		if (target == null || !targets.accepts(player, target)) {
			// A brief slip off the target (aim assist, a strafe) keeps the pending delay.
			if (++offTargetTicks > grace.getInt()) {
				aimedAt = null;
			}
			return;
		}
		offTargetTicks = 0;
		if (player.onGround()) {
			hitThisFall = false;
		}
		if (mace.isOn() && !player.onGround() && !hitThisFall && player.fallDistance >= maceMinFall.getDouble()
			&& (!maceOnly.isOn() || player.getMainHandItem().is(Items.MACE))) {
			CombatUtil.attack(target, true);
			hitThisFall = true;
			aimedAt = null;
			return;
		}
		long now = System.currentTimeMillis();
		if (target != aimedAt) {
			aimedAt = target;
			long lo = Math.min(minDelay.getInt(), maxDelay.getInt());
			long hi = Math.max(minDelay.getInt(), maxDelay.getInt());
			attackAt = now + ThreadLocalRandom.current().nextLong(lo, hi + 1);
		}
		if (now < attackAt || player.getAttackStrengthScale(0.5f) * 100 < charge.getDouble() || player.isUsingItem()) {
			return;
		}
		if (AutoMace.shouldHold(player)) {
			// A mace smash is on its way: keep this hit for it. Returning before `aimedAt = null`
			// keeps the human delay already served, so it fires the instant MinFall is reached.
			return;
		}
		boolean falling = !player.onGround() && player.getDeltaMovement().y < 0 && player.fallDistance > 0;
		switch (critTiming.get()) {
			case WhenAirborne -> {
				if (!player.onGround() && !falling) {
					return;
				}
			}
			case Only -> {
				if (!falling) {
					return;
				}
			}
			default -> {
			}
		}
		if (ThreadLocalRandom.current().nextDouble(100) < hitChance.getDouble()) {
			CombatUtil.attack(target, true);
		}
		// Next hit on the same target waits for a fresh delay too.
		aimedAt = null;
	}

	@Override
	public String hudInfo() {
		return charge.getInt() + "%";
	}
}
