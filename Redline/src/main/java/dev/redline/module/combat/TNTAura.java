package dev.redline.module.combat;

import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Placer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Places TNT next to the target and lights it with flint and steel.
 * Lit TNT burns for 4 seconds (80 ticks) before it explodes, so the target may have moved by then; the
 * damage estimate is for where it stands when the TNT is lit. Blatant waits while {@code MaxLit} lit
 * TNT are already around you, instead of placing more every {@code Delay} ticks.
 */
public final class TNTAura extends ExplosiveAura {
	private final NumberSetting maxLit = blatantOnly(number("MaxLit", "Lit TNT allowed at once before placing more", 1, 1, 16, 1));

	public TNTAura() {
		super("TNTAura", "Places and ignites TNT near targets");
	}

	@Override
	protected float power() {
		return 4f;
	}

	@Override
	protected boolean waiting(LocalPlayer player) {
		AABB area = player.getBoundingBox().inflate(range.getDouble() + 6);
		return mc.level.getEntitiesOfClass(PrimedTnt.class, area).size() >= maxLit.getInt();
	}

	/** Primed TNT (0.98 tall) sits on the block's floor and explodes 1/16 of its height up. */
	@Override
	protected Vec3 explosionCenter(BlockPos pos) {
		return new Vec3(pos.getX() + 0.5, pos.getY() + 0.0625 * 0.98, pos.getZ() + 0.5);
	}

	private static int flintSlot() {
		return InventoryUtil.findHotbar(s -> s.is(Items.FLINT_AND_STEEL));
	}

	@Override
	protected boolean ghostAct(LocalPlayer player, BlockHitResult hit, boolean commit) {
		if (!mc.level.getBlockState(hit.getBlockPos()).is(Blocks.TNT) || flintSlot() < 0) {
			return false;
		}
		if (commit) {
			Placer.useOn(hit, flintSlot(), Style.Ghost, swing.isOn());
		}
		return true;
	}

	@Override
	protected boolean isSpot(BlockPos pos) {
		BlockState state = mc.level.getBlockState(pos);
		return state.is(Blocks.TNT)
			|| state.canBeReplaced() && !mc.level.getBlockState(pos.below()).getCollisionShape(mc.level, pos.below()).isEmpty();
	}

	@Override
	protected boolean blatantAct(LocalPlayer player, BlockPos spot) {
		if (mc.level.getBlockState(spot).is(Blocks.TNT)) {
			int flint = flintSlot();
			return flint >= 0 && Placer.useOn(useHit(spot), flint, Style.Blatant, swing.isOn());
		}
		int tnt = InventoryUtil.findHotbar(s -> s.is(Items.TNT));
		return tnt >= 0 && Placer.useOn(placeHit(spot), tnt, Style.Blatant, swing.isOn());
	}
}
