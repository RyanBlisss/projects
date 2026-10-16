package dev.redline.module.combat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.event.events.KeyInputEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.KeySetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;

/**
 * One key throws a pearl: selects your pearl, throws it where you look, and goes back to the item you
 * were holding.
 * <ul>
 *   <li><b>Ghost</b>: like pressing the pearl's number key, clicking, and pressing your item's key again
 *   {@code SwitchBackDelay} ticks later.</li>
 *   <li><b>Blatant</b>: all in one tick — your hotbar never visibly changes.</li>
 * </ul>
 */
public final class PearlMacro extends Module {
	private final KeySetting pearlKey = add(new KeySetting("PearlKey", "Key that throws a pearl", InputConstants.UNKNOWN));
	private final NumberSetting switchBackDelay = ghostOnly(number("SwitchBackDelay", "Ticks before your item comes back", 1, 0, 10, 1));

	private boolean pressed;
	private int previousSlot = -1;
	private int backIn;

	public PearlMacro() {
		super("PearlMacro", "Throws a pearl with one key", Category.Combat, Style.Ghost, Style.Blatant);
		on(KeyInputEvent.class, e -> {
			if (e.isPress() && !e.screenOpen() && pearlKey.isBound() && pearlKey.matches(e.key())) {
				pressed = true;
			}
		});
		on(TickEvent.Pre.class, e -> tick());
	}

	@Override
	protected void onEnable() {
		pressed = false;
		previousSlot = -1;
	}

	private void tick() {
		if (previousSlot >= 0 && backIn-- <= 0) {
			InventoryUtil.selectSlot(previousSlot);
			previousSlot = -1;
		}
		if (!pressed) {
			return;
		}
		pressed = false;
		int pearl = InventoryUtil.findHotbar(stack -> stack.is(Items.ENDER_PEARL));
		if (pearl < 0 || CombatUtil.onCooldown(pearl) || mc.gui.screen() != null) {
			return;
		}
		if (style() == Style.Blatant) {
			CombatUtil.throwFromSlot(pearl, null);
			return;
		}
		int current = mc.player.getInventory().getSelectedSlot();
		if (current != pearl) {
			if (previousSlot < 0) {
				previousSlot = current;
			}
			backIn = switchBackDelay.getInt();
			InventoryUtil.selectSlot(pearl);
		}
		mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
	}

	@Override
	public String hudInfo() {
		return pearlKey.isBound() ? pearlKey.display() : "no key";
	}
}
