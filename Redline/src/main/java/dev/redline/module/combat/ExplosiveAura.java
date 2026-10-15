package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Shared shape of block-explosive auras (respawn anchor, bed, TNT):
 * <ul>
 *   <li><b>Ghost</b>: when your crosshair is on the explosive block, does the next step for you
 *   (charge, ignite, use) after a human reaction delay. Never aims or places for you.</li>
 *   <li><b>Blatant</b>: picks the best spot next to the target by explosion damage, places the block
 *   and sets it off, with rotation packets, every {@code Delay} ticks.</li>
 * </ul>
 */
public abstract class ExplosiveAura extends Module {
	protected final NumberSetting range = number("Range", "Reach, blocks", 4.5, 1.0, 6.0, 0.1);
	private final NumberSetting reactionMin = ghostOnly(number("ReactionMin", "Shortest reaction, ticks", 1, 0, 10, 1));
	private final NumberSetting reactionMax = ghostOnly(number("ReactionMax", "Longest reaction, ticks", 3, 0, 10, 1));
	protected final NumberSetting minDamage = blatantOnly(number("MinDamage", "Minimum damage to the target (before armor)", 6.0, 0.0, 36.0, 0.5));
	protected final NumberSetting maxSelfDamage = blatantOnly(number("MaxSelfDamage", "Maximum damage to yourself (before armor)", 8.0, 0.0, 36.0, 0.5));
	private final NumberSetting delay = blatantOnly(number("Delay", "Ticks between actions", 2, 0, 40, 1));
	protected final BoolSetting swing = bool("Swing", "Play the swing animation (client-side only)", true);
	protected final Targets targets = targets(true, false, false);

	private int reaction = -1;
	private int cooldown;

	protected ExplosiveAura(String name, String description) {
		super(name, description, Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	/** Explosion power of this block (anchor/bed 5, TNT 4). */
	protected abstract float power();

	/** Ghost: the step to take on the block under the crosshair, or false if it isn't ours. */
	protected abstract boolean ghostAct(LocalPlayer player, BlockHitResult hit, boolean commit);

	/** Blatant: one step toward blowing up at {@code spot} (place / charge / ignite / use). */
	protected abstract boolean blatantAct(LocalPlayer player, BlockPos spot);

	/** Blatant: whether {@code pos} can host the explosive right now. */
	protected abstract boolean isSpot(BlockPos pos);

	private void tick(LocalPlayer player) {
		if (mc.gui.screen() != null) {
			return;
		}
		if (style() == Style.Ghost) {
			if (!(mc.hitResult instanceof BlockHitResult hit) || !ghostAct(player, hit, false)) {
				reaction = -1;
				return;
			}
			if (reaction < 0) {
				int lo = Math.min(reactionMin.getInt(), reactionMax.getInt());
				int hi = Math.max(reactionMin.getInt(), reactionMax.getInt());
				reaction = ThreadLocalRandom.current().nextInt(lo, hi + 1);
			}
			if (reaction-- <= 0) {
				ghostAct(player, hit, true);
				reaction = -1;
			}
			return;
		}

		if (cooldown-- > 0) {
			return;
		}
		List<LivingEntity> enemies = targets.inRange(player, range.getDouble() + 6);
		if (enemies.isEmpty()) {
			return;
		}
		BlockPos spot = bestSpot(player, enemies.getFirst());
		if (spot != null && blatantAct(player, spot)) {
			cooldown = delay.getInt();
		}
	}

	/** Free (or already-ours) block around the target with the most damage that stays safe for us. */
	private BlockPos bestSpot(LocalPlayer player, LivingEntity target) {
		Vec3 eye = player.getEyePosition();
		BlockPos feet = target.blockPosition();
		BlockPos best = null;
		float bestDamage = 0;
		for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-2, -1, -2), feet.offset(2, 2, 2))) {
			if (Vec3.atCenterOf(pos).distanceTo(eye) > range.getDouble() || !isSpot(pos)) {
				continue;
			}
			// A block can't be placed inside an entity (including the target or you).
			if (mc.level.getBlockState(pos).canBeReplaced() && !mc.level.getEntities(null, new AABB(pos)).isEmpty()) {
				continue;
			}
			Vec3 center = Vec3.atCenterOf(pos);
			float damage = CombatUtil.explosionDamage(center, power(), target);
			float self = CombatUtil.explosionDamage(center, power(), player);
			if (damage >= minDamage.getDouble() && damage > bestDamage
				&& self <= maxSelfDamage.getDouble() && self < player.getHealth() + player.getAbsorptionAmount()) {
				bestDamage = damage;
				best = pos.immutable();
			}
		}
		return best;
	}

	/** Click on the top face of the block under {@code pos} (to place something at {@code pos}). */
	protected static BlockHitResult placeHit(BlockPos pos) {
		BlockPos support = pos.below();
		return new BlockHitResult(Vec3.atCenterOf(support).add(0, 0.5, 0), Direction.UP, support, false);
	}

	/** Click on the explosive block itself. */
	protected static BlockHitResult useHit(BlockPos pos) {
		return new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost ? "Macro" : "≥" + minDamage.display();
	}
}
