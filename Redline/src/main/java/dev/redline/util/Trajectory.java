package dev.redline.util;

import dev.redline.rotation.Rotation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Projectile flight, simulated tick by tick with 26.3's own numbers (no randomness — vanilla adds a small
 * random spread, so real throws land within a fraction of a block of this):
 * <ul>
 *   <li>Thrown items: gravity, then air drag (×0.99, ×0.8 in water), then move.</li>
 *   <li>Arrows and tridents: move, then drag, then gravity.</li>
 *   <li>Wind charges: no gravity, no drag — a straight line.</li>
 * </ul>
 * A throw also inherits the thrower's movement (vertical only while airborne) — the server uses its
 * "known movement", how far you moved with your last movement packet, not your velocity: see {@link #knownMovement}.
 */
public final class Trajectory {
	private Trajectory() {
	}

	/** How a projectile is launched and how it flies. */
	public record Spec(double speed, float pitchOffset, double gravity, boolean arrowOrder, double spawnDrop) {
		public static final Spec PEARL = new Spec(1.5, 0, 0.03, false, 0.1);
		public static final Spec SNOWBALL = new Spec(1.5, 0, 0.03, false, 0.1);
		public static final Spec XP_BOTTLE = new Spec(0.7, -20, 0.07, false, 0.1);
		public static final Spec POTION = new Spec(0.5, -20, 0.05, false, 0.1);
		public static final Spec WIND_CHARGE = new Spec(1.5, 0, 0, false, 0);
		public static final Spec TRIDENT = new Spec(2.5, 0, 0.05, true, 0.1);
		public static final Spec CROSSBOW = new Spec(3.15, 0, 0.05, true, 0.1);

		public static Spec bow(int useTicks) {
			return new Spec(BowItem.getPowerForTime(useTicks) * 3.0, 0, 0.05, true, 0.1);
		}
	}

	/** Where a flight went: the points it passed (one per tick) and what stopped it, if anything. */
	public record Path(List<Vec3> points, HitResult hit) {
		public Vec3 end() {
			return points.getLast();
		}
	}

	/** The projectile {@code stack} would launch right now, or null if it isn't a projectile (or not ready). */
	public static Spec specFor(LocalPlayer player, ItemStack stack) {
		if (stack.is(Items.ENDER_PEARL)) {
			return Spec.PEARL;
		}
		if (stack.is(Items.SNOWBALL) || stack.is(Items.EGG) || stack.is(Items.BLUE_EGG) || stack.is(Items.BROWN_EGG)) {
			return Spec.SNOWBALL;
		}
		if (stack.is(Items.EXPERIENCE_BOTTLE)) {
			return Spec.XP_BOTTLE;
		}
		if (stack.is(Items.SPLASH_POTION) || stack.is(Items.LINGERING_POTION)) {
			return Spec.POTION;
		}
		if (stack.is(Items.WIND_CHARGE)) {
			return Spec.WIND_CHARGE;
		}
		if (stack.is(Items.TRIDENT) && player.isUsingItem()) {
			return Spec.TRIDENT;
		}
		if (stack.is(Items.BOW) && player.isUsingItem()) {
			return Spec.bow(player.getTicksUsingItem());
		}
		if (stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack)) {
			return Spec.CROSSBOW;
		}
		return null;
	}

	/** Spawn point of a projectile thrown by {@code player} now. */
	public static Vec3 launchPoint(LocalPlayer player, Spec spec) {
		return new Vec3(player.getX(), player.getEyeY() - spec.spawnDrop(), player.getZ());
	}

	/** Launch velocity when aiming along {@code rotation}: vanilla's shootFromRotation plus the thrower's motion. */
	public static Vec3 launchVelocity(LocalPlayer player, Rotation rotation, Spec spec) {
		float yaw = rotation.yaw() * ((float) Math.PI / 180f);
		float pitch = rotation.pitch() * ((float) Math.PI / 180f);
		float pitchWithOffset = (rotation.pitch() + spec.pitchOffset()) * ((float) Math.PI / 180f);
		Vec3 dir = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitchWithOffset), Math.cos(yaw) * Math.cos(pitch));
		Vec3 own = knownMovement(player);
		return dir.normalize().scale(spec.speed()).add(own.x, player.onGround() ? 0 : own.y, own.z);
	}

	/**
	 * What a thrown projectile inherits: vanilla's {@code shootFromRotation} adds {@code getKnownMovement()},
	 * which for a player on the server is how far they moved last tick (from their movement packets) — at speed
	 * (elytra, rockets, knockback) that can differ a lot from the client's velocity.
	 */
	public static Vec3 knownMovement(LocalPlayer player) {
		return new Vec3(player.getX() - player.xo, player.getY() - player.yo, player.getZ() - player.zo);
	}

	/**
	 * Flies from {@code pos} with {@code velocity} for up to {@code maxTicks}, stopping at the first block or
	 * entity it hits ({@code hits} picks which entities count; {@code ignore} is skipped, e.g. the thrower).
	 */
	public static Path simulate(Vec3 pos, Vec3 velocity, Spec spec, int maxTicks, Entity ignore, Predicate<Entity> hits) {
		Minecraft mc = Minecraft.getInstance();
		List<Vec3> points = new ArrayList<>();
		points.add(pos);
		Vec3 v = velocity;
		for (int tick = 0; tick < maxTicks; tick++) {
			boolean water = !mc.level.getFluidState(net.minecraft.core.BlockPos.containing(pos)).isEmpty();
			double drag = water ? 0.8 : (spec.gravity() == 0 ? 1.0 : 0.99);
			if (!spec.arrowOrder()) {
				v = new Vec3(v.x, v.y - spec.gravity(), v.z).scale(drag);
			}
			Vec3 next = pos.add(v);
			HitResult hit = firstHit(pos, next, ignore, hits);
			if (hit != null) {
				points.add(hit.getLocation());
				return new Path(points, hit);
			}
			pos = next;
			points.add(pos);
			if (spec.arrowOrder()) {
				v = v.scale(drag);
				v = new Vec3(v.x, v.y - spec.gravity(), v.z);
			}
			if (pos.y < mc.level.getMinY() - 16) {
				break;
			}
		}
		return new Path(points, null);
	}

	/** The block or entity hit between two points, whichever comes first, or null. */
	private static HitResult firstHit(Vec3 from, Vec3 to, Entity ignore, Predicate<Entity> hits) {
		Minecraft mc = Minecraft.getInstance();
		BlockHitResult block = mc.level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, ignore));
		Vec3 end = block.getType() == HitResult.Type.MISS ? to : block.getLocation();
		HitResult best = block.getType() == HitResult.Type.MISS ? null : block;
		double bestDist = best == null ? Double.MAX_VALUE : from.distanceToSqr(end);
		AABB sweep = new AABB(from, end).inflate(1.0);
		for (Entity entity : mc.level.getEntities(ignore, sweep, e -> e != ignore && hits.test(e))) {
			var clip = entity.getBoundingBox().inflate(0.3).clip(from, end);
			if (clip.isPresent() && from.distanceToSqr(clip.get()) < bestDist) {
				bestDist = from.distanceToSqr(clip.get());
				best = new net.minecraft.world.phys.EntityHitResult(entity, clip.get());
			}
		}
		return best;
	}

	/** True for anything a thrown projectile would stop at: living things that can be hit. */
	public static boolean hittable(Entity entity) {
		return entity.canBeHitByProjectile() && !entity.isSpectator();
	}
}
