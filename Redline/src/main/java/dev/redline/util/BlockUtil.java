package dev.redline.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class BlockUtil {
	private BlockUtil() {
	}

	/** Where to click to place a block at {@code target}: a solid neighbor's face. */
	public record Placement(BlockPos neighbor, Direction face, Vec3 hitVec) {
		public BlockHitResult hitResult() {
			return new BlockHitResult(hitVec, face, neighbor, false);
		}
	}

	public static boolean isReplaceable(Level level, BlockPos pos) {
		return level.getBlockState(pos).canBeReplaced();
	}

	/**
	 * A face of an existing block that a new block at {@code target} would be placed against,
	 * preferring the one below (most natural for bridging). Null when nothing to place on.
	 */
	public static Placement findPlacement(Level level, BlockPos target) {
		Direction[] order = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};
		for (Direction side : order) {
			BlockPos neighbor = target.relative(side);
			BlockState state = level.getBlockState(neighbor);
			if (!state.canBeReplaced() && !state.getCollisionShape(level, neighbor).isEmpty()) {
				Direction face = side.getOpposite();
				Vec3 hit = Vec3.atCenterOf(neighbor).add(face.getUnitVec3().scale(0.5));
				return new Placement(neighbor, face, hit);
			}
		}
		return null;
	}

	/** Hotbar slot holding a placeable block, preferring the selected slot; -1 if none. */
	public static int findBlockSlot(LocalPlayer player) {
		Inventory inventory = player.getInventory();
		if (inventory.getItem(inventory.getSelectedSlot()).getItem() instanceof BlockItem) {
			return inventory.getSelectedSlot();
		}
		for (int slot = 0; slot < Inventory.SELECTION_SIZE; slot++) {
			if (inventory.getItem(slot).getItem() instanceof BlockItem) {
				return slot;
			}
		}
		return -1;
	}

	/** The block face pointing toward {@code eye}, for mining. */
	public static Direction faceToward(BlockPos pos, Vec3 eye) {
		return Direction.getApproximateNearest(eye.subtract(Vec3.atCenterOf(pos)));
	}

	/** Registry path of the block, e.g. {@code stone}, {@code oak_log}. */
	public static String id(BlockState state) {
		return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
	}

	public static boolean canMine(Level level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		return !state.isAir() && state.getFluidState().isEmpty() && state.getDestroySpeed(level, pos) >= 0
			&& Minecraft.getInstance().player != null;
	}
}
