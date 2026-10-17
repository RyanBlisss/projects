package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.AimPoint;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Theme;
import dev.redline.util.CombatUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Fights several targets at once.
 * <ul>
 *   <li><b>Ghost</b>: switches between targets every {@code SwitchDelay} ticks, aiming visibly, and
 *   only hits once your crosshair is on the current one.</li>
 *   <li><b>Blatant</b>: hits up to {@code MaxTargets} entities per attack, each preceded by a rotation
 *   packet toward it — several different entities in the same tick.</li>
 * </ul>
 */
public final class MultiAura extends Module {
	private final NumberSetting range = number("Range", "Attack range, eyes to hitbox", 3.0, 1.0, 6.0, 0.01);
	private final NumberSetting cooldown = number("Cooldown", "Attack strength required (1.00 = full)", 1.00, 0.00, 1.00, 0.01);
	private final NumberSetting switchDelay = ghostOnly(number("SwitchDelay", "Ticks before moving to the next target", 8, 1, 40, 1));
	private final NumberSetting aimSpeed = ghostOnly(number("AimSpeed", "Max head turn per tick per axis (server-side), degrees", 8.0, 0.5, 90.0, 0.5));
	private final EnumSetting<AimPoint> aimPoint = ghostOnly(choice("AimPoint", "Where on the hitbox to aim (Best: the smallest turn)", AimPoint.Best));
	private final NumberSetting aimMargin = ghostOnly(number("AimMargin", "Aim this far inside the hitbox edge, blocks", 0.10, 0.00, 0.40, 0.01));
	private final NumberSetting maxTargets = blatantOnly(number("MaxTargets", "Entities hit per attack", 3, 2, 10, 1));
	private final Targets targets = targets(true, true, false);

	private int index;
	private int ticksOnTarget;
	private LivingEntity current;

	public MultiAura() {
		super("MultiAura", "Attacks several targets", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
		on(RenderWorldEvent.class, e -> {
			if (current != null && current.isAlive()) {
				Gizmos.cuboid(current.getBoundingBox(), GizmoStyle.stroke(Theme.style(style()), 1.5f));
			}
		});
	}

	private void tick(LocalPlayer player) {
		List<LivingEntity> inRange = targets.inRange(player, range.getDouble());
		if (style() == Style.Ghost) {
			inRange.removeIf(e -> !player.hasLineOfSight(e));
		}
		if (inRange.isEmpty()) {
			current = null;
			return;
		}
		boolean ready = player.getAttackStrengthScale(0.5f) >= cooldown.getFloat() && !player.isUsingItem()
			// Hold while a mace smash is on its way, so the hit lands as the smash.
			&& !AutoMace.shouldHold(player);

		if (style() == Style.Blatant) {
			current = inRange.getFirst();
			if (ready) {
				Vec3 eye = player.getEyePosition();
				for (LivingEntity target : inRange.subList(0, Math.min(maxTargets.getInt(), inRange.size()))) {
					CombatUtil.silentRotate(RotationUtil.toward(eye, target.getBoundingBox().getCenter()));
					CombatUtil.attack(target, true);
				}
			}
			return;
		}

		// Ghost: rotate through targets.
		if (++ticksOnTarget >= switchDelay.getInt() || current == null || !inRange.contains(current)) {
			ticksOnTarget = 0;
			index = (index + 1) % inRange.size();
			current = inRange.get(index);
		}
		Vec3 eye = player.getEyePosition();
		Rotation aim = CombatUtil.silentTurn(RotationUtil.toward(eye,
			aimPoint.get().on(current.getBoundingBox(), eye, Redline.rotations().serverRotation(), aimMargin.getDouble())), aimSpeed.getFloat());
		if (ready && RotationUtil.hits(eye, aim, current.getBoundingBox(), player.entityInteractionRange())) {
			CombatUtil.attack(current, true);
		}
	}

	@Override
	public String hudInfo() {
		return style() == Style.Blatant ? "×" + maxTargets.getInt() : "switch " + switchDelay.getInt();
	}
}
