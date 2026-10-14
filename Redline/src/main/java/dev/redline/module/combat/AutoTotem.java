package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps a Totem of Undying in your offhand.
 * <ul>
 *   <li><b>Ghost</b>: does what your hands would — select the totem's hotbar slot, press F, select back,
 *   one step per tick after a short random delay. Needs a totem in the hotbar.</li>
 *   <li><b>Blatant</b>: moves a totem from anywhere in the inventory straight to the offhand with one
 *   inventory click, the tick it's needed, with the inventory closed.</li>
 * </ul>
 */
public final class AutoTotem extends Module {
	private final NumberSetting health = number("Health", "Only act at or below this health (0 = always keep one)", 0, 0, 40, 0.5);
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest reaction, ticks", 2, 0, 20, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest reaction, ticks", 5, 0, 20, 1));

	/** Ghost swap sequence: -1 idle, otherwise ticks until the next step. */
	private int wait = -1;
	private int step;
	private int previousSlot;
	private int totemSlot;

	public AutoTotem() {
		super("AutoTotem", "Keeps a totem in your offhand", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		wait = -1;
	}

	private static boolean isTotem(ItemStack stack) {
		return stack.is(Items.TOTEM_OF_UNDYING);
	}

	private void tick(LocalPlayer player) {
		if (wait >= 0) {
			continueGhostSwap();
			return;
		}
		if (isTotem(player.getOffhandItem())) {
			return;
		}
		if (health.getDouble() > 0 && player.getHealth() + player.getAbsorptionAmount() > health.getDouble()) {
			return;
		}

		if (style() == Style.Blatant) {
			int slot = InventoryUtil.findAnywhere(AutoTotem::isTotem);
			if (slot >= 0 && InventoryUtil.canClickInventory()) {
				InventoryUtil.click(InventoryUtil.menuSlot(slot), InventoryUtil.OFFHAND_BUTTON, ContainerInput.SWAP);
			}
			return;
		}

		totemSlot = InventoryUtil.findHotbar(AutoTotem::isTotem);
		if (totemSlot >= 0 && mc.gui.screen() == null) {
			int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
			int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
			wait = ThreadLocalRandom.current().nextInt(lo, hi + 1);
			step = 0;
		}
	}

	private void continueGhostSwap() {
		if (wait-- > 0) {
			return;
		}
		switch (step++) {
			case 0 -> {
				previousSlot = mc.player.getInventory().getSelectedSlot();
				InventoryUtil.selectSlot(totemSlot);
			}
			case 1 -> InventoryUtil.swapOffhandLegit();
			default -> {
				InventoryUtil.selectSlot(previousSlot);
				wait = -1;
				return;
			}
		}
		wait = 0; // next step on the next tick
	}

	@Override
	public String hudInfo() {
		return String.valueOf(InventoryUtil.count(AutoTotem::isTotem));
	}
}
