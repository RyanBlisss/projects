package dev.redline.module.combat;

import dev.redline.module.Style;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Placer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/** Bed bombing (beds explode in the Nether and the End): place a bed next to the target and use it. */
public final class BedAura extends ExplosiveAura {
	public BedAura() {
		super("BedAura", "Places and detonates beds (Nether/End)");
	}

	@Override
	protected float power() {
		return 5f;
	}

	private static boolean isBed(BlockState state) {
		return state.getBlock() instanceof BedBlock;
	}

	@Override
	protected boolean ghostAct(LocalPlayer player, BlockHitResult hit, boolean commit) {
		if (!isBed(mc.level.getBlockState(hit.getBlockPos()))) {
			return false;
		}
		if (commit) {
			Placer.useOn(hit, player.getInventory().getSelectedSlot(), Style.Ghost, swing.isOn());
		}
		return true;
	}

	/** Using either half of a bed explodes it at the head. */
	private static BlockPos head(BlockPos pos) {
		BlockState state = mc.level.getBlockState(pos);
		return isBed(state) && state.getValue(BedBlock.PART) == BedPart.FOOT ? pos.relative(state.getValue(BedBlock.FACING)) : pos;
	}

	@Override
	protected Vec3 explosionCenter(BlockPos pos) {
		return Vec3.atCenterOf(head(pos));
	}

	@Override
	protected Set<BlockPos> removedOnExplode(BlockPos pos) {
		BlockState state = mc.level.getBlockState(pos);
		if (!isBed(state)) {
			return Set.of(pos);
		}
		BlockPos head = head(pos);
		return Set.of(head, head.relative(state.getValue(BedBlock.FACING).getOpposite()));
	}

	@Override
	protected boolean isSpot(BlockPos pos) {
		BlockState state = mc.level.getBlockState(pos);
		return isBed(state)
			|| state.canBeReplaced() && !mc.level.getBlockState(pos.below()).getCollisionShape(mc.level, pos.below()).isEmpty();
	}

	@Override
	protected boolean blatantAct(LocalPlayer player, BlockPos spot) {
		if (isBed(mc.level.getBlockState(spot))) {
			return Placer.useOn(useHit(spot), player.getInventory().getSelectedSlot(), Style.Blatant, swing.isOn());
		}
		int bed = InventoryUtil.findHotbar(s -> s.is(ItemTags.BEDS));
		return bed >= 0 && Placer.useOn(placeHit(spot), bed, Style.Blatant, swing.isOn());
	}
}
