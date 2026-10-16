package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Aim assist: pulls your camera toward the target nearest your crosshair, through the same path
 * as mouse input. You still click yourself.
 * <p>
 * {@code Predictions}: aims where the target's hitbox will be {@code PredictTicks} from now (from its
 * movement over the last tick), seen from where your eyes will be then — e.g. leading a target while you
 * dive at it with a mace, or one that's strafing.
 */
public final class AimBot extends Module {
	private final NumberSetting range = number("Range", "Max distance to a target's hitbox", 4.5, 1.0, 8.0, 0.1);
	private final NumberSetting fov = number("FOV", "Only assist toward targets within this view cone, degrees", 60, 1, 360, 1);
	private final NumberSetting speed = number("Speed", "Max camera turn per tick per axis, degrees", 3.0, 0.5, 45.0, 0.5);
	private final BoolSetting onlyClicking = bool("OnlyClicking", "Only assist while the attack key is held", true);
	private final BoolSetting vertical = bool("Vertical", "Also adjust pitch (off = horizontal only)", true);
	private final BoolSetting predictions = bool("Predictions", "Aim where the target will be, not where it is", false);
	private final NumberSetting predictTicks = when(predictions::isOn, number("PredictTicks", "How far ahead to aim, ticks", 2.0, 0.5, 10.0, 0.5));
	private final BoolSetting predictSelf = when(predictions::isOn, bool("PredictSelf", "Also account for your own movement (falling, strafing)", true));
	private final Targets targets = targets(true, true, false);

	public AimBot() {
		super("AimBot", "Assists your aim toward targets", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		if (onlyClicking.isOn() && !mc.options.keyAttack.isDown() || mc.gui.screen() != null) {
			return;
		}
		LivingEntity best = null;
		double bestAngle = Double.MAX_VALUE;
		Vec3 eye = player.getEyePosition();
		for (LivingEntity entity : targets.inRange(player, range.getDouble())) {
			Vec3 center = entity.getBoundingBox().getCenter();
			if (!player.hasLineOfSight(entity) || !CombatUtil.inFov(player, center, fov.getDouble())) {
				continue;
			}
			double angle = RotationUtil.angle(new Rotation(player.getYRot(), player.getXRot()), RotationUtil.toward(eye, center));
			if (angle < bestAngle) {
				bestAngle = angle;
				best = entity;
			}
		}
		if (best == null) {
			return;
		}
		AABB box = best.getBoundingBox();
		if (predictions.isOn()) {
			double ticks = predictTicks.getDouble();
			// Remote players' velocity isn't simulated client-side: use how far they moved last tick.
			Vec3 targetMotion = new Vec3(best.getX() - best.xo, best.getY() - best.yo, best.getZ() - best.zo);
			box = box.move(targetMotion.scale(ticks));
			if (predictSelf.isOn()) {
				eye = eye.add(player.getDeltaMovement().scale(ticks));
			}
		}
		var goal = RotationUtil.toward(eye, RotationUtil.closestPoint(box.deflate(0.1), eye));
		if (!vertical.isOn()) {
			goal = new Rotation(goal.yaw(), Redline.rotations().cameraTarget(player).pitch());
		}
		CombatUtil.turnToward(player, goal, speed.getFloat());
	}

	@Override
	public String hudInfo() {
		return predictions.isOn() ? fov.getInt() + "° +" + predictTicks.display() : fov.getInt() + "°";
	}
}
