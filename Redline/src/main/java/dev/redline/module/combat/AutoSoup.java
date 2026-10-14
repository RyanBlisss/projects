package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Soup PvP helper: when health is low, select a mushroom stew, use it, and drop the empty bowl.
 * (On soup servers a plugin makes stew heal instantly; in vanilla it starts eating.)
 * <ul>
 *   <li><b>Ghost</b>: one soup at a time, steps spread over ticks with random pauses.</li>
 *   <li><b>Blatant</b>: up to {@code PerTick} soups in a single tick.</li>
 * </ul>
 */
public final class AutoSoup extends Module {
	private final NumberSetting health = number("Health", "Soup at or below this health", 14, 1, 40, 0.5);
	private final BoolSetting dropBowls = bool("DropBowls", "Drop the empty bowl after each soup", true);
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest pause between steps, ticks", 1, 0, 10, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest pause between steps, ticks", 3, 0, 10, 1));
	private final NumberSetting perTick = blatantOnly(number("PerTick", "Soups per tick", 2, 1, 9, 1));

	private int wait;
	private int previousSlot = -1;

	public AutoSoup() {
		super("AutoSoup", "Eats soup automatically when low", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		if (wait-- > 0 || mc.gui.screen() != null) {
			return;
		}
		if (style() == Style.Blatant) {
			int previous = player.getInventory().getSelectedSlot();
			for (int i = 0; i < perTick.getInt() && player.getHealth() <= health.getDouble(); i++) {
				if (!soupOnce(player)) {
					break;
				}
			}
			InventoryUtil.selectSlot(previous);
			return;
		}

		if (player.getHealth() > health.getDouble()) {
			if (previousSlot >= 0) {
				InventoryUtil.selectSlot(previousSlot);
				previousSlot = -1;
			}
			return;
		}
		if (previousSlot < 0) {
			previousSlot = player.getInventory().getSelectedSlot();
		}
		soupOnce(player);
		wait = ThreadLocalRandom.current().nextInt(Math.min(minDelay.getInt(), maxDelay.getInt()), Math.max(minDelay.getInt(), maxDelay.getInt()) + 1);
	}

	/** Select, use, drop bowl. Returns false when there is no soup in the hotbar. */
	private boolean soupOnce(LocalPlayer player) {
		int slot = InventoryUtil.findHotbar(stack -> stack.is(Items.MUSHROOM_STEW));
		if (slot < 0) {
			return false;
		}
		InventoryUtil.selectSlot(slot);
		mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
		if (dropBowls.isOn() && player.getMainHandItem().is(Items.BOWL)) {
			mc.gameMode.dropItem(player, false);
		}
		return true;
	}

	@Override
	public String hudInfo() {
		return String.valueOf(InventoryUtil.count(stack -> stack.is(Items.MUSHROOM_STEW)));
	}
}
