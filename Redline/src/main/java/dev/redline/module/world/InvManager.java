package dev.redline.module.world;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.StringSetting;
import dev.redline.util.InventoryUtil;
import dev.redline.util.ModuleInventory;
import dev.redline.util.ItemFilter;
import dev.redline.util.MoveUtil;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps your inventory in order, one click at a time:
 * <ol>
 *   <li>{@code Junk}: drops the listed items — even ones a layout group would take (rotten flesh is "food").</li>
 *   <li>{@code Slot1}–{@code Slot9}: hotbar layout. Each slot is a priority list — {@code pearl, wind} puts
 *   pearls there, or wind charges if you have none, else leaves the slot alone; {@code sword|spear} accepts
 *   either (the better one). See {@link ItemFilter} for the names you can use.</li>
 *   <li>{@code Sort}: groups the main inventory by kind (weapons, tools, blocks, food, potions, the rest).</li>
 * </ol>
 * <b>Ghost</b> works through the inventory screen with human delays — opening it itself, or only while you
 * have it open. <b>Blatant</b> clicks with the inventory closed.
 */
public final class InvManager extends Module {
	public enum GhostMode { OpenItself, WhileOpen }

	private final StringSetting[] layout = {
		text("Slot1", "Hotbar slot 1: priority list, e.g. sword|spear, axe", "sword|spear|axe"),
		text("Slot2", "Hotbar slot 2", "mace"),
		text("Slot3", "Hotbar slot 3", "pearl"),
		text("Slot4", "Hotbar slot 4", "wind"),
		text("Slot5", "Hotbar slot 5", "blocks"),
		text("Slot6", "Hotbar slot 6", "gapple"),
		text("Slot7", "Hotbar slot 7", "food"),
		text("Slot8", "Hotbar slot 8", ""),
		text("Slot9", "Hotbar slot 9", "totem"),
	};
	private final NumberSetting idleWait = ghostOnly(number("IdleWait",
		"Before a click, wait at most this many ticks for your movement to stop (the server flags inventory clicks while you move; 0 = don't wait)", 8, 0, 40, 1));
	private final BoolSetting dropJunk = bool("DropJunk", "Drop the items in Junk", true);
	private final StringSetting junk = when(dropJunk::isOn, text("Junk", "Items to drop, comma-separated",
		"rotten_flesh, poisonous_potato, spider_eye, dead_bush"));
	private final BoolSetting sort = bool("Sort", "Group the main inventory by kind", false);
	private final BoolSetting onlyWhenStill = bool("OnlyWhenStill", "Only while you're not moving", false);
	private final EnumSetting<GhostMode> ghostMode = ghostOnly(choice("GhostMode",
		"OpenItself: opens your inventory when there's work, closes it after. WhileOpen: only while you have it open", GhostMode.OpenItself));
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest pause between clicks, ticks", 2, 0, 20, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest pause between clicks, ticks", 4, 0, 20, 1));
	private final NumberSetting delay = blatantOnly(number("Delay", "Ticks between clicks", 1, 0, 20, 1));

	private int wait;
	/** Ticks left in which the open inventory counts as in use (covers the pause between clicks). */
	private int hold;
	/** Ticks spent waiting for your movement to settle before the current click. */
	private int idleWaited;

	public InvManager() {
		super("InvManager", "Drops junk, keeps your hotbar layout, sorts", Category.World, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		wait = 0;
	}

	private void tick(LocalPlayer player) {
		boolean inventoryOpen = mc.gui.screen() instanceof InventoryScreen;
		if (hold-- > 0 && inventoryOpen) {
			ModuleInventory.busy(this); // between two of its clicks: the screen stays
		}
		if (wait-- > 0) {
			return;
		}
		Runnable action = (onlyWhenStill.isOn() && MoveUtil.hasMovementInput(player)) || player.isUsingItem() ? null : nextAction(player);

		if (action != null && inventoryOpen) {
			ModuleInventory.busy(this); // work to do in the open inventory: it stays open until we're all done
		}
		if (style() == Style.Blatant) {
			if (action != null && InventoryUtil.canClickInventory() && (mc.gui.screen() == null || inventoryOpen)) {
				action.run();
				wait = delay.getInt();
			}
			return;
		}
		// Ghost: only through the inventory screen.
		if (action == null) {
			return; // done: ModuleInventory closes the screen once no module needs it (if a module opened it)
		}
		if (!inventoryOpen) {
			if (ghostMode.is(GhostMode.OpenItself) && mc.gui.screen() == null && !mc.gameMode.isServerControlledInventory()) {
				ModuleInventory.open(this);
				wait = ghostDelay();
			}
			return;
		}
		if (idleWait.getInt() > 0 && !ModuleInventory.inputIdle(2) && idleWaited++ < idleWait.getInt()) {
			ModuleInventory.busy(this); // waiting for the server to see you stop
			return;
		}
		idleWaited = 0;
		action.run();
		wait = ghostDelay();
		hold = wait + 2;
	}

	private int ghostDelay() {
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	/** The next single step, or null when everything is in order. */
	private Runnable nextAction(LocalPlayer player) {
		Inventory inventory = player.getInventory();
		ItemFilter[] filters = new ItemFilter[9];
		for (int i = 0; i < 9; i++) {
			filters[i] = ItemFilter.parse(layout[i].get());
		}

		// 1. Junk. It wins over layout groups: rotten flesh is "food", but it's still junk.
		ItemFilter junkFilter = dropJunk.isOn() ? ItemFilter.parse(junk.get()) : ItemFilter.parse("");
		if (dropJunk.isOn()) {
			for (int idx = 0; idx < 36; idx++) {
				ItemStack stack = inventory.getItem(idx);
				if (junkFilter.matches(stack)) {
					int slot = InventoryUtil.menuSlot(idx);
					return () -> InventoryUtil.click(slot, 1, ContainerInput.THROW);
				}
			}
		}

		// 2. Hotbar layout, slot by slot; placed items are reserved for their slot.
		boolean[] reserved = new boolean[36];
		for (int i = 0; i < 9; i++) {
			ItemFilter filter = filters[i];
			if (filter.isEmpty()) {
				continue;
			}
			ItemStack here = inventory.getItem(i);
			int currentLevel = filter.level(here);
			int best = -1;
			int bestLevel = Integer.MAX_VALUE;
			double bestQuality = -1;
			for (int idx = 0; idx < 36; idx++) {
				if (idx == i || reserved[idx]) {
					continue;
				}
				ItemStack stack = inventory.getItem(idx);
				int level = filter.level(stack);
				if (level < 0 || junkFilter.matches(stack) || (idx < 9 && placedPerfectly(filters[idx], stack))) {
					continue; // don't take what another slot already holds as its first choice
				}
				double quality = ItemFilter.quality(stack);
				if (level < bestLevel || (level == bestLevel && quality > bestQuality)) {
					best = idx;
					bestLevel = level;
					bestQuality = quality;
				}
			}
			boolean better = best >= 0 && (currentLevel < 0 || bestLevel < currentLevel
				|| (bestLevel == currentLevel && bestQuality > ItemFilter.quality(here) + 1e-6));
			if (better) {
				int from = InventoryUtil.menuSlot(best);
				int hotbar = i;
				return () -> InventoryUtil.click(from, hotbar, ContainerInput.SWAP);
			}
			if (currentLevel >= 0) {
				reserved[i] = true;
			}
		}

		// 3. Sort the main inventory (slots 9-35) by kind.
		if (sort.isOn()) {
			List<ItemStack> main = new ArrayList<>();
			for (int idx = 9; idx < 36; idx++) {
				main.add(inventory.getItem(idx));
			}
			List<ItemStack> wanted = new ArrayList<>(main);
			wanted.sort(Comparator.comparingInt(InvManager::kind)
				.thenComparing(s -> BuiltInRegistries.ITEM.getKey(s.getItem()).toString())
				.thenComparing(Comparator.comparingInt(ItemStack::getCount).reversed()));
			for (int k = 0; k < main.size(); k++) {
				if (sameItem(main.get(k), wanted.get(k))) {
					continue;
				}
				for (int j = k + 1; j < main.size(); j++) {
					if (sameItem(main.get(j), wanted.get(k))) {
						int a = InventoryUtil.menuSlot(9 + k);
						int b = InventoryUtil.menuSlot(9 + j);
						return () -> {
							// Pick up B, drop it on A (swapping A onto the cursor), put A down in B.
							InventoryUtil.click(b, 0, ContainerInput.PICKUP);
							InventoryUtil.click(a, 0, ContainerInput.PICKUP);
							InventoryUtil.click(b, 0, ContainerInput.PICKUP);
						};
					}
				}
			}
		}
		return null;
	}

	private static boolean placedPerfectly(ItemFilter filter, ItemStack stack) {
		return !filter.isEmpty() && filter.level(stack) == 0;
	}

	private static boolean sameItem(ItemStack a, ItemStack b) {
		return a.isEmpty() ? b.isEmpty() : ItemStack.isSameItemSameComponents(a, b) && a.getCount() == b.getCount();
	}

	/** Sort order: weapons, tools, blocks, food, potions, everything else, empty last. */
	private static int kind(ItemStack stack) {
		if (stack.isEmpty()) {
			return 9;
		}
		if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.SPEARS) || stack.get(DataComponents.WEAPON) != null) {
			return 0;
		}
		if (stack.is(ItemTags.PICKAXES) || stack.is(ItemTags.SHOVELS) || stack.is(ItemTags.HOES) || stack.is(ItemTags.AXES)) {
			return 1;
		}
		if (stack.getItem() instanceof BlockItem) {
			return 2;
		}
		if (stack.get(DataComponents.FOOD) != null) {
			return 3;
		}
		if (stack.get(DataComponents.POTION_CONTENTS) != null) {
			return 4;
		}
		return 5;
	}

	@Override
	public String hudInfo() {
		return sort.isOn() ? "Layout+Sort" : "Layout";
	}
}
