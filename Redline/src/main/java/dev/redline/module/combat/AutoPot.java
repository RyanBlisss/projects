package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

/**
 * Throws a splash potion of Healing at your feet when health is low.
 * <ul>
 *   <li><b>Ghost</b>: selects the potion, turns your head down at a human pace (server-side — your camera
 *   stays), throws, selects back.</li>
 *   <li><b>Blatant</b>: silent — the server and your player model look straight down (your camera doesn't)
 *   and the potion slot is used and switched back within one tick, so your hotbar never visibly changes.</li>
 * </ul>
 */
public final class AutoPot extends Module {
	private final NumberSetting health = number("Health", "Throw at or below this health", 10, 1, 40, 0.5);
	private final NumberSetting cooldown = number("Cooldown", "Ticks between potions", 20, 0, 100, 1);
	private final NumberSetting throwPitch = number("ThrowPitch", "Look this far down to throw (server-side), degrees", 90, 45, 90, 1);
	private final NumberSetting pitchTolerance = ghostOnly(number("PitchTolerance", "Ghost: throw once within this many degrees of ThrowPitch", 5, 0, 30, 1));
	private final NumberSetting turnSpeed = ghostOnly(number("TurnSpeed", "Head turn per tick when looking down (server-side), degrees", 30, 5, 90, 1));

	private int wait;
	private int potionSlot = -1;
	private int previousSlot;

	public AutoPot() {
		super("AutoPot", "Throws healing potions when low", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		potionSlot = -1;
	}

	static boolean isHealingSplash(ItemStack stack) {
		if (!stack.is(Items.SPLASH_POTION)) {
			return false;
		}
		PotionContents contents = stack.getOrDefault(DataComponents.POTION_CONTENTS, PotionContents.EMPTY);
		for (MobEffectInstance effect : contents.getAllEffects()) {
			if (effect.getEffect().value() == MobEffects.INSTANT_HEALTH.value()) {
				return true;
			}
		}
		return false;
	}

	private void tick(LocalPlayer player) {
		// Ghost: mid-throw — keep turning down, throw when there.
		if (potionSlot >= 0) {
			Rotation aim = CombatUtil.silentTurn(new Rotation(player.getYRot(), throwPitch.getFloat()), turnSpeed.getFloat());
			if (aim.pitch() >= throwPitch.getDouble() - pitchTolerance.getDouble()) {
				CombatUtil.withRotation(aim, () -> mc.gameMode.useItem(player, InteractionHand.MAIN_HAND));
				InventoryUtil.selectSlot(previousSlot);
				potionSlot = -1;
				wait = cooldown.getInt();
			}
			return;
		}
		if (wait-- > 0 || player.getHealth() > health.getDouble() || mc.gui.screen() != null) {
			return;
		}
		int slot = InventoryUtil.findHotbar(AutoPot::isHealingSplash);
		if (slot < 0) {
			return;
		}
		previousSlot = player.getInventory().getSelectedSlot();
		InventoryUtil.selectSlot(slot);

		if (style() == Style.Blatant) {
			Rotation down = new Rotation(player.getYRot(), throwPitch.getFloat());
			CombatUtil.silentRotate(down);
			// The use packet carries a rotation too (the potion is thrown along it): make it match.
			CombatUtil.withRotation(down, () -> mc.gameMode.useItem(player, InteractionHand.MAIN_HAND));
			InventoryUtil.selectSlot(previousSlot);
			wait = cooldown.getInt();
		} else {
			potionSlot = slot;
		}
	}

	@Override
	public String hudInfo() {
		return String.valueOf(InventoryUtil.count(AutoPot::isHealingSplash));
	}
}
