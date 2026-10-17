package dev.redline.module.combat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.KeyInputEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.AimPoint;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.KeySetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A hit macro: press {@code HitKey} and your head turns to the nearest target, hits it, and turns back to
 * where you were looking — all within {@code MinTime}–{@code MaxTime} (random each time). The turn is
 * silent: the server and your model look, your camera stays where it was.
 * <p>
 * The server sees one rotation per tick (50 ms), so the time is split into ticks: about half turning
 * there (the hit goes out on the last of them), the rest turning back — the last tick lands exactly on
 * your camera and lets go right away (no Rotations Hold/ReturnSpeed lingering on the target). At
 * 50 ms that's the minimum: one tick on the target with the hit, the next one back.
 */
public final class LookHit extends Module {
	private final KeySetting hitKey = add(new KeySetting("HitKey", "Key that does the look-hit-look-back", InputConstants.UNKNOWN));
	private final NumberSetting minTime = number("MinTime", "Shortest whole macro, ms", 50, 50, 500, 50);
	private final NumberSetting maxTime = number("MaxTime", "Longest whole macro, ms", 100, 50, 500, 50);
	private final NumberSetting range = number("Range", "Max distance to the target's hitbox, blocks (vanilla reach 3.00)", 3.0, 1.0, 6.0, 0.05);
	private final NumberSetting fov = number("FOV", "Only targets within this view cone, degrees", 180, 10, 360, 5);
	private final EnumSetting<AimPoint> aimAt = choice("AimAt", "Where on the hitbox to look", AimPoint.Nearest);
	private final NumberSetting margin = number("Margin", "Aim this far inside the hitbox edge, blocks", 0.10, 0.00, 0.40, 0.01);
	private final BoolSetting requireCharge = bool("RequireCharge", "Only when the attack is fully charged", false);
	private final BoolSetting throughWalls = bool("ThroughWalls", "Also targets without line of sight", false);
	private final BoolSetting swing = bool("Swing", "Play the swing animation", true);
	private final Targets targets = targets(true, true, false);

	private boolean pressed;
	private LivingEntity target;
	private Rotation start;
	private Rotation hitRotation;
	/** Ticks into the macro (0 = idle), ticks turning there, ticks turning back. */
	private int tick;

	public LookHit() {
		super("LookHit", "Key: look at a target, hit it, look back", Category.Combat, Style.Ghost);
		on(KeyInputEvent.class, e -> {
			if (e.isPress() && !e.screenOpen() && hitKey.isBound() && hitKey.matches(e.key())) {
				pressed = true;
			}
		});
		on(TickEvent.Pre.class, e -> tick(mc.player), Priority.HIGH);
	}

	@Override
	protected void onEnable() {
		pressed = false;
		tick = 0;
	}


private void tick(LocalPlayer player) {
    if (player == null) {
        tick = 0;
        pressed = false;
        return;
    }

    if (tick == 0) {
        if (!pressed) {
            return;
        }

        pressed = false;

        if (!begin(player)) {
            return;
        }
    }

    tick++;

    if (tick == 1) {
        // Instantly look at the target and attack.
        if (target != null && target.isAlive()) {
            Vec3 eye = player.getEyePosition();

            hitRotation = RotationUtil.toward(
                eye,
                aimAt.get().on(
                    target.getBoundingBox(),
                    eye,
                    start,
                    margin.getDouble()
                )
            );

            Rotation now = RotationUtil.snapToMouseGrid(
                Redline.rotations().serverRotation(),
                hitRotation
            );

            Redline.rotations().request(now, Priority.HIGHEST);

            if (RotationUtil.hits(
                eye,
                now,
                target.getBoundingBox(),
                range.getDouble()
            )) {
                CombatUtil.attack(target, swing.isOn());
            }
        }
    } else {
        // Immediately restore the player's camera direction.
        Rotation camera = new Rotation(
            player.getYRot(),
            player.getXRot()
        );

        Redline.rotations().request(camera, Priority.HIGHEST);
        Redline.rotations().releaseAfterThisTick();

        tick = 0;
        target = null;
    }
}

	/** Picks the target and splits the time into ticks. */
	private boolean begin(LocalPlayer player) {
		if (mc.gui.screen() != null || (requireCharge.isOn() && player.getAttackStrengthScale(0.5f) < 1f)) {
			return false;
		}
		Vec3 eye = player.getEyePosition();
		Rotation view = new Rotation(player.getYRot(), player.getXRot());
		target = targets.inRange(player, range.getDouble()).stream()
			.filter(e -> (throughWalls.isOn() || player.hasLineOfSight(e)) && CombatUtil.inFov(player, e.getBoundingBox().getCenter(), fov.getDouble()))
			.min(Comparator.comparingDouble(e -> RotationUtil.angle(view, RotationUtil.toward(eye, e.getBoundingBox().getCenter()))))
			.orElse(null);
		if (target == null) {
			return false;
		}
		start = Redline.rotations().serverRotation();
		hitRotation = RotationUtil.toward(eye, aimAt.get().on(target.getBoundingBox(), eye, start, margin.getDouble()));
		return true;
	}

	private static Rotation lerp(Rotation from, Rotation to, float t) {
		return new Rotation(from.yaw() + Mth.wrapDegrees(to.yaw() - from.yaw()) * t, Mth.lerp(t, from.pitch(), to.pitch()));
	}

	@Override
	public String hudInfo() {
		return hitKey.isBound() ? hitKey.display() : "no key";
	}
}
