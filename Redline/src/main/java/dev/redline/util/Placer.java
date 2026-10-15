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
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;

/**
 * Block placement for automation modules, with the two styles' "tells":
 * <ul>
 *   <li><b>Ghost</b>: the camera visibly snaps to the face (like a fast flick), only with line of sight,
 *   and the hotbar slot change stays (as if you pressed the number key).</li>
 *   <li><b>Blatant</b>: a rotation packet right before placing (camera untouched), through walls, and the
 *   slot is switched back immediately.</li>
 * </ul>
 */
public final class Placer {
	private Placer() {
	}

	/** Places a block matching {@code item} at {@code target}. Returns true if a placement was sent. */
	public static boolean place(BlockPos target, Predicate<ItemStack> item, Style style, double range, boolean swing) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		if (!BlockUtil.isReplaceable(mc.level, target)) {
			return false;
		}
		BlockUtil.Placement placement = BlockUtil.findPlacement(mc.level, target);
		if (placement == null || placement.hitVec().distanceTo(player.getEyePosition()) > range) {
			return false;
		}
		int slot = InventoryUtil.findHotbar(item);
		if (slot < 0) {
			return false;
		}
		return useOn(placement.hitResult(), slot, style, swing);
	}

	/** Right-clicks {@code hit} holding hotbar {@code slot}, rotating per style. */
	public static boolean useOn(BlockHitResult hit, int slot, Style style, boolean swing) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		Vec3 eye = player.getEyePosition();
		Rotation rotation = RotationUtil.toward(eye, hit.getLocation());

		if (style == Style.Ghost) {
			// Line of sight to the clicked point, like a real click. Aim a hair *into* the face: a ray
			// that ends exactly on the surface reports a miss.
			Vec3 inside = hit.getLocation().subtract(Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i()).scale(0.05));
			HitResult seen = mc.level.clip(new ClipContext(eye, inside, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
			if (seen instanceof BlockHitResult block && !block.getBlockPos().equals(hit.getBlockPos())) {
				return false;
			}
			player.setYRot(rotation.yaw());
			player.setXRot(rotation.pitch());
		} else {
			CombatUtil.packetRotate(rotation);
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
		return result instanceof InteractionResult.Success;
	}
}
