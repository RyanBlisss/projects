package dev.redline.util;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.Weapon;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

public final class CombatUtil {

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
		Rotation from = Redline.rotations().cameraTarget(player);
		Rotation next = RotationUtil.snapToMouseGrid(from, RotationUtil.step(from, goal, maxStep));
		Redline.rotations().turnCamera(player, next.yaw() - from.yaw(), next.pitch() - from.pitch());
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

	/**
	 * Throws the item in hotbar {@code slot} and reselects the previous slot, all in this tick (the hotbar
	 * never visibly changes). With a {@code rotation}, the throw goes along it: the server and your model
	 * turn there and the use packet carries it; without one it goes where you look.
	 */
	public static void throwFromSlot(int slot, Rotation rotation) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		int previous = player.getInventory().getSelectedSlot();
		if (previous != slot) {
			InventoryUtil.selectSlot(slot);
		}
		if (rotation == null) {
			mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
		} else {
			silentRotate(rotation);
			withRotation(rotation, () -> mc.gameMode.useItem(player, InteractionHand.MAIN_HAND));
		}
		if (previous != slot) {
			InventoryUtil.selectSlot(previous);
		}
	}

	/** Whether the item in hotbar {@code slot} is on its use cooldown (pearls, wind charges). */
	public static boolean onCooldown(int slot) {
		LocalPlayer player = Minecraft.getInstance().player;
		return player.getCooldowns().isOnCooldown(player.getInventory().getItem(slot));
	}

	/**
	 * Durability Mending still has to restore on everything an XP orb can repair — each orb picks a random
	 * damaged Mending item you wear or hold, and leftover XP moves on to the next one.
	 */
	public static int mendingDamage(LocalPlayer player) {
		int damage = 0;
		for (EquipmentSlot slot : EquipmentSlot.values()) {
			ItemStack stack = player.getItemBySlot(slot);
			if (stack.isDamaged() && enchantmentLevel(Enchantments.MENDING, stack) > 0) {
				damage += stack.getDamageValue();
			}
		}
		return damage;
	}

	/**
	 * XP bottles to throw right now so your Mending items end up exactly full: XP still needed (Mending
	 * repairs 2 durability per point), minus XP already on its way — the real value of orbs near you and
	 * {@code xpPerBottle} for each of your bottles still in the air — divided by {@code xpPerBottle}
	 * (vanilla bottles give 3–11, 7 on average). Called every tick, it corrects itself as orbs land.
	 */
	public static int xpBottlesNeeded(LocalPlayer player, double xpPerBottle) {
		Minecraft mc = Minecraft.getInstance();
		double needed = Math.ceil(mendingDamage(player) / 2.0);
		AABB around = player.getBoundingBox().inflate(8);
		for (ExperienceOrb orb : mc.level.getEntitiesOfClass(ExperienceOrb.class, around)) {
			needed -= orb.getValue();
		}
		for (ThrownExperienceBottle bottle : mc.level.getEntitiesOfClass(ThrownExperienceBottle.class, player.getBoundingBox().inflate(16))) {
			if (bottle.getOwner() == player) {
				needed -= xpPerBottle;
			}
		}
		return needed <= 0 ? 0 : (int) Math.ceil(needed / xpPerBottle);
	}

	/** A melee weapon: sword, axe, mace or spear (anything with a weapon component or that stabs). */
	public static boolean isWeapon(ItemStack stack) {
		return stack.get(DataComponents.WEAPON) != null || stack.get(DataComponents.PIERCING_WEAPON) != null;
	}

	/** Whether hitting with {@code stack} disables a blocking shield (axes: {@code disable_blocking_for_seconds}). */
	public static boolean disablesShields(ItemStack stack) {
		Weapon weapon = stack.get(DataComponents.WEAPON);
		return weapon != null && weapon.disableBlockingForSeconds() > 0;
	}

	/** Level of {@code enchantment} on {@code stack} (0 if absent or no world is loaded). */
	public static int enchantmentLevel(ResourceKey<Enchantment> enchantment, ItemStack stack) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return 0;
		}
		return mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(enchantment)
			.map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder, stack))
			.orElse(0);
	}

	/** Level of the Lunge enchantment on a spear (0 if none or not a stabbing weapon). */
	public static int lungeLevel(ItemStack stack) {
		return stack.get(DataComponents.PIERCING_WEAPON) == null ? 0 : enchantmentLevel(Enchantments.LUNGE, stack);
	}

	/**
	 * Durability left on your most worn armor piece that has Mending, 0..1 (1 = everything is full, or no
	 * Mending armor is worn — XP can't repair anything else).
	 */
	public static double lowestMendingArmor(LocalPlayer player) {
		double lowest = 1.0;
		for (EquipmentSlot slot : new EquipmentSlot[] {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
			ItemStack stack = player.getItemBySlot(slot);
			if (stack.isDamageableItem() && enchantmentLevel(Enchantments.MENDING, stack) > 0) {
				lowest = Math.min(lowest, 1.0 - (double) stack.getDamageValue() / stack.getMaxDamage());
			}
		}
		return lowest;
	}

	/** The Lunge enchantment's own conditions: fed above 6 (or creative), not gliding, swimming or riding. */
	public static boolean canLunge(LocalPlayer player) {
		return (player.getFoodData().getFoodLevel() > 6 || player.getAbilities().instabuild)
			&& !player.isFallFlying() && !player.isInWater() && !player.isPassenger();
	}

	/** Whether the angle from the view to {@code point} is within {@code fov}/2. */
	public static boolean inFov(LocalPlayer player, Vec3 point, double fov) {
		Rotation view = new Rotation(player.getYRot(), player.getXRot());
		return fov >= 360 || RotationUtil.angle(view, RotationUtil.toward(player.getEyePosition(), point)) <= fov / 2;
	}
}
