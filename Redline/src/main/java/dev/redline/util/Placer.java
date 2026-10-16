package dev.redline.util;

import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;

/**
 * Block placement for automation modules. Your camera is never moved; the server and your player model
 * turn instead. The two styles' "tells":
 * <ul>
 *   <li><b>Ghost</b>: the head turns to the face at a human pace (on the mouse grid), placing only once
 *   it's on the block, only with line of sight; the hotbar slot change stays (like a number key).</li>
 *   <li><b>Blatant</b>: instant silent rotation to the face, through walls, and the slot is switched back
 *   within the same tick (never visible).</li>
 * </ul>
 */
public final class Placer {
	/** Ghost head turn per tick when a caller doesn't choose one, degrees. */
	public static final float DEFAULT_TURN_SPEED = 40f;

	public enum Result {
		/** The click was sent. */
		Placed,
		/** Ghost: still turning toward the face — call again next tick. */
		Aiming,
		/** Nothing to do here (no item, no face, out of reach, no line of sight, refused). */
		Impossible
	}

	private Placer() {
	}

	/** Places a block matching {@code item} at {@code target}. */
	public static Result place(BlockPos target, Predicate<ItemStack> item, Style style, double range, boolean swing, float turnSpeed) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		if (!BlockUtil.isReplaceable(mc.level, target)) {
			return Result.Impossible;
		}
		BlockUtil.Placement placement = BlockUtil.findPlacement(mc.level, target);
		if (placement == null || placement.hitVec().distanceTo(player.getEyePosition()) > range) {
			return Result.Impossible;
		}
		int slot = InventoryUtil.findHotbar(item);
		if (slot < 0) {
			return Result.Impossible;
		}
		return click(placement.hitResult(), slot, style, swing, turnSpeed);
	}

	/** Right-clicks {@code hit} holding hotbar {@code slot}. Returns true once the click was sent. */
	public static boolean useOn(BlockHitResult hit, int slot, Style style, boolean swing) {
		return click(hit, slot, style, swing, DEFAULT_TURN_SPEED) == Result.Placed;
	}

	/**
	 * Line of sight from your eyes to the clicked point, like a real click needs. Aims a hair *into* the
	 * face: a ray that ends exactly on the surface reports a miss.
	 */
	public static boolean canSee(BlockHitResult hit) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		Vec3 inside = hit.getLocation().subtract(Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i()).scale(0.05));
		HitResult seen = mc.level.clip(new ClipContext(player.getEyePosition(), inside, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
		return !(seen instanceof BlockHitResult block) || block.getBlockPos().equals(hit.getBlockPos());
	}

	/** Right-clicks {@code hit} holding hotbar {@code slot}, rotating per style. */
	public static Result click(BlockHitResult hit, int slot, Style style, boolean swing, float turnSpeed) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		Vec3 eye = player.getEyePosition();
		Rotation goal = RotationUtil.toward(eye, hit.getLocation());

		if (style == Style.Ghost) {
			if (!canSee(hit)) {
				return Result.Impossible;
			}
			Rotation aim = CombatUtil.silentTurn(goal, turnSpeed);
			if (!RotationUtil.hits(eye, aim, new AABB(hit.getBlockPos()), player.blockInteractionRange() + 1)) {
				return Result.Aiming;
			}
		} else {
			CombatUtil.silentRotate(goal);
		}

		int previous = player.getInventory().getSelectedSlot();
		InventoryUtil.selectSlot(slot);
		InteractionResult result = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
		if (swing && result instanceof InteractionResult.Success success && success.swingSource() == InteractionResult.SwingSource.PREDICTED) {
			player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getInteractAnimation(), false);
		}
		if (style == Style.Blatant && previous != slot) {
			InventoryUtil.selectSlot(previous);
		}
		return result instanceof InteractionResult.Success ? Result.Placed : Result.Impossible;
	}
}
