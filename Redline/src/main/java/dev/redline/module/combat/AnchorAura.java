package dev.redline.module.combat;

import dev.redline.module.Style;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Placer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Respawn anchor PvP (anchors explode outside the Nether): place, charge with glowstone, then use
 * with any other item to detonate.
 */
public final class AnchorAura extends ExplosiveAura {
	public AnchorAura() {
		super("AnchorAura", "Places, charges and detonates respawn anchors");
	}

	@Override
	protected float power() {
		return 5f;
	}

	private static int glowstoneSlot() {
		return InventoryUtil.findHotbar(s -> s.is(Items.GLOWSTONE));
	}

	/** Any slot that isn't glowstone (glowstone would add charge instead of detonating). */
	private static int detonateSlot() {
		return InventoryUtil.findHotbar(s -> !s.is(Items.GLOWSTONE));
	}

	@Override
	protected boolean ghostAct(LocalPlayer player, BlockHitResult hit, boolean commit) {
		BlockState state = mc.level.getBlockState(hit.getBlockPos());
		if (!state.is(Blocks.RESPAWN_ANCHOR)) {
			return false;
		}
		int slot = state.getValue(RespawnAnchorBlock.CHARGE) == 0 ? glowstoneSlot() : detonateSlot();
		if (slot < 0) {
			return false;
		}
		if (commit) {
			Placer.useOn(hit, slot, Style.Ghost, swing.isOn());
		}
		return true;
	}

	@Override
	protected boolean isSpot(BlockPos pos) {
		BlockState state = mc.level.getBlockState(pos);
		return state.is(Blocks.RESPAWN_ANCHOR)
			|| state.canBeReplaced() && !mc.level.getBlockState(pos.below()).getCollisionShape(mc.level, pos.below()).isEmpty();
	}

	@Override
	protected boolean blatantAct(LocalPlayer player, BlockPos spot) {
		BlockState state = mc.level.getBlockState(spot);
		if (state.is(Blocks.RESPAWN_ANCHOR)) {
			int slot = state.getValue(RespawnAnchorBlock.CHARGE) == 0 ? glowstoneSlot() : detonateSlot();
			return slot >= 0 && Placer.useOn(useHit(spot), slot, Style.Blatant, swing.isOn());
		}
		int anchor = InventoryUtil.findHotbar(s -> s.is(Items.RESPAWN_ANCHOR));
		return anchor >= 0 && Placer.useOn(placeHit(spot), anchor, Style.Blatant, swing.isOn());
	}
}
