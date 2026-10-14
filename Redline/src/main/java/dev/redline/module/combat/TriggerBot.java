package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Attacks when your crosshair is on a valid target, after a human-like reaction delay and only
 * once your attack is charged. Your aim is never touched.
 */
public final class TriggerBot extends Module {
	private final NumberSetting cooldown = number("Cooldown", "Attack strength required (1.00 = full)", 0.95, 0.00, 1.00, 0.01);
	private final NumberSetting reactionMin = number("ReactionMin", "Shortest reaction after the crosshair lands, ticks", 1, 0, 20, 1);
	private final NumberSetting reactionMax = number("ReactionMax", "Longest reaction, ticks", 3, 0, 20, 1);
	private final BoolSetting onlyCrits = bool("OnlyCrits", "Wait until you are falling (crit) when airborne", false);
	private final Targets targets = targets(true, true, false);

	private Entity aimedAt;
	private int reactionLeft;

	public TriggerBot() {
		super("TriggerBot", "Attacks when your crosshair is on a target", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		Entity target = mc.hitResult instanceof EntityHitResult hit ? hit.getEntity() : null;
		if (target == null || !targets.accepts(player, target) || mc.gui.screen() != null) {
			aimedAt = null;
			return;
		}
		if (target != aimedAt) {
			aimedAt = target;
			int lo = Math.min(reactionMin.getInt(), reactionMax.getInt());
			int hi = Math.max(reactionMin.getInt(), reactionMax.getInt());
			reactionLeft = ThreadLocalRandom.current().nextInt(lo, hi + 1);
		}
		if (reactionLeft > 0) {
			reactionLeft--;
			return;
		}
		if (player.getAttackStrengthScale(0.5f) < cooldown.getFloat() || player.isUsingItem()) {
			return;
		}
		if (onlyCrits.isOn() && !player.onGround() && !(player.getDeltaMovement().y < 0 && player.fallDistance > 0)) {
			return;
		}
		CombatUtil.attack(target, true);
	}

	@Override
	public String hudInfo() {
		return cooldown.display();
	}
}
