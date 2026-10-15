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
 * When health is low: select a mushroom stew, use it, drop the empty bowl.
 * Works both on soup servers (a plugin makes stew heal instantly on click) and in vanilla, where stew
 * is eaten — then the use key is held, exactly like a player, until the stew is finished.
 * <ul>
 *   <li><b>Ghost</b>: one soup at a time, with random pauses between steps.</li>
 *   <li><b>Blatant</b>: on soup servers, up to {@code PerTick} soups in a single tick.</li>
 * </ul>
 */
public final class AutoSoup extends Module {
	private final NumberSetting health = number("Health", "Soup at or below this health", 14, 1, 40, 0.5);
	private final BoolSetting dropBowls = bool("DropBowls", "Drop the empty bowl after each soup", true);
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest pause between steps, ticks", 1, 0, 10, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest pause between steps, ticks", 3, 0, 10, 1));
	private final NumberSetting perTick = blatantOnly(number("PerTick", "Soups per tick (soup servers)", 2, 1, 9, 1));

	private int wait;
	private int previousSlot = -1;
	/** Vanilla stew: we're holding the use key until it's eaten. */
	private boolean eating;

	public AutoSoup() {
		super("AutoSoup", "Eats soup automatically when low", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onDisable() {
		if (eating) {
			mc.options.keyUse.setDown(false);
			eating = false;
		}
		if (previousSlot >= 0 && mc.player != null) {
			InventoryUtil.selectSlot(previousSlot);
		}
		previousSlot = -1;
	}

	private void tick(LocalPlayer player) {
		if (eating) {
			if (player.isUsingItem()) {
				mc.options.keyUse.setDown(true);
				return;
			}
			mc.options.keyUse.setDown(false);
			eating = false;
			dropBowl(player);
			wait = nextDelay();
			return;
		}
		if (wait-- > 0 || mc.gui.screen() != null) {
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

		int soups = style() == Style.Blatant ? perTick.getInt() : 1;
		for (int i = 0; i < soups && player.getHealth() <= health.getDouble() && !eating; i++) {
			if (!soupOnce(player)) {
				break;
			}
		}
		wait = nextDelay();
	}

	/** Select and use a stew. Returns false when there is none in the hotbar. */
	private boolean soupOnce(LocalPlayer player) {
		int slot = InventoryUtil.findHotbar(stack -> stack.is(Items.MUSHROOM_STEW));
		if (slot < 0) {
			return false;
		}
		InventoryUtil.selectSlot(slot);
		mc.gameMode.useItem(player, InteractionHand.MAIN_HAND);
		if (player.isUsingItem()) {
			// Vanilla: eating takes time and stops the moment the use key is released.
			eating = true;
			mc.options.keyUse.setDown(true);
		} else {
			dropBowl(player);
		}
		return true;
	}

	private void dropBowl(LocalPlayer player) {
		if (dropBowls.isOn() && player.getMainHandItem().is(Items.BOWL)) {
			mc.gameMode.dropItem(player, false);
		}
	}

	private int nextDelay() {
		if (style() == Style.Blatant) {
			return 0;
		}
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	@Override
	public String hudInfo() {
		return String.valueOf(InventoryUtil.count(stack -> stack.is(Items.MUSHROOM_STEW)));
	}
}
