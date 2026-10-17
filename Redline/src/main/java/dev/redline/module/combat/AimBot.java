package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.AimPoint;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Aim assist: pulls your camera toward a target through the same path as mouse input (on your
 * sensitivity's grid, smoothed every frame). You still click yourself — or let TriggerBot.
 * <ul>
 *   <li>Where: {@code AimAt} (Best = the spot inside the hitbox closest to your crosshair, the smallest
 *   turn), kept {@code Margin} inside the hitbox; {@code Predictions} lead a moving target.</li>
 *   <li>How fast: a random speed between {@code MinSpeed} and {@code MaxSpeed} each tick, slowing near the
 *   target with {@code Smoothing}; {@code StopOnTarget} leaves your aim alone once it's on the hitbox.</li>
 *   <li>How human: {@code Jitter} adds small random offsets, re-rolled every {@code JitterInterval} ticks.</li>
 * </ul>
 */
public final class AimBot extends Module {
	public enum Activation { Clicking, Always }

	public enum Sort { Angle, Distance, Health }

	public enum Smoothing { Linear, EaseOut }

	// When and at whom
	private final EnumSetting<Activation> activation = choice("Activation", "Clicking: while the attack key is held. Always: whenever a target is in view", Activation.Clicking);
	private final NumberSetting range = number("Range", "Max distance to a target's hitbox, blocks", 4.5, 1.0, 8.0, 0.1);
	private final NumberSetting fov = number("FOV", "Only toward targets within this view cone, degrees", 60, 1, 360, 1);
	private final EnumSetting<Sort> sort = choice("Sort", "Which target when several are in view", Sort.Angle);
	private final NumberSetting switchDelay = number("SwitchDelay", "Stay on a target at least this long before switching, ticks", 5, 0, 40, 1);
	private final BoolSetting throughWalls = bool("ThroughWalls", "Also aim at targets without line of sight", false);
	private final BoolSetting requireWeapon = bool("RequireWeapon", "Only with a sword, axe, mace or spear in hand", false);
	// Where on the target
	private final EnumSetting<AimPoint> aimAt = choice("AimAt", "Best: the spot closest to your crosshair (smallest turn). Or a fixed body part", AimPoint.Best);
	private final NumberSetting margin = number("Margin", "Aim this far inside the hitbox edge, blocks", 0.10, 0.00, 0.40, 0.01);
	private final BoolSetting horizontal = bool("Horizontal", "Adjust yaw", true);
	private final BoolSetting vertical = bool("Vertical", "Adjust pitch", true);
	private final BoolSetting predictions = bool("Predictions", "Aim where the target will be, not where it is", false);
	private final NumberSetting predictTicks = when(predictions::isOn, number("PredictTicks", "How far ahead to aim, ticks", 2.0, 0.5, 10.0, 0.5));
	private final BoolSetting predictSelf = when(predictions::isOn, bool("PredictSelf", "Also account for your own movement (falling, strafing)", true));
	// How fast
	private final NumberSetting minSpeed = number("MinSpeed", "Slowest turn per tick per axis, degrees", 2.5, 0.1, 45.0, 0.1);
	private final NumberSetting maxSpeed = number("MaxSpeed", "Fastest turn per tick per axis, degrees", 4.0, 0.1, 45.0, 0.1);
	private final EnumSetting<Smoothing> smoothing = choice("Smoothing", "Linear: constant speed. EaseOut: slows down as it nears the target", Smoothing.EaseOut);
	private final NumberSetting easeStrength = when(() -> smoothing.is(Smoothing.EaseOut),
		number("EaseStrength", "EaseOut: share of the remaining angle turned per tick, % (never slower than MinSpeed)", 35, 5, 100, 1));
	private final BoolSetting stopOnTarget = bool("StopOnTarget", "Don't turn while the crosshair is already on the hitbox", true);
	// How human
	private final NumberSetting jitterYaw = number("JitterYaw", "Random horizontal offset of the aim spot, degrees", 0.0, 0.0, 5.0, 0.05);
	private final NumberSetting jitterPitch = number("JitterPitch", "Random vertical offset of the aim spot, degrees", 0.0, 0.0, 5.0, 0.05);
	private final NumberSetting jitterInterval = number("JitterInterval", "Ticks before the jitter offset changes", 4, 1, 40, 1);
	private final Targets targets = targets(true, true, false);

	private LivingEntity current;
	private int ticksOnCurrent;
	private Rotation jitter = new Rotation(0, 0);
	private int jitterAge;

	public AimBot() {
		super("AimBot", "Assists your aim toward targets", Category.Combat, Style.Ghost);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		current = null;
	}

	private void tick(LocalPlayer player) {
		if ((activation.is(Activation.Clicking) && !mc.options.keyAttack.isDown()) || mc.gui.screen() != null
			|| (requireWeapon.isOn() && !CombatUtil.isWeapon(player.getMainHandItem()))) {
			current = null;
			return;
		}
		LivingEntity target = pickTarget(player);
		if (target == null) {
			return;
		}

		Vec3 eye = player.getEyePosition();
		AABB box = target.getBoundingBox();
		if (predictions.isOn()) {
			double ticks = predictTicks.getDouble();
			// Remote players' velocity isn't simulated client-side: use how far they moved last tick.
			Vec3 targetMotion = new Vec3(target.getX() - target.xo, target.getY() - target.yo, target.getZ() - target.zo);
			box = box.move(targetMotion.scale(ticks));
			if (predictSelf.isOn()) {
				eye = eye.add(player.getDeltaMovement().scale(ticks));
			}
		}
		Rotation view = Redline.rotations().cameraTarget(player);
		if (stopOnTarget.isOn() && RotationUtil.hits(eye, view, box, range.getDouble() + 1)) {
			return;
		}

		Rotation goal = RotationUtil.toward(eye, aimAt.get().on(box, eye, view, margin.getDouble()));
		Rotation offset = jitter();
		goal = new Rotation(goal.yaw() + offset.yaw(), goal.pitch() + offset.pitch());
		if (!horizontal.isOn()) {
			goal = new Rotation(view.yaw(), goal.pitch());
		}
		if (!vertical.isOn()) {
			goal = new Rotation(goal.yaw(), view.pitch());
		}
		CombatUtil.turnToward(player, goal, stepFor(view, goal));
	}

	/** The target to assist toward: keeps the current one for {@code SwitchDelay} ticks, else the best by {@code Sort}. */
	private LivingEntity pickTarget(LocalPlayer player) {
		Vec3 eye = player.getEyePosition();
		Rotation view = new Rotation(player.getYRot(), player.getXRot());
		List<LivingEntity> candidates = targets.inRange(player, range.getDouble()).stream()
			.filter(e -> (throughWalls.isOn() || player.hasLineOfSight(e)) && CombatUtil.inFov(player, e.getBoundingBox().getCenter(), fov.getDouble()))
			.toList();
		if (current != null && candidates.contains(current) && ticksOnCurrent < switchDelay.getInt()) {
			ticksOnCurrent++;
			return current;
		}
		LivingEntity best = candidates.stream().min(switch (sort.get()) {
			case Angle -> Comparator.comparingDouble((LivingEntity e) -> RotationUtil.angle(view, RotationUtil.toward(eye, e.getBoundingBox().getCenter())));
			case Distance -> Comparator.comparingDouble((LivingEntity e) -> e.getBoundingBox().distanceToSqr(eye));
			case Health -> Comparator.comparingDouble(LivingEntity::getHealth);
		}).orElse(null);
		if (best != current) {
			ticksOnCurrent = 0;
		}
		current = best;
		return best;
	}

	/**
	 * This tick's max turn: random in [MinSpeed, MaxSpeed]. EaseOut caps it to a share of what's left, but never
	 * below MinSpeed — otherwise a moving target (which never gets "close") would be trailed forever.
	 */
	private float stepFor(Rotation view, Rotation goal) {
		double lo = Math.min(minSpeed.getDouble(), maxSpeed.getDouble());
		double hi = Math.max(minSpeed.getDouble(), maxSpeed.getDouble());
		double speed = lo == hi ? lo : ThreadLocalRandom.current().nextDouble(lo, hi);
		if (smoothing.is(Smoothing.EaseOut)) {
			double remaining = RotationUtil.angle(view, goal);
			speed = Math.max(lo, Math.min(speed, remaining * easeStrength.getDouble() / 100));
		}
		return (float) speed;
	}

	/** The current random aim offset, re-rolled every {@code JitterInterval} ticks. */
	private Rotation jitter() {
		if (jitterAge-- <= 0) {
			ThreadLocalRandom random = ThreadLocalRandom.current();
			jitter = new Rotation((float) ((random.nextDouble() * 2 - 1) * jitterYaw.getDouble()),
				(float) ((random.nextDouble() * 2 - 1) * jitterPitch.getDouble()));
			jitterAge = jitterInterval.getInt();
		}
		return jitter;
	}

	@Override
	public String hudInfo() {
		return aimAt.display() + (predictions.isOn() ? " +" + predictTicks.display() : "");
	}
}
