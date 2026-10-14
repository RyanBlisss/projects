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
import net.minecraft.world.entity.LivingEntity;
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

	/** Sends a rotation-only packet now (blatant "packet rotation" before an action). */
	public static void packetRotate(Rotation rotation) {
		LocalPlayer player = Minecraft.getInstance().player;
		PacketUtil.send(new ServerboundMovePlayerPacket.Rot(rotation.yaw(), rotation.pitch(), player.onGround(), player.horizontalCollision));
	}

	/**
	 * Vanilla explosion damage before armor/enchantments: {@code (impact² + impact) / 2 · 7 · 2·power + 1},
	 * impact = (1 − distance/(2·power)) · exposure. Power: end crystal 6, respawn anchor / bed 5, TNT 4.
	 */
	public static float explosionDamage(Vec3 center, float power, LivingEntity target) {
		double diameter = power * 2.0;
		double distance = Math.sqrt(target.distanceToSqr(center)) / diameter;
		if (distance > 1.0) {
			return 0f;
		}
		double impact = (1.0 - distance) * ServerExplosion.getSeenPercent(center, target);
		return (float) ((impact * impact + impact) / 2.0 * 7.0 * diameter + 1.0);
	}

	/** Whether the angle from the view to {@code point} is within {@code fov}/2. */
	public static boolean inFov(LocalPlayer player, Vec3 point, double fov) {
		Rotation view = new Rotation(player.getYRot(), player.getXRot());
		return fov >= 360 || RotationUtil.angle(view, RotationUtil.toward(player.getEyePosition(), point)) <= fov / 2;
	}
}
