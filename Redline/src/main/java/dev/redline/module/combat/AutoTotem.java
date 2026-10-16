package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps a Totem of Undying in your offhand.
 * <ul>
 *   <li><b>Ghost</b>: does what your hands would, each step after a random human delay. A totem in the
 *   hotbar: select it, press F, select back. Only in the inventory: open the inventory, press F on the
 *   totem, and close it again only once you're safe ({@code CloseHealth}) — while it's open, the next
 *   pop is refilled right away, like players do mid-fight.</li>
 *   <li><b>Blatant</b>: moves a totem from anywhere in the inventory straight to the offhand with one
 *   inventory click, the tick it's needed, with the inventory closed.</li>
 * </ul>
 * <b>RefillHotbar</b> keeps a totem in one hotbar slot ({@code RefillSlot}, 1–9), topped up from your
 * main inventory, so there is always one ready for a quick swap. The offhand always comes first: a
 * refill never takes a totem the offhand needs that tick. Blatant refills with one closed-inventory
 * click; Ghost refills while the inventory is open — and only opens it for a refill when you are safe
 * ({@code CloseHealth}), never mid-fight, since an open inventory stops you moving.
 */
public final class AutoTotem extends Module {
	private final NumberSetting health = number("Health", "Only act at or below this health (0 = always keep one)", 0, 0, 40, 0.5);
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest reaction, ticks", 2, 0, 20, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest reaction, ticks", 5, 0, 20, 1));
	private final BoolSetting useInventory = ghostOnly(bool("UseInventory", "Open the inventory for totems that aren't in the hotbar", true));
	private final NumberSetting closeHealth = ghostOnly(when(useInventory::isOn,
		number("CloseHealth", "Close the inventory once health + absorption is at least this", 12, 0, 40, 0.5)));
	private final BoolSetting refillHotbar = bool("RefillHotbar", "Keep a totem in one hotbar slot, refilled from your inventory", false);
	private final NumberSetting refillSlot = when(refillHotbar::isOn,
		number("RefillSlot", "Hotbar slot to keep a totem in (1–9)", 9, 1, 9, 1));

	/** Ghost steps, one per tick at most, each after {@link #wait}. */
	private enum Step { Idle, Select, Swap, SelectBack, Open, Click, Refill, Close }

	private Step step = Step.Idle;
	private int wait;
	private int previousSlot;
	private int totemSlot;
	/** Whether we opened the inventory (one the player opened themselves is left open). */
	private boolean openedByUs;

	public AutoTotem() {
		super("AutoTotem", "Keeps a totem in your offhand", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		step = Step.Idle;
		wait = 0;
	}

	private static boolean isTotem(ItemStack stack) {
		return stack.is(Items.TOTEM_OF_UNDYING);
	}

	private boolean needsTotem(LocalPlayer player) {
		return !isTotem(player.getOffhandItem())
			&& (health.getDouble() <= 0 || player.getHealth() + player.getAbsorptionAmount() <= health.getDouble());
	}

	/** The hotbar index (0–8) to keep a totem in. */
	private int refillIndex() {
		return refillSlot.getInt() - 1;
	}

	/** A totem in the MAIN inventory (9–35), or -1. Never the hotbar: that would only shuffle it. */
	private static int mainInventoryTotem(LocalPlayer player) {
		for (int slot = 9; slot < 36; slot++) {
			if (isTotem(player.getInventory().getItem(slot))) {
				return slot;
			}
		}
		return -1;
	}

	private boolean hotbarNeedsRefill(LocalPlayer player) {
		return refillHotbar.isOn()
			&& !isTotem(player.getInventory().getItem(refillIndex()))
			&& mainInventoryTotem(player) >= 0;
	}

	/** Hover the totem, press the slot's number key — the click the inventory screen itself sends. */
	private void refill(LocalPlayer player) {
		int from = mainInventoryTotem(player);
		if (from >= 0 && !isTotem(player.getInventory().getItem(refillIndex()))) {
			InventoryUtil.click(InventoryUtil.menuSlot(from), refillIndex(), ContainerInput.SWAP);
		}
	}

	private boolean safe(LocalPlayer player) {
		return player.getHealth() + player.getAbsorptionAmount() >= closeHealth.getDouble();
	}

	private void tick(LocalPlayer player) {
		if (style() == Style.Blatant) {
			if (!InventoryUtil.canClickInventory()) {
				return;
			}
			int slot = InventoryUtil.findAnywhere(AutoTotem::isTotem);
			if (needsTotem(player) && slot >= 0) {
				InventoryUtil.click(InventoryUtil.menuSlot(slot), InventoryUtil.OFFHAND_BUTTON, ContainerInput.SWAP);
			} else if (hotbarNeedsRefill(player)) {
				// One click per tick, offhand first: the refill waits until the offhand is covered.
				refill(player);
			}
			return;
		}
		if (wait-- > 0) {
			return;
		}
		boolean inventoryOpen = mc.gui.screen() instanceof InventoryScreen;
		switch (step) {
			case Idle -> start(player, inventoryOpen);
			case Select -> {
				previousSlot = player.getInventory().getSelectedSlot();
				InventoryUtil.selectSlot(totemSlot);
				step = Step.Swap;
			}
			case Swap -> {
				InventoryUtil.swapOffhandLegit();
				step = Step.SelectBack;
			}
			case SelectBack -> {
				InventoryUtil.selectSlot(previousSlot);
				step = Step.Idle;
			}
			case Open -> {
				if (mc.gui.screen() == null) {
					mc.gui.setScreen(new InventoryScreen(player));
					openedByUs = true;
					step = Step.Click;
					wait = delay();
				} else {
					step = inventoryOpen ? Step.Click : Step.Idle; // something else opened meanwhile
				}
			}
			case Refill -> {
				if (!inventoryOpen) {
					step = Step.Idle; // closed by the player
					return;
				}
				refill(player);
				step = Step.Close;
				wait = delay();
			}
			case Click -> {
				if (!inventoryOpen) {
					step = Step.Idle; // closed by the player
					return;
				}
				// Hover the totem, press F — the same click the inventory screen sends.
				int slot = InventoryUtil.findAnywhere(AutoTotem::isTotem);
				if (slot >= 0 && !isTotem(player.getOffhandItem())) {
					InventoryUtil.click(InventoryUtil.menuSlot(slot), InventoryUtil.OFFHAND_BUTTON, ContainerInput.SWAP);
				}
				step = Step.Close;
				wait = delay();
			}
			case Close -> {
				if (!inventoryOpen) {
					step = Step.Idle;
					return;
				}
				if (!isTotem(player.getOffhandItem()) && InventoryUtil.findAnywhere(AutoTotem::isTotem) >= 0) {
					step = Step.Click; // popped again while open: refill
					wait = delay();
					return;
				}
				if (hotbarNeedsRefill(player)) {
					step = Step.Refill; // offhand is covered and the inventory is open: top up the hotbar
					wait = delay();
					return;
				}
				if (player.getHealth() + player.getAbsorptionAmount() < closeHealth.getDouble()) {
					return; // not safe yet: keep it open for the next pop
				}
				if (openedByUs) {
					mc.gui.screen().onClose(); // same as Esc
				}
				step = Step.Idle;
			}
		}
	}

	private void start(LocalPlayer player, boolean inventoryOpen) {
		if (!needsTotem(player)) {
			startRefill(player, inventoryOpen);
			return;
		}
		int hotbar = InventoryUtil.findHotbar(AutoTotem::isTotem);
		if (hotbar >= 0 && mc.gui.screen() == null) {
			totemSlot = hotbar;
			step = Step.Select;
			wait = delay();
			return;
		}
		if (!useInventory.isOn() || InventoryUtil.findAnywhere(AutoTotem::isTotem) < 0 || mc.gameMode.isServerControlledInventory()) {
			return;
		}
		if (inventoryOpen) {
			openedByUs = false;
			step = Step.Click;
			wait = delay();
		} else if (mc.gui.screen() == null) {
			step = Step.Open;
			wait = delay();
		}
	}

	/** Ghost hotbar refill, only when the offhand is already covered. */
	private void startRefill(LocalPlayer player, boolean inventoryOpen) {
		if (!hotbarNeedsRefill(player) || mc.gameMode.isServerControlledInventory()) {
			return;
		}
		if (inventoryOpen) {
			openedByUs = false; // the player's own inventory: refill, but leave it open
			step = Step.Refill;
			wait = delay();
		} else if (useInventory.isOn() && mc.gui.screen() == null && safe(player)) {
			// Opening the inventory stops you moving, so only when you're safe.
			step = Step.Open;
			wait = delay();
		}
	}

	private int delay() {
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	@Override
	public String hudInfo() {
		return String.valueOf(InventoryUtil.count(AutoTotem::isTotem));
	}
}
