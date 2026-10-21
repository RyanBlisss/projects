package dev.redline.util;

import dev.redline.mixin.MultiPlayerGameModeAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

import java.util.function.Predicate;

/**
 * Inventory helpers. Two ways to move items, matching the two styles:
 * <ul>
 *   <li>{@link #selectSlot} / {@link #swapOffhandLegit}: what keys do (number keys, F) — ghost-safe.</li>
 *   <li>{@link #click}: container clicks on the player inventory, even with it closed — blatant.</li>
 * </ul>
 * Menu slot numbers (player inventory menu): 5–8 armor (head→feet), 9–35 main, 36–44 hotbar, 45 offhand.
 */
public final class InventoryUtil {
	public static final int OFFHAND_BUTTON = 40;

	private InventoryUtil() {
	}

	private static Minecraft mc() {
		return Minecraft.getInstance();
	}

	/** Hotbar index 0–8 of the first matching stack (selected slot first), or -1. */
	public static int findHotbar(Predicate<ItemStack> test) {
		Inventory inventory = mc().player.getInventory();
		if (test.test(inventory.getItem(inventory.getSelectedSlot()))) {
			return inventory.getSelectedSlot();
		}
		for (int slot = 0; slot < Inventory.SELECTION_SIZE; slot++) {
			if (test.test(inventory.getItem(slot))) {
				return slot;
			}
		}
		return -1;
	}

	/** Inventory index (0–35, hotbar first) of the first matching stack, or -1. */
	public static int findAnywhere(Predicate<ItemStack> test) {
		Inventory inventory = mc().player.getInventory();
		for (int slot = 0; slot < 36; slot++) {
			if (test.test(inventory.getItem(slot))) {
				return slot;
			}
		}
		return -1;
	}

	public static int count(Predicate<ItemStack> test) {
		Inventory inventory = mc().player.getInventory();
		int total = 0;
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (test.test(stack)) {
				total += stack.getCount();
			}
		}
		return total;
	}

	/** Inventory index (0–35) → player-menu slot number. */
	public static int menuSlot(int inventorySlot) {
		return inventorySlot < Inventory.SELECTION_SIZE ? 36 + inventorySlot : inventorySlot;
	}

	/**
	 * Selects a hotbar slot and tells the server, like pressing a number key. If a click or other action already
	 * went out since the last movement packet, the switch waits for the next one (see {@link PacketOrder}) —
	 * vanilla never sends a slot change after a click in the same tick. Returns whether it happened now.
	 */
	public static boolean selectSlot(int hotbarSlot) {
		if (PacketOrder.slotChangeWouldConflict()) {
			PacketOrder.defer(hotbarSlot);
			return false;
		}
		PacketOrder.clearPending();
		mc().player.getInventory().setSelectedSlot(hotbarSlot);
		((MultiPlayerGameModeAccessor) (Object) mc().gameMode).redline$syncSelectedSlot();
		return true;
	}

	/** The F key: swap the selected hotbar item with the offhand. */
	public static void swapOffhandLegit() {
		PacketUtil.send(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
	}

	/** Whether no other container is open, so player-inventory clicks are valid. */
	public static boolean canClickInventory() {
		LocalPlayer player = mc().player;
		return player.containerMenu == player.inventoryMenu;
	}

	/** A raw click on the player inventory menu (works while closed — blatant). */
	public static void click(int menuSlot, int button, ContainerInput input) {
		LocalPlayer player = mc().player;
		mc().gameMode.handleContainerInput(player.inventoryMenu.containerId, menuSlot, button, input, player);
	}
}
