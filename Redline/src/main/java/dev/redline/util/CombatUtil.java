package dev.redline.util;

import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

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

	/** Turns the camera like mouse input does (on the sensitivity grid), at most {@code maxStep}°/axis. */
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

	/** Sends a rotation-only packet now (blatant "packet rotation" before an action). */
	public static void packetRotate(Rotation rotation) {
		LocalPlayer player = Minecraft.getInstance().player;
		PacketUtil.send(new ServerboundMovePlayerPacket.Rot(rotation.yaw(), rotation.pitch(), player.onGround(), player.horizontalCollision));
	}

	/**
	 * Expected explosion damage to {@code target}, following vanilla: base
	 * {@code (impact² + impact) / 2 · 7 · 2·power + 1} (impact = (1 − distance/(2·power)) · exposure),
	 * scaled by difficulty for players, reduced by armor/toughness ({@code CombatRules}) and Resistance.
	 * Enchantments (Blast Protection) aren't visible client-side and are ignored.
	 * Power: end crystal 6, respawn anchor / bed 5, TNT 4.
	 */
	public static float explosionDamage(Vec3 center, float power, LivingEntity target) {
		double diameter = power * 2.0;
		double distance = Math.sqrt(target.distanceToSqr(center)) / diameter;
		if (distance > 1.0) {
			return 0f;
		}
		double impact = (1.0 - distance) * ServerExplosion.getSeenPercent(center, target);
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

	/** Whether the angle from the view to {@code point} is within {@code fov}/2. */
	public static boolean inFov(LocalPlayer player, Vec3 point, double fov) {
		Rotation view = new Rotation(player.getYRot(), player.getXRot());
		return fov >= 360 || RotationUtil.angle(view, RotationUtil.toward(player.getEyePosition(), point)) <= fov / 2;
	}
}
