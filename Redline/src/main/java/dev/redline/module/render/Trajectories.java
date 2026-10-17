package dev.redline.module.render;

import dev.redline.event.events.RenderWorldEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.click.Glass;
import dev.redline.util.Trajectory;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.throwableitemprojectile.AbstractThrownPotion;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Shows where projectiles will fly and land, simulated with vanilla's own physics:
 * <ul>
 *   <li>{@code Held}: what you'd throw or shoot right now (pearls, snowballs, eggs, potions, XP bottles,
 *   wind charges, a drawn bow or trident, a loaded crossbow).</li>
 *   <li>{@code InFlight}: your own projectiles already in the air — the rest of their path and the spot
 *   they'll land, so you can watch where your pearl lands before it does.</li>
 * </ul>
 */
public final class Trajectories extends Module {
	private final BoolSetting held = bool("Held", "Path of what you'd throw or shoot right now", true);
	private final BoolSetting inFlight = bool("InFlight", "Remaining path of your projectiles already in the air", true);
	private final BoolSetting onlyPearls = when(inFlight::isOn, bool("OnlyPearls", "In flight: only ender pearls", false));
	private final BoolSetting landing = bool("Landing", "Mark the spot it will land", true);
	private final NumberSetting lineWidth = number("LineWidth", "Thickness of the path and landing marker", 2.0, 0.5, 6.0, 0.5);
	private final NumberSetting maxTicks = number("MaxTicks", "How far ahead to simulate, ticks", 200, 20, 600, 10);

	public Trajectories() {
		super("Trajectories", "Shows where projectiles will land", Category.Render, Style.Ghost);
		on(RenderWorldEvent.class, e -> render(mc.player));
	}

	private void render(LocalPlayer player) {
		if (player == null) {
			return;
		}
		if (held.isOn()) {
			ItemStack stack = player.getMainHandItem();
			Trajectory.Spec spec = Trajectory.specFor(player, stack);
			if (spec == null) {
				stack = player.getOffhandItem();
				spec = Trajectory.specFor(player, stack);
			}
			if (spec != null) {
				Vec3 velocity = Trajectory.launchVelocity(player, new Rotation(player.getYRot(), player.getXRot()), spec);
				draw(Trajectory.simulate(Trajectory.launchPoint(player, spec), velocity, spec, maxTicks.getInt(), player, Trajectory::hittable),
					Glass.ACCENT);
			}
		}
		if (inFlight.isOn()) {
			for (Entity entity : mc.level.entitiesForRendering()) {
				if (!(entity instanceof Projectile projectile) || projectile.getOwner() != player || projectile.onGround()
					|| (onlyPearls.isOn() && !(projectile instanceof ThrownEnderpearl))) {
					continue;
				}
				Trajectory.Spec spec = specOf(projectile);
				if (spec != null) {
					draw(Trajectory.simulate(projectile.position(), projectile.getDeltaMovement(), spec, maxTicks.getInt(), projectile,
						e -> e != player && Trajectory.hittable(e)), 0xFFE8A54A);
				}
			}
		}
	}

	/** Flight rules for a projectile already in the air. */
	private static Trajectory.Spec specOf(Projectile projectile) {
		return switch (projectile) {
			case ThrownEnderpearl ignored -> Trajectory.Spec.PEARL;
			case ThrownExperienceBottle ignored -> Trajectory.Spec.XP_BOTTLE;
			case AbstractThrownPotion ignored -> Trajectory.Spec.POTION;
			case ThrowableItemProjectile ignored -> Trajectory.Spec.SNOWBALL;
			// A stuck arrow doesn't move any more.
			case AbstractArrow arrow -> arrow.getDeltaMovement().lengthSqr() < 1e-4 ? null : Trajectory.Spec.CROSSBOW;
			default -> null;
		};
	}

	private void draw(Trajectory.Path path, int color) {
		List<Vec3> points = path.points();
		for (int i = 1; i < points.size(); i++) {
			Gizmos.line(points.get(i - 1), points.get(i), color, lineWidth.getFloat());
		}
		if (!landing.isOn() || path.hit() == null) {
			return;
		}
		HitResult hit = path.hit();
		if (hit instanceof BlockHitResult block) {
			Gizmos.cuboid(block.getBlockPos(), 0.02f, GizmoStyle.stroke(color, lineWidth.getFloat()));
		} else if (hit instanceof EntityHitResult entityHit) {
			AABB box = entityHit.getEntity().getBoundingBox();
			Gizmos.cuboid(box, GizmoStyle.stroke(color, lineWidth.getFloat()));
		}
	}

	@Override
	public String hudInfo() {
		return inFlight.isOn() ? "Live" : null;
	}
}
