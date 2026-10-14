package dev.redline.module.combat;

import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Theme;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Placer;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * End crystal PvP.
 * <ul>
 *   <li><b>Ghost</b> — crystal macro: holding crystals, it places one when your crosshair is on the top
 *   of obsidian/bedrock and hits a crystal when your crosshair is on it, after a reaction delay.</li>
 *   <li><b>Blatant</b> — full aura: scores every spot and crystal around you with vanilla's explosion
 *   formula, places where the target takes the most damage (and you take at most {@code MaxSelfDamage}),
 *   and breaks crystals the instant they're worth it.</li>
 * </ul>
 */
public final class CrystalAura extends Module {
	private static final float CRYSTAL_POWER = 6f;

	private final NumberSetting range = number("Range", "Place/break reach, blocks", 4.5, 1.0, 6.0, 0.1);
	private final NumberSetting reactionMin = ghostOnly(number("ReactionMin", "Shortest reaction, ticks", 1, 0, 10, 1));
	private final NumberSetting reactionMax = ghostOnly(number("ReactionMax", "Longest reaction, ticks", 3, 0, 10, 1));
	private final NumberSetting minDamage = blatantOnly(number("MinDamage", "Minimum damage to the target (before armor)", 6.0, 0.0, 36.0, 0.5));
	private final NumberSetting maxSelfDamage = blatantOnly(number("MaxSelfDamage", "Maximum damage to yourself (before armor)", 8.0, 0.0, 36.0, 0.5));
	private final NumberSetting placeDelay = blatantOnly(number("PlaceDelay", "Ticks between placements", 1, 0, 20, 1));
	private final NumberSetting breakDelay = blatantOnly(number("BreakDelay", "Ticks between breaks", 1, 0, 20, 1));
	private final BoolSetting swing = bool("Swing", "Play the swing animation (client-side only)", true);
	private final Targets targets = targets(true, false, false);

	private int reaction = -1;
	private int placeCooldown;
	private int breakCooldown;
	private BlockPos lastPlaced;

	public CrystalAura() {
		super("CrystalAura", "Places and detonates end crystals", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> {
			if (style() == Style.Ghost) {
				ghost(mc.player);
			} else {
				blatant(mc.player);
			}
		});
		on(RenderWorldEvent.class, e -> {
			if (lastPlaced != null && style() == Style.Blatant) {
				Gizmos.cuboid(lastPlaced, GizmoStyle.stroke(Theme.BLATANT, 1.5f));
			}
		});
	}

	static boolean canHoldCrystal(BlockState state) {
		return state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK);
	}

	// ---- ghost --------------------------------------------------------------

	private void ghost(LocalPlayer player) {
		HitResult hit = mc.hitResult;
		boolean onCrystal = hit instanceof EntityHitResult e && e.getEntity() instanceof EndCrystal;
		boolean onBase = player.getMainHandItem().is(Items.END_CRYSTAL) && hit instanceof BlockHitResult b
			&& b.getDirection() == Direction.UP && canHoldCrystal(mc.level.getBlockState(b.getBlockPos()))
			&& mc.level.getBlockState(b.getBlockPos().above()).isAir();
		if (!onCrystal && !onBase || mc.gui.screen() != null) {
			reaction = -1;
			return;
		}
		if (reaction < 0) {
			int lo = Math.min(reactionMin.getInt(), reactionMax.getInt());
			int hi = Math.max(reactionMin.getInt(), reactionMax.getInt());
			reaction = ThreadLocalRandom.current().nextInt(lo, hi + 1);
		}
		if (reaction-- > 0) {
			return;
		}
		if (onCrystal) {
			CombatUtil.attack(((EntityHitResult) hit).getEntity(), swing.isOn());
		} else {
			Placer.useOn((BlockHitResult) hit, player.getInventory().getSelectedSlot(), Style.Ghost, swing.isOn());
		}
		reaction = -1;
	}

	// ---- blatant ------------------------------------------------------------

	private void blatant(LocalPlayer player) {
		List<LivingEntity> enemies = targets.inRange(player, range.getDouble() + 8);
		if (enemies.isEmpty()) {
			lastPlaced = null;
			return;
		}
		LivingEntity target = enemies.getFirst();
		Vec3 eye = player.getEyePosition();

		if (breakCooldown-- <= 0) {
			EndCrystal best = null;
			float bestDamage = 0;
			for (Entity entity : mc.level.entitiesForRendering()) {
				if (!(entity instanceof EndCrystal crystal) || crystal.getBoundingBox().distanceToSqr(eye) > range.getDouble() * range.getDouble()) {
					continue;
				}
				float damage = CombatUtil.explosionDamage(crystal.position(), CRYSTAL_POWER, target);
				if (damage >= minDamage.getDouble() && damage > bestDamage && selfSafe(player, crystal.position())) {
					bestDamage = damage;
					best = crystal;
				}
			}
			if (best != null) {
				CombatUtil.packetRotate(RotationUtil.toward(eye, best.getBoundingBox().getCenter()));
				CombatUtil.attack(best, swing.isOn());
				breakCooldown = breakDelay.getInt();
			}
		}

		if (placeCooldown-- <= 0) {
			int slot = InventoryUtil.findHotbar(s -> s.is(Items.END_CRYSTAL));
			BlockPos base = slot < 0 ? null : bestBase(player, target, eye);
			if (base != null) {
				Vec3 hitVec = Vec3.atCenterOf(base).add(0, 0.5, 0);
				if (Placer.useOn(new BlockHitResult(hitVec, Direction.UP, base, false), slot, Style.Blatant, swing.isOn())) {
					lastPlaced = base;
					placeCooldown = placeDelay.getInt();
				}
			}
		}
	}

	private BlockPos bestBase(LocalPlayer player, LivingEntity target, Vec3 eye) {
		int r = (int) Math.ceil(range.getDouble());
		BlockPos origin = player.blockPosition();
		BlockPos best = null;
		float bestDamage = 0;
		for (BlockPos pos : BlockPos.betweenClosed(origin.offset(-r, -r, -r), origin.offset(r, r, r))) {
			if (!canHoldCrystal(mc.level.getBlockState(pos)) || Vec3.atCenterOf(pos).distanceTo(eye) > range.getDouble()) {
				continue;
			}
			BlockPos above = pos.above();
			if (!mc.level.getBlockState(above).isAir() || !mc.level.getEntities(null, new AABB(above).expandTowards(0, 1, 0)).isEmpty()) {
				continue;
			}
			Vec3 center = new Vec3(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5);
			float damage = CombatUtil.explosionDamage(center, CRYSTAL_POWER, target);
			if (damage >= minDamage.getDouble() && damage > bestDamage && selfSafe(player, center)) {
				bestDamage = damage;
				best = pos.immutable();
			}
		}
		return best;
	}

	private boolean selfSafe(LocalPlayer player, Vec3 center) {
		float self = CombatUtil.explosionDamage(center, CRYSTAL_POWER, player);
		return self <= maxSelfDamage.getDouble() && self < player.getHealth() + player.getAbsorptionAmount();
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost ? "Macro" : "≥" + minDamage.display();
	}
}
