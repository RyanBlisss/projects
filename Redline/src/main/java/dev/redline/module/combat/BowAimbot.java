package dev.redline.module.combat;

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
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * While you draw a bow (or hold a charged crossbow), steers your camera toward where the arrow
 * needs to go: lead for the target's movement and arc for gravity. You still release yourself.
 */
public final class BowAimbot extends Module {
	private static final double GRAVITY = 0.05;
	private static final double DRAG = 0.99;

	private final NumberSetting range = number("Range", "Max target distance", 60, 5, 120, 1);
	private final NumberSetting fov = number("FOV", "Only aim at targets within this view cone, degrees", 90, 1, 360, 1);
	private final NumberSetting speed = number("Speed", "Max camera turn per tick per axis, degrees", 6.0, 0.5, 45.0, 0.5);
	private final BoolSetting predict = bool("Predict", "Lead moving targets", true);
	private final Targets targets = targets(true, true, false);

	public BowAimbot() {
		super("BowAimbot", "Aims your bow for you", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		ItemStack held = player.getUseItem();
		boolean bow = player.isUsingItem() && held.is(Items.BOW);
		boolean crossbow = player.getMainHandItem().is(Items.CROSSBOW);
		if (!bow && !crossbow) {
			return;
		}
		double velocity = bow ? BowItem.getPowerForTime(player.getTicksUsingItem()) * 3.0 : 3.15;
		if (velocity < 0.3) {
			return;
		}

		Vec3 eye = player.getEyePosition();
		LivingEntity target = null;
		double best = Double.MAX_VALUE;
		for (LivingEntity entity : targets.inRange(player, range.getDouble())) {
			Vec3 center = entity.getBoundingBox().getCenter();
			if (!CombatUtil.inFov(player, center, fov.getDouble()) || !player.hasLineOfSight(entity)) {
				continue;
			}
			double angle = RotationUtil.angle(new Rotation(player.getYRot(), player.getXRot()), RotationUtil.toward(eye, center));
			if (angle < best) {
				best = angle;
				target = entity;
			}
		}
		if (target == null) {
			return;
		}

		Vec3 aim = target.getBoundingBox().getCenter();
		if (predict.isOn()) {
			double flightTicks = eye.distanceTo(aim) / velocity;
			aim = aim.add(target.getDeltaMovement().multiply(flightTicks, 0, flightTicks));
		}
		Float pitch = launchPitch(eye, aim, velocity);
		if (pitch == null) {
			return;
		}
		Rotation flat = RotationUtil.toward(eye, aim);
		CombatUtil.turnToward(player, new Rotation(flat.yaw(), pitch), speed.getFloat());
	}

	/**
	 * Pitch that lands the arrow at {@code aim}, from the ballistic formula with drag folded into an
	 * effective speed. Null when out of range.
	 */
	private static Float launchPitch(Vec3 from, Vec3 aim, double velocity) {
		double dx = Math.hypot(aim.x - from.x, aim.z - from.z);
		double dy = aim.y - from.y;
		if (dx < 0.5) {
			return null; // target (almost) straight above/below: no meaningful arc
		}
		double v = velocity * Math.pow(DRAG, dx / velocity / 2); // average speed over the flight
		double v2 = v * v;
		double root = v2 * v2 - GRAVITY * (GRAVITY * dx * dx + 2 * dy * v2);
		if (root < 0) {
			return null;
		}
		double angle = Math.atan((v2 - Math.sqrt(root)) / (GRAVITY * dx));
		float pitch = (float) -Math.toDegrees(angle);
		return Float.isFinite(pitch) ? pitch : null;
	}

	@Override
	public String hudInfo() {
		return fov.getInt() + "°";
	}
}
