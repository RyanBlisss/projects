package dev.redline.module.combat;

import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Items;

/**
 * Mace swap: when you hit while falling far enough for a smash, the mace from your hotbar is selected
 * just before the hit (a number-key press), then your previous item comes back after {@code SwitchBack}
 * ticks. Lets you carry a sword and still land mace smashes.
 * <p>
 * {@code StunSlam}: if the target is blocking with a shield, your axe hits first and the mace right
 * after, in the same tick — the axe disables the shield, so the smash lands.
 */
public final class AutoMace extends Module {
	private final NumberSetting minFall = number("MinFall", "Only swap when falling at least this far (smash needs > 1.5)", 2.0, 1.6, 20.0, 0.1);
	private final BoolSetting switchBack = bool("SwitchBack", "Reselect your previous item afterwards", true);
	private final NumberSetting switchBackDelay = when(switchBack::isOn, number("SwitchBackDelay", "Ticks before switching back", 2, 0, 20, 1));
	private final BoolSetting stunSlam = bool("StunSlam", "Against a shield: hit with your axe first, then the mace, in the same tick", true);

	/** Set while the axe hit of a stun slam is being sent (it goes through attack() again). */
	private boolean stunning;

	private int previousSlot = -1;
	private int backIn;

	public AutoMace() {
		super("AutoMace", "Swaps to your mace for smash hits", Category.Combat, Style.Ghost);
		on(AttackEvent.Pre.class, e -> beforeAttack(mc.player, e.target()));
		on(TickEvent.Pre.class, e -> {
			if (previousSlot >= 0 && backIn-- <= 0) {
				InventoryUtil.selectSlot(previousSlot);
				previousSlot = -1;
			}
		});
	}

	private void beforeAttack(LocalPlayer player, Entity target) {
		if (stunning || player.fallDistance < minFall.getDouble() || player.isFallFlying()) {
			return;
		}
		int mace = InventoryUtil.findHotbar(stack -> stack.is(Items.MACE));
		if (mace < 0) {
			return;
		}
		boolean slam = stunSlam.isOn() && AutoStun.isBlocking(target);
		int axe = slam ? InventoryUtil.findHotbar(CombatUtil::disablesShields) : -1;
		if (player.getMainHandItem().is(Items.MACE) && axe < 0) {
			return; // already a plain smash
		}
		if (switchBack.isOn() && previousSlot < 0) {
			previousSlot = player.getInventory().getSelectedSlot();
			backIn = switchBackDelay.getInt();
		}
		if (axe >= 0) {
			stunning = true;
			try {
				InventoryUtil.selectSlot(axe);
				mc.gameMode.attack(player, target); // the stun: disables the shield
			} finally {
				stunning = false;
			}
		}
		InventoryUtil.selectSlot(mace); // the attack in progress becomes the smash
	}

	@Override
	public String hudInfo() {
		return minFall.display();
	}
}
