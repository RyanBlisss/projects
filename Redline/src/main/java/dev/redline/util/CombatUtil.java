package dev.redline.util;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

public final class CombatUtil {
	/** Vanilla {@code Entity.turn} multiplies mouse deltas by this. */
	private static final double TURN_FACTOR = 0.15;

	private CombatUtil() {
	}

	/** A 26.3 vanilla left click on an entity: attack packet, client swing, punch packet. */
	public static void attack(Entity target, boolean swing) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		mc.gameMode.attack(player, target);
		if (swing) {
			player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getAttackAnimation(), false);
		}
		PacketUtil.send(ServerboundPunchPacket.INSTANCE);
	}

	/**
	 * Turns the camera like mouse input does (on the sensitivity grid), at most {@code maxStep}°/axis.
	 * Only for aim modules (AimBot, BowAimbot), whose job is moving your aim — everything else uses
	 * {@link #silentTurn} and leaves your camera alone.
	 */
	public static void turnToward(LocalPlayer player, Rotation goal, float maxStep) {
		Rotation from = new Rotation(player.getYRot(), player.getXRot());
		Rotation next = RotationUtil.snapToMouseGrid(from, RotationUtil.step(from, goal, maxStep));
		player.turn((next.yaw() - from.yaw()) / TURN_FACTOR, (next.pitch() - from.pitch()) / TURN_FACTOR);
	}

	/**
	 * Runs {@code action} with the player's rotation temporarily set to {@code rotation}, then restores
	 * it in the same instant (the camera never renders it). Needed for item use: in 26.3
	 * {@code ServerboundUseItemPacket} carries the player's current yaw/pitch, and the server throws
	 * projectiles (potions, pearls, wind charges) along it — a separate rotation packet isn't enough.
	 */
	public static <T> T withRotation(Rotation rotation, java.util.function.Supplier<T> action) {
		LocalPlayer player = Minecraft.getInstance().player;
		float yaw = player.getYRot();
		float pitch = player.getXRot();
		player.setYRot(rotation.yaw());
		player.setXRot(rotation.pitch());
		try {
			return action.get();
		} finally {
			player.setYRot(yaw);
			player.setXRot(pitch);
		}
	}

	/**
	 * Silent aim at a human pace: the server-side head (and your model) turns toward {@code goal} by at
	 * most {@code maxStep}°/axis, on the mouse grid; your camera never moves. Returns the rotation going
	 * out in this tick's movement packet — act only once that one is on the target.
	 */
	public static Rotation silentTurn(Rotation goal, float maxStep) {
		Rotation from = Redline.rotations().serverRotation();
		Rotation next = RotationUtil.snapToMouseGrid(from, RotationUtil.step(from, goal, maxStep));
		silentRotate(next);
		return next;
	}

	/**
	 * Blatant rotation for an action this tick: the server and your model turn to {@code rotation} in this
	 * tick's movement packet (sent right after the action, like vanilla), your camera doesn't move.
	 */
	public static void silentRotate(Rotation rotation) {
		Redline.rotations().request(rotation, Priority.HIGH);
	}

	/**
	 * Expected explosion damage to {@code target}, following vanilla: base
	 * {@code (impact² + impact) / 2 · 7 · 2·power + 1} (impact = (1 − distance/(2·power)) · exposure),
	 * scaled by difficulty for players, reduced by armor/toughness ({@code CombatRules}) and Resistance.
	 * Enchantments (Blast Protection) aren't visible client-side and are ignored.
	 * Power: end crystal 6, respawn anchor / bed 5, TNT 4.
	 */
	public static float explosionDamage(Vec3 center, float power, LivingEntity target) {
		return explosionDamage(center, power, target, Set.of());
	}

	/**
	 * Like {@link #explosionDamage(Vec3, float, LivingEntity)}, with {@code removed} treated as air:
	 * a respawn anchor or bed deletes itself before exploding, so its own block doesn't shield anyone.
	 */
	public static float explosionDamage(Vec3 center, float power, LivingEntity target, Set<BlockPos> removed) {
		double diameter = power * 2.0;
		double distance = Math.sqrt(target.distanceToSqr(center)) / diameter;
		if (distance > 1.0) {
			return 0f;
		}
		double exposure = removed.isEmpty() ? ServerExplosion.getSeenPercent(center, target) : seenPercent(center, target, removed);
		double impact = (1.0 - distance) * exposure;
		float damage = (float) ((impact * impact + impact) / 2.0 * 7.0 * diameter + 1.0);

		if (target instanceof Player) {
			damage = switch (target.level().getDifficulty()) {
				case PEACEFUL -> 0f;
				case EASY -> Math.min(damage / 2f + 1f, damage);
				case NORMAL -> damage;
				case HARD -> damage * 1.5f;
			};
		}
		DamageSource source = target.level().damageSources().explosion(null, null);
		damage = CombatRules.getDamageAfterAbsorb(target, damage, source, target.getArmorValue(),
			(float) target.getAttributeValue(Attributes.ARMOR_TOUGHNESS));
		MobEffectInstance resistance = target.getEffect(MobEffects.RESISTANCE);
		if (resistance != null) {
			damage *= Math.max(0f, 1f - (resistance.getAmplifier() + 1) * 0.2f);
		}
		return Math.max(0f, damage);
	}

	/** {@link ServerExplosion#getSeenPercent}, with the rays passing through {@code removed}. */
	private static float seenPercent(Vec3 center, Entity entity, Set<BlockPos> removed) {
		AABB bb = entity.getBoundingBox();
		double xs = 1.0 / ((bb.maxX - bb.minX) * 2.0 + 1.0);
		double ys = 1.0 / ((bb.maxY - bb.minY) * 2.0 + 1.0);
		double zs = 1.0 / ((bb.maxZ - bb.minZ) * 2.0 + 1.0);
		double xOffset = (1.0 - Math.floor(1.0 / xs) * xs) / 2.0;
		double zOffset = (1.0 - Math.floor(1.0 / zs) * zs) / 2.0;
		int hits = 0;
		int count = 0;
		for (double xx = 0.0; xx <= 1.0; xx += xs) {
			for (double yy = 0.0; yy <= 1.0; yy += ys) {
				for (double zz = 0.0; zz <= 1.0; zz += zs) {
					Vec3 from = new Vec3(Mth.lerp(xx, bb.minX, bb.maxX) + xOffset, Mth.lerp(yy, bb.minY, bb.maxY), Mth.lerp(zz, bb.minZ, bb.maxZ) + zOffset);
					if (!blocked(entity.level(), from, center, entity, removed)) {
						hits++;
					}
					count++;
				}
			}
		}
		return count == 0 ? 0f : (float) hits / count;
	}

	/** Vanilla's collider ray clip ({@code BlockGetter.clip}, no fluids), skipping {@code removed}. */
	private static boolean blocked(Level level, Vec3 from, Vec3 to, Entity entity, Set<BlockPos> removed) {
		ClipContext context = new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, entity);
		return BlockGetter.traverseBlocks(from, to, context, (c, pos) -> {
			if (removed.contains(pos)) {
				return null;
			}
			BlockState state = level.getBlockState(pos);
			return level.clipWithInteractionOverride(from, to, pos, c.getBlockShape(state, level, pos), state) != null ? Boolean.TRUE : null;
		}, c -> Boolean.FALSE);
	}

	/** Whether the angle from the view to {@code point} is within {@code fov}/2. */
	public static boolean inFov(LocalPlayer player, Vec3 point, double fov) {
		Rotation view = new Rotation(player.getYRot(), player.getXRot());
		return fov >= 360 || RotationUtil.angle(view, RotationUtil.toward(player.getEyePosition(), point)) <= fov / 2;
	}
}
