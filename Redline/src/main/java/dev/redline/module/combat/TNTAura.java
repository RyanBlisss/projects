package dev.redline.module.combat;

import dev.redline.module.Style;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Placer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** Places TNT next to the target and lights it with flint and steel. */
public final class TNTAura extends ExplosiveAura {
	public TNTAura() {
		super("TNTAura", "Places and ignites TNT near targets");
	}

	@Override
	protected float power() {
		return 4f;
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
