package dev.redline.module.combat;

import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Items;

/**
 * Mace swap: when you hit while falling far enough for a smash, the mace from your hotbar is selected
 * just before the hit (a number-key press), then your previous item comes back after {@code SwitchBack}
 * ticks. Lets you carry a sword and still land mace smashes.
 */
public final class AutoMace extends Module {
	private final NumberSetting minFall = number("MinFall", "Only swap when falling at least this far (smash needs > 1.5)", 2.0, 1.6, 20.0, 0.1);
	private final BoolSetting switchBack = bool("SwitchBack", "Reselect your previous item afterwards", true);
	private final NumberSetting switchBackDelay = when(switchBack::isOn, number("SwitchBackDelay", "Ticks before switching back", 2, 0, 20, 1));

	private int previousSlot = -1;
	private int backIn;

	public AutoMace() {
		super("AutoMace", "Swaps to your mace for smash hits", Category.Combat, Style.Ghost);
		on(AttackEvent.Pre.class, e -> beforeAttack(mc.player));
		on(TickEvent.Pre.class, e -> {
			if (previousSlot >= 0 && backIn-- <= 0) {
				InventoryUtil.selectSlot(previousSlot);
				previousSlot = -1;
			}
		});
	}

	private void beforeAttack(LocalPlayer player) {
		if (player.fallDistance < minFall.getDouble() || player.isFallFlying() || player.getMainHandItem().is(Items.MACE)) {
			return;
		}
		int mace = InventoryUtil.findHotbar(stack -> stack.is(Items.MACE));
		if (mace < 0) {
			return;
		}
		if (switchBack.isOn() && previousSlot < 0) {
			previousSlot = player.getInventory().getSelectedSlot();
			backIn = switchBackDelay.getInt();
		}
		InventoryUtil.selectSlot(mace);
	}

	@Override
	public String hudInfo() {
		return minFall.display();
	}
}
