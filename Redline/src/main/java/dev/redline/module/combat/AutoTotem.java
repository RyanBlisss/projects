package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import dev.redline.util.ModuleInventory;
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
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest reaction before it starts, ticks (0 = the same tick)", 2, 0, 20, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest reaction before it starts, ticks", 5, 0, 20, 1));
	private final NumberSetting minStepDelay = ghostOnly(number("MinStepDelay", "Shortest pause between its steps once started (open, click, close), ticks", 1, 0, 20, 1));
	private final NumberSetting maxStepDelay = ghostOnly(number("MaxStepDelay", "Longest pause between its steps, ticks", 3, 0, 20, 1));
	private final BoolSetting oneTick = ghostOnly(bool("OneTick",
		"A totem in the hotbar: select it, press F and switch back in one tick (the switch back lands at the start of the next)", false));
	private final BoolSetting clickWithoutOpening = ghostOnly(bool("ClickWithoutOpening",
		"A totem in the inventory (or the refill) is moved with one click and no screen at all, like Blatant does it. Fast, but while you're moving "
			+ "Flatline's MultiActionsC flags it: nothing stops you walking, as an open inventory would", false));
	private final BoolSetting useInventory = ghostOnly(bool("UseInventory", "Open the inventory for totems that aren't in the hotbar", true));
	private final NumberSetting closeHealth = ghostOnly(when(useInventory::isOn,
		number("CloseHealth", "Close the inventory once health + absorption is at least this", 12, 0, 40, 0.5)));
	private final NumberSetting keepOpen = ghostOnly(when(useInventory::isOn,
		number("KeepOpen", "While not safe, keep the inventory open for the next pop at most this long, ticks (it closes after)", 60, 0, 400, 5)));
	private final NumberSetting idleWait = ghostOnly(number("IdleWait",
		"Before a click, wait at most this many ticks for your movement to stop (the server flags inventory clicks while you move; 0 = don't wait)", 8, 0, 40, 1));
	private final BoolSetting refillHotbar = bool("RefillHotbar", "Keep a totem in one hotbar slot, refilled from your inventory", false);
	private final NumberSetting refillSlot = when(refillHotbar::isOn,
		number("RefillSlot", "Hotbar slot to keep a totem in (1–9)", 9, 1, 9, 1));

	/** Ghost steps, one per tick at most, each after {@link #wait}. */
	private enum Step { Idle, Select, Swap, SelectBack, Confirm, Quick, ClosedClick, ClosedRefill, Open, Click, Refill, Close }

	/** How long to wait for the server to confirm an offhand swap before trying again (about 2 s). */
	private static final int CONFIRM_TICKS = 40;

	private Step step = Step.Idle;
	private int wait;
	/** Confirm: ticks left to wait for the server to show the totem in your offhand. */
	private int confirmLeft;
	private int previousSlot;
	private int totemSlot;
	/** Close: ticks spent waiting (unsafe) for the next pop with nothing left to do. */
	private int keptOpen;
	/** Ticks spent waiting for your movement to settle before the current click. */
	private int idleWaited;

	public AutoTotem() {
		super("AutoTotem", "Keeps a totem in your offhand", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		step = Step.Idle;
		wait = 0;
		confirmLeft = 0;
		keptOpen = 0;
		idleWaited = 0;
	}

	private static boolean isTotem(ItemStack stack) {
		return stack.is(Items.TOTEM_OF_UNDYING);
	}

	private boolean needsTotem(LocalPlayer player) {
		// Always, at any health: no totem in the offhand and one anywhere in your inventory means equip it.
		return !isTotem(player.getOffhandItem());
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
		boolean inventoryOpen = mc.gui.screen() instanceof InventoryScreen;
		if (inventoryOpen && (step == Step.Open || step == Step.Click || step == Step.Refill || step == Step.Close)) {
			ModuleInventory.busy(this); // work in the open inventory (also between steps): it stays until every module is done
		}
		if (wait-- > 0) {
			return;
		}
		switch (step) {
			case Idle -> start(player, inventoryOpen);
			case Select -> {
				previousSlot = player.getInventory().getSelectedSlot();
				InventoryUtil.selectSlot(totemSlot);
				step = Step.Swap;
			}
			case Swap -> {
				// F only swaps hand and offhand, and only when it's the right way round: a totem in hand and
				// none in the offhand. If the picture changed since the Select step (the server's answer to an
				// earlier swap arrived, or the totem moved), pressing F would swap a totem back OUT of the
				// offhand — the flip-flop.
				if (isTotem(player.getMainHandItem()) && !isTotem(player.getOffhandItem())) {
					InventoryUtil.swapOffhandLegit();
					confirmLeft = CONFIRM_TICKS;
				}
				step = Step.SelectBack;
			}
			case SelectBack -> {
				InventoryUtil.selectSlot(previousSlot);
				// F is just a packet: the offhand changes on the client only when the server answers, which on a
				// real connection is after this tick. Starting another round before that would swap the totem
				// back out, so wait for the answer (or give up after CONFIRM_TICKS).
				step = confirmLeft > 0 ? Step.Confirm : Step.Idle;
			}
			case Confirm -> {
				if (isTotem(player.getOffhandItem()) || --confirmLeft <= 0) {
					confirmLeft = 0;
					step = Step.Idle;
				}
			}
			case Quick -> {
				// Select, F, back — all this tick. The switch back comes after an action in the same window, so the
				// packet-order guard sends it at the start of the next tick (your hand shows the totem slot until then).
				step = Step.Idle;
				if (needsTotem(player) && InventoryUtil.findHotbar(AutoTotem::isTotem) >= 0 && mc.gui.screen() == null) {
					int slot = InventoryUtil.findHotbar(AutoTotem::isTotem);
					int previous = player.getInventory().getSelectedSlot();
					InventoryUtil.selectSlot(slot);
					if (isTotem(player.getMainHandItem())) {
						InventoryUtil.swapOffhandLegit();
						confirmLeft = CONFIRM_TICKS;
					}
					InventoryUtil.selectSlot(previous);
					if (confirmLeft > 0) {
						step = Step.Confirm;
					}
				}
			}
			case ClosedClick -> {
				if (!settled()) {
					return;
				}
				step = Step.Idle;
				int slot = InventoryUtil.findAnywhere(AutoTotem::isTotem);
				if (needsTotem(player) && slot >= 0 && InventoryUtil.canClickInventory() && mc.gui.screen() == null) {
					InventoryUtil.click(InventoryUtil.menuSlot(slot), InventoryUtil.OFFHAND_BUTTON, ContainerInput.SWAP);
				}
			}
			case ClosedRefill -> {
				if (!settled()) {
					return;
				}
				step = Step.Idle;
				if (hotbarNeedsRefill(player) && InventoryUtil.canClickInventory() && mc.gui.screen() == null) {
					refill(player);
				}
			}
			case Open -> {
				if (mc.gui.screen() == null) {
					ModuleInventory.open(this);
					step = Step.Click;
					wait = stepDelay();
				} else {
					step = inventoryOpen ? Step.Click : Step.Idle; // something else opened meanwhile
				}
			}
			case Refill -> {
				if (!inventoryOpen) {
					step = Step.Idle; // closed by the player
					return;
				}
				if (!settled()) {
					return; // still moving as far as the server knows
				}
				refill(player);
				step = Step.Close;
				wait = stepDelay();
			}
			case Click -> {
				if (!inventoryOpen) {
					step = Step.Idle; // closed by the player
					return;
				}
				if (!settled()) {
					return;
				}
				// Hover the totem, press F — the same click the inventory screen sends.
				int slot = InventoryUtil.findAnywhere(AutoTotem::isTotem);
				if (slot >= 0 && !isTotem(player.getOffhandItem())) {
					InventoryUtil.click(InventoryUtil.menuSlot(slot), InventoryUtil.OFFHAND_BUTTON, ContainerInput.SWAP);
				}
				step = Step.Close;
				wait = stepDelay();
			}
			case Close -> {
				if (!inventoryOpen) {
					step = Step.Idle;
					return;
				}
				if (!isTotem(player.getOffhandItem()) && InventoryUtil.findAnywhere(AutoTotem::isTotem) >= 0) {
					step = Step.Click; // popped again while open: refill
					wait = stepDelay();
					return;
				}
				if (hotbarNeedsRefill(player)) {
					step = Step.Refill; // offhand is covered and the inventory is open: top up the hotbar
					wait = stepDelay();
					return;
				}
				if (player.getHealth() + player.getAbsorptionAmount() < closeHealth.getDouble() && keptOpen++ < keepOpen.getInt()) {
					return; // not safe yet: keep it open for the next pop — but not forever
				}
				keptOpen = 0;
				step = Step.Idle; // done: ModuleInventory closes the screen once no module needs it (if it opened it)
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
			step = oneTick.isOn() ? Step.Quick : Step.Select;
			wait = delay();
			return;
		}
		if (clickWithoutOpening.isOn() && mc.gui.screen() == null && InventoryUtil.findAnywhere(AutoTotem::isTotem) >= 0 && !mc.gameMode.isServerControlledInventory()) {
			step = Step.ClosedClick;
			wait = delay();
			return;
		}
		if (!useInventory.isOn() || InventoryUtil.findAnywhere(AutoTotem::isTotem) < 0 || mc.gameMode.isServerControlledInventory()) {
			return;
		}
		if (inventoryOpen) {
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
			step = Step.Refill; // an open inventory (yours, or a module's): refill; whoever opened it closes it
			ModuleInventory.busy(this);
			wait = delay();
		} else if (clickWithoutOpening.isOn() && mc.gui.screen() == null) {
			step = Step.ClosedRefill; // no screen needed, so nothing stops you moving: no safety wait either
			wait = delay();
		} else if (useInventory.isOn() && mc.gui.screen() == null && safe(player)) {
			// Opening the inventory stops you moving, so only when you're safe.
			step = Step.Open;
			wait = delay();
		}
	}

	/**
	 * Whether it may click now: your movement has been idle for 2 ticks (so the server knows), or it has waited
	 * {@code IdleWait} ticks already — a totem is never held back longer than that.
	 */
	private boolean settled() {
		if (idleWait.getInt() == 0 || ModuleInventory.inputIdle(2) || idleWaited++ >= idleWait.getInt()) {
			idleWaited = 0;
			return true;
		}
		return false;
	}

	/** The reaction before it starts. */
	private int delay() {
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	/** The pause between its steps once it's started. */
	private int stepDelay() {
		int lo = Math.min(minStepDelay.getInt(), maxStepDelay.getInt());
		int hi = Math.max(minStepDelay.getInt(), maxStepDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	@Override
	public String hudInfo() {
		return String.valueOf(InventoryUtil.count(AutoTotem::isTotem));
	}
}
